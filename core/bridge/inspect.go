package main

import (
	"context"
	"fmt"
	pb "github.com/acore2026/free6gc-api-go/free6gc/v1"
	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials/insecure"
	"os"
	"time"
)

func dial(addr string) *grpc.ClientConn {
	c, e := grpc.NewClient(addr, grpc.WithTransportCredentials(insecure.NewCredentials()))
	if e != nil {
		panic(e)
	}
	return c
}
func spec(uri string) *pb.NasRoutingContribution {
	m := &pb.NasMaskedBytes{Region: "nas", ByteOffset: 0, Mask: []byte{255, 255, 255, 255}, Equals: []byte{0x7e, 0, 0x67, 2}}
	return &pb.NasRoutingContribution{PolicyOwner: "sms-over-nas", PolicyId: "sms-over-nas", TargetModule: "smslab", TargetCall: "free6gc.v1.NasMessageIngress.RouteUplinkNas", TargetUri: uri, TargetRole: pb.NasRoutingTargetRole_NAS_ROUTING_TARGET_ROLE_EXTENSION_MODULE, Rules: []*pb.NasRoutingRule{{Name: "smslab-5gs-sms", MatchAll: []*pb.NasRoutingPredicate{{Predicate: &pb.NasRoutingPredicate_MaskedBytes{MaskedBytes: m}}}}}}
}
func inspect() {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	a := dial(os.Getenv("NAS_CODEC"))
	defer a.Close()
	b := dial(os.Getenv("NAS_SRF"))
	defer b.Close()
	ns := pb.NewNasCodecServiceClient(a)
	v, e := ns.BuildRegistrationAccept(ctx, &pb.BuildRegistrationAcceptRequest{Supi: ue, Ref: &pb.ProcedureRef{ProcedureId: fmt.Sprintf("sms-research-%d", time.Now().UnixNano())}})
	if e != nil {
		fmt.Println("build", e)
	} else if p := v.GetNasPdu(); len(p) >= 5 {
		fmt.Printf("codec build only prefix=%x SMSAllowed=%t\n", p[:5], p[4]&8 != 0)
	}
	rc := pb.NewNasRoutingControlClient(b)
	ls, e := rc.ListNasRoutingContributions(ctx, &pb.ListNasRoutingContributionsRequest{})
	fmt.Println("route list", ls, e)
	vr, e := rc.ValidateNasRoutingContribution(ctx, &pb.ValidateNasRoutingContributionRequest{Contribution: spec("http://" + os.Getenv("SMS_BRIDGE_ADDR"))})
	fmt.Println("validate only", vr, e)
}
