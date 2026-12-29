package main

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"fmt"
	pb "github.com/acore2026/free6gc-api-go/free6gc/v1"
	"github.com/acore2026/free6gc-lib/nas/acn"
	api "github.com/acore2026/free6gc/ec/acf/api"
	"google.golang.org/grpc"
	"google.golang.org/grpc/health"
	hp "google.golang.org/grpc/health/grpc_health_v1"
	"google.golang.org/grpc/peer"
	"google.golang.org/protobuf/proto"
	"log"
	"net"
	"os"
	"os/signal"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
)

var ue = os.Getenv("SMS_UE_SUPI")
var dongle = os.Getenv("SMS_PEER_SUPI")
const chunk = 125

type lab struct {
	groupConn *grpc.ClientConn
	pb.UnimplementedNasMessageIngressServer
	pb.UnimplementedSrfControlServer
	pb.UnimplementedProcedureEventIngressServer
	csf      pb.ProcedureEventIngressClient
	srf      pb.SrfControlClient
	idm, acf pb.NasMessageIngressClient
	groups   api.AgentCoordinationServiceClient
	devices  map[string]*device
}
type packet struct {
	port uint16
	data []byte
}
type receipt struct {
	ref byte
	ok  bool
}
type partial struct {
	version byte
	parts   [][]byte
	at      time.Time
}
type device struct {
	dictReady atomic.Bool
	// Serialize calls to the same UE. An immediate application response must
	// not overtake the CP and RP replies which complete its uplink.
	txMu      sync.Mutex
	l         *lab
	supi      string
	ul        chan *pb.NasDispatchRequest
	out       chan packet
	ack       chan receipt
	mu        sync.Mutex
	groupBusy chan struct{}
	ids       map[byte]transaction
	recent    map[uint32]time.Time
	pending   map[uint32]partial
}

func from(ctx context.Context, addr string) bool {
	a, ok := peer.FromContext(ctx)
	if !ok || a.Addr == nil {
		return false
	}
	h, _, e := net.SplitHostPort(addr)
	ip, _, e2 := net.SplitHostPort(a.Addr.String())
	return e == nil && e2 == nil && ip == h
}
func (l *lab) RouteUplinkNas(ctx context.Context, r *pb.NasDispatchRequest) (*pb.NasDispatchResult, error) {
	e := r.GetEvent()
	d := l.devices[e.GetUe().GetSupi()]
	p := e.GetNasPdu()
	if d == nil || !from(ctx, os.Getenv("NAS_SRF")) || len(p) < 8 || !bytes.Equal(p[:4], []byte{126, 0, 103, 2}) {
		return &pb.NasDispatchResult{Cause: "unbound"}, nil
	}
	n := int(binary.BigEndian.Uint16(p[4:]))
	if n < 2 || n > 252 || len(p) < 6+n || p[6]&15 != 9 {
		return &pb.NasDispatchResult{Cause: "invalid_sms"}, nil
	}
	select {
	case d.ul <- proto.Clone(r).(*pb.NasDispatchRequest):
		return &pb.NasDispatchResult{Accepted: true}, nil
	default:
		return &pb.NasDispatchResult{Cause: "busy"}, nil
	}
}
func (l *lab) SendDownlinkNasBySupi(ctx context.Context, r *pb.DownlinkNasBySupiCommand) (*pb.DownlinkNasResult, error) {
	d := l.devices[r.GetSupi()]
	p := r.GetNasPdu()
	if d == nil || (!from(ctx, os.Getenv("NAS_IDM")) && !from(ctx, os.Getenv("NAS_ACF"))) || len(p) < 9 || len(p) > 255*chunk {
		return &pb.DownlinkNasResult{Cause: "unbound_or_size"}, nil
	}
	if _, e := acn.DecodePlainNAS(acn.Downlink, p); e != nil {
		return &pb.DownlinkNasResult{Cause: "invalid_acn"}, nil
	}
	d.mu.Lock()
	t, ok := d.ids[p[8]]
	d.mu.Unlock()
	if p[7] == 16 || p[7] == 18 {
		if !from(ctx, os.Getenv("NAS_ACF")) {
			return &pb.DownlinkNasResult{Cause: "not_acf"}, nil
		}
		t = transaction{newID(), true, time.Now()}
	} else if !ok || time.Since(t.at) > 3*time.Minute {
		return &pb.DownlinkNasResult{Cause: "no_mobile_transaction"}, nil
	}
	log.Printf("%s ACN DL N-%02X tx=%d id=%08x bytes=%d", d.supi, p[7], p[8], t.id, len(p))
	if d.enqueue(t.id, p, t.v2) {
		return &pb.DownlinkNasResult{Accepted: true}, nil
	}
	return &pb.DownlinkNasResult{Cause: "busy"}, nil
}
func lv(p []byte) []byte          { return append([]byte{byte(len(p))}, p...) }
func join(pp ...[]byte) []byte    { return bytes.Join(pp, nil) }
func cp(t byte, rp []byte) []byte { return join([]byte{t, 1}, lv(rp)) }
func bcd(n int) byte              { return byte(n%10*16 + n/10) }
func mt(port uint16, msg []byte, ref byte) []byte {
	h := binary.BigEndian.AppendUint16([]byte{6, 5, 4}, port)
	ud := join(binary.BigEndian.AppendUint16(h, port), msg)
	t := time.Now().UTC()
	tp := join([]byte{0x44, 8, 0x81, 0x98, 0x11, 6, 0x10, 0, 4, bcd(t.Year() % 100), bcd(int(t.Month())), bcd(t.Day()), bcd(t.Hour()), bcd(t.Minute()), bcd(t.Second()), 0}, lv(ud))
	return cp(9, join([]byte{1, ref, 5, 0x81, 0x98, 0x11, 6, 0, 0}, lv(tp)))
}
func (d *device) dl(b []byte) bool {
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	r, e := d.l.srf.SendDownlinkNasBySupi(ctx, &pb.DownlinkNasBySupiCommand{Supi: d.supi, NasPdu: join([]byte{126, 0, 104, 2, 0, byte(len(b))}, b), DeliveryId: fmt.Sprintf("smslab-%d", time.Now().UnixNano())})
	if e != nil || !r.GetAccepted() {
		log.Printf("%s DL failed %v %v", d.supi, r, e)
	}
	return r.GetAccepted()
}
func parse(r []byte) (uint16, []byte) {
	if len(r) < 6 || r[0] != 0 || r[2] != 0 {
		return 0, nil
	}
	p := 4 + int(r[3])
	if p >= len(r) || int(r[p]) != len(r)-p-1 {
		return 0, nil
	}
	t := r[p+1:]
	if len(t) < 11 || t[0]&0x43 != 0x41 || t[2] != 8 || !bytes.Equal(t[4:8], []byte{0x98, 0x11, 6, 0x10}) || t[9] != 4 {
		return 0, nil
	}
	j := 10
	switch t[0] & 24 {
	case 16:
		j++
	case 8, 24:
		j += 7
	}
	if j+8 > len(t) || int(t[j]) != len(t)-j-1 || t[j] > 140 || !bytes.Equal(t[j+1:j+4], []byte{6, 5, 4}) {
		return 0, nil
	}
	return binary.BigEndian.Uint16(t[j+4:]), t[j+8:]
}
func fragment(id uint32, p []byte) [][]byte {
	var o [][]byte
	n := (len(p) + chunk - 1) / chunk
	for i := 0; i < n; i++ {
		h := binary.BigEndian.AppendUint32([]byte{'A', 1}, id)
		o = append(o, join(append(h, byte(i), byte(n)), p[i*chunk:min(len(p), (i+1)*chunk)]))
	}
	return o
}
func (d *device) feed(p []byte) (uint32, []byte, bool) {
	if len(p) < 9 || len(p) > 133 || p[0] != 65 || (p[1] != 1 && p[1] != 2 && p[1] != 130 && p[1] != 3 && p[1] != 131) || p[6] >= p[7] || (p[6]+1 != p[7] && len(p) != 133) {
		return 0, nil, false
	}
	id := binary.BigEndian.Uint32(p[2:])
	i, n := p[6], p[7]
	for k, v := range d.pending {
		if time.Since(v.at) > 3*time.Minute {
			delete(d.pending, k)
		}
	}
	for k, t := range d.recent {
		if time.Since(t) > 10*time.Minute {
			delete(d.recent, k)
		}
	}
	if _, ok := d.recent[id]; ok {
		return id, nil, true
	}
	a, ok := d.pending[id]
	if !ok {
		if len(d.pending) >= 256 {
			return 0, nil, false
		}
		a = partial{p[1], make([][]byte, n), time.Now()}
		d.pending[id] = a
	}
	if p[1] != a.version || int(n) != len(a.parts) || a.parts[i] != nil && !bytes.Equal(a.parts[i], p[8:]) {
		return 0, nil, false
	}
	a.parts[i] = bytes.Clone(p[8:])
	for _, f := range a.parts {
		if f == nil {
			return id, nil, true
		}
	}
	delete(d.pending, id)
	raw := join(a.parts...)
	w, e := unpack(a.version, raw)
	if e != nil {
		return 0, nil, false
	}
	log.Printf("ACN UL id=%08x codec=%02x bytes=%d wire=%d sms=%d", id, a.version, len(w), len(raw), n)
	return id, w, true
}
func policy(p []byte) []byte {
	var x struct{ UC, Op, ID string }
	if json.Unmarshal(p, &x) != nil || x.UC != "UC1" || len(x.ID) == 0 || len(x.ID) > 16 {
		return nil
	}
	act := "NORMAL"
	switch x.Op {
	case "sendIntent":
		act = "QOS_L1"
	case "deleteIntent":
		act = "RESET"
	case "probe":
	default:
		return nil
	}
	b, _ := json.Marshal(map[string]any{"act": act, "rtt": 0, "fps": 0, "msg": "lab-" + x.ID, "id": x.ID, "op": x.Op})
	if len(b) > 133 {
		return nil
	}
	return b
}
func (d *device) handle(req *pb.NasDispatchRequest, r []byte) bool {
	port, p := parse(r)
	log.Printf("%s MO rp=%d port=%d bytes=%d", d.supi, r[1], port, len(p))
	if port == 16001 {
		if req, ok := readDissolve(p); ok {
			select {
			case d.groupBusy <- struct{}{}:
				go d.dissolve(req)
				return true
			default:
				return false
			}
		}
		b := policy(p)
		if b == nil {
			return false
		}
		select {
		case d.out <- packet{port, b}:
			return true
		default:
			return false
		}
	}
	if port != 16002 {
		return false
	}
	id, data, ok := d.feed(p)
	if !ok || data == nil {
		return ok
	}
	if _, e := acn.DecodePlainNAS(acn.Uplink, data); e != nil {
		log.Printf("ACN decode %v", e)
		return false
	}
	// Negotiate per SIM. Older clients continue to receive v1/v2.
	if p[1] == 3 || p[1] == 131 {
		d.dictReady.Store(true)
	} else if p[1] == 1 || p[1] == 2 || p[1] == 130 {
		d.dictReady.Store(false)
	}
	var target pb.NasMessageIngressClient
	switch data[7] {
	case 1, 4, 20:
		target = d.l.idm
	case 6, 9, 13, 17, 19, 23, 26:
		target = d.l.acf
	default:
		return false
	}
	d.mu.Lock()
	if data[7] != 17 && data[7] != 19 {
		d.ids[data[8]] = transaction{id, p[1] != 1, time.Now()}
	}
	d.mu.Unlock()
	if data[7] == 13 {
		select {
		case d.groupBusy <- struct{}{}:
		default:
			return false
		}
		d.recent[id] = time.Now()
		go d.group(data, id)
		return true
	}
	req.Event.NasPdu = data
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	res, err := target.RouteUplinkNas(ctx, req)
	log.Printf("%s ACN UL N-%02X tx=%d id=%08x bytes=%d accepted=%t err=%v", d.supi, data[7], data[8], id, len(data), res.GetAccepted(), err)
	if !res.GetAccepted() {
		return false
	}
	d.recent[id] = time.Now()
	return true
}
func (d *device) consume() {
	for req := range d.ul {
		p := req.Event.NasPdu
		u := p[6 : 6+int(binary.BigEndian.Uint16(p[4:]))]
		if u[1] != 1 || len(u) < 5 || int(u[2]) != len(u)-3 {
			continue
		}
		r := u[3:]
		ti := u[0] ^ 128
		d.txMu.Lock()
		d.dl([]byte{ti, 4})
		if r[0] == 0 && u[0]&128 == 0 {
			if d.handle(req, r) {
				d.dl(cp(ti, []byte{3, r[1]}))
			} else {
				d.dl(cp(ti, []byte{5, r[1], 1, 95}))
			}
		} else if u[0] == 0x89 && (r[0] == 2 || r[0] == 4) {
			select {
			case d.ack <- receipt{r[1], r[0] == 2}:
			default:
			}
		}
		d.txMu.Unlock()
	}
}
func (d *device) send() {
	ref := byte(time.Now().Unix())
	for item := range d.out {
		frames := [][]byte{item.data}
		if item.port == 16002 {
			frames = encodePartsMode(binary.BigEndian.Uint32(item.data), item.data[5:], item.data[4] == 2, d.dictReady.Load())
		}
	next:
		for idx, b := range frames {
			ref++
			d.txMu.Lock()
			started := time.Now()
			sent := d.dl(mt(item.port, b, ref))
			d.txMu.Unlock()
			if !sent {
				break
			}
			timer := time.NewTimer(12 * time.Second)
			for {
				select {
				case a := <-d.ack:
					if a.ref != ref {
						continue
					}
					timer.Stop()
					log.Printf("%s MT %d/%d RP-ACK=%t rtt=%s", d.supi, idx+1, len(frames), a.ok, time.Since(started).Round(time.Millisecond))
					if !a.ok {
						break next
					}
					continue next
				case <-timer.C:
					log.Printf("%s MT %d/%d timeout", d.supi, idx+1, len(frames))
					break next
				}
			}
		}
	}
}
func serve() error {
	b := dial(os.Getenv("NAS_SRF"))
	defer b.Close()
	i := dial(os.Getenv("NAS_IDM"))
	defer i.Close()
	a := dial(os.Getenv("NAS_ACF"))
	defer a.Close()
	l := &lab{groupConn: a, groups: api.NewAgentCoordinationServiceClient(a), srf: pb.NewSrfControlClient(b), idm: pb.NewNasMessageIngressClient(i), acf: pb.NewNasMessageIngressClient(a), devices: make(map[string]*device)}
	for _, u := range []string{ue, dongle} {
		d := &device{groupBusy: make(chan struct{}, 1), l: l, supi: u, ul: make(chan *pb.NasDispatchRequest, 128), out: make(chan packet, 64), ack: make(chan receipt, 32), ids: map[byte]transaction{}, pending: map[uint32]partial{}, recent: map[uint32]time.Time{}}
		l.devices[u] = d
		go d.consume()
		go d.send()
	}
	g := grpc.NewServer(grpc.MaxRecvMsgSize(65536))
	pb.RegisterNasMessageIngressServer(g, l)
	pb.RegisterSrfControlServer(g, l)
	cc := dial(os.Getenv("NAS_CSF"))
	defer cc.Close()
	l.csf = pb.NewProcedureEventIngressClient(cc)
	pb.RegisterProcedureEventIngressServer(g, l)
	h := health.NewServer()
	hp.RegisterHealthServer(g, h)
	ln, err := net.Listen("tcp", os.Getenv("SMS_BRIDGE_ADDR"))
	if err != nil {
		return err
	}
	defer g.Stop()
	errs := make(chan error, 1)
	go func() { errs <- g.Serve(ln) }()
	rc := pb.NewNasRoutingControlClient(b)
	co := spec("http://" + ln.Addr().String())
	ctx, cancel := signal.NotifyContext(context.Background(), syscall.SIGTERM, os.Interrupt)
	defer cancel()
	check := func() error {
		t, end := context.WithTimeout(ctx, 5*time.Second)
		defer end()
		ls, e := rc.ListNasRoutingContributions(t, &pb.ListNasRoutingContributionsRequest{})
		if e != nil {
			return e
		}
		for _, x := range ls.GetContributions() {
			if x.GetPolicyOwner() == co.PolicyOwner && x.GetPolicyId() == co.PolicyId {
				return nil
			}
		}
		v, e := rc.ValidateNasRoutingContribution(t, &pb.ValidateNasRoutingContributionRequest{Contribution: co})
		if e != nil || !v.GetValid() {
			return fmt.Errorf("validation %v %v", v, e)
		}
		r, e := rc.ApplyNasRoutingContribution(t, &pb.ApplyNasRoutingContributionRequest{Contribution: co, ExpectedRoutingGeneration: &v.RoutingGeneration, IdempotencyKey: fmt.Sprintf("acn-%d", time.Now().UnixNano())})
		if e != nil || !r.GetApplied() {
			return fmt.Errorf("apply %v %v", r, e)
		}
		log.Print("SMS route active")
		return nil
	}
	if e := check(); e != nil {
		return e
	}
	healthy := func() error {
		t, end := context.WithTimeout(ctx, 3*time.Second)
		defer end()
		r, e := hp.NewHealthClient(b).Check(t, &hp.HealthCheckRequest{Service: "free6gc.v1.SrfControl"})
		if e != nil {
			return e
		}
		h.SetServingStatus("free6gc.v1.SrfControl", r.GetStatus())
		return nil
	}
	if e := healthy(); e != nil {
		log.Print(e)
	}
	defer func() {
		t, end := context.WithTimeout(context.Background(), 4*time.Second)
		defer end()
		r, e := rc.RemoveNasRoutingContribution(t, &pb.RemoveNasRoutingContributionRequest{PolicyOwner: co.PolicyOwner, PolicyId: co.PolicyId, IdempotencyKey: fmt.Sprintf("remove-%d", time.Now().UnixNano())})
		log.Print("remove ", r, e)
	}()
	tick := time.NewTicker(5 * time.Second)
	defer tick.Stop()
	for {
		select {
		case <-ctx.Done():
			return nil
		case e := <-errs:
			return e
		case <-tick.C:
			if e := check(); e != nil {
				return e
			}
			if e := healthy(); e != nil {
				return e
			}
		}
	}
}
