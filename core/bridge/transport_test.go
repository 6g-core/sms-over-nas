package main

import (
	"bytes"
	pb "github.com/acore2026/free6gc-api-go/free6gc/v1"
	"testing"
	"time"
)

func TestCompressionLimits(t *testing.T) {
	for _, n := range []int{1, 125, 126, 1800, maxWire} {
		x := bytes.Repeat([]byte("a"), n)
		f := encodeParts(123, x, true)
		d := device{pending: map[uint32]partial{}, recent: map[uint32]time.Time{}}
		for j := len(f) - 1; j >= 0; j-- {
			_, y, ok := d.feed(f[j])
			if !ok || j == 0 && !bytes.Equal(x, y) {
				t.Fatal(n, j)
			}
		}
		if n > 125 && len(f) >= parts(n) {
			t.Fatal("savings")
		}
	}
	_, p := pack(bytes.Repeat([]byte("b"), maxWire+1), true)
	for _, b := range [][]byte{p, p[:len(p)-1], append(p, 0)} {
		if _, e := unpack(130, b); e == nil {
			t.Fatal("invalid compression")
		}
	}
	d := device{pending: map[uint32]partial{}, recent: map[uint32]time.Time{}}
	f := fragment(7, make([]byte, 126))
	d.feed(f[0])
	f[1][1] = 2
	if _, _, ok := d.feed(f[1]); ok {
		t.Fatal("mixed version")
	}
}
func TestGroupEvent(t *testing.T) {
	dir := t.TempDir()
	e := &pb.ProcedureEvent{EventId: "group-a:1:sms-x:acn.group.configuration_succeeded.v1", EventType: "acn.group.configuration_succeeded.v1", ProcedureId: "sms-x", PayloadJson: []byte(`{"group_id":"group-a","group_version":1,"result":"CONFIGURATION_SUCCEEDED","member_results":[{"status":"accepted"},{"status":"accepted"}]}`)}
	for i := 0; i < 2; i++ {
		r, err := saveEvent(dir, e)
		if err != nil || !r.Accepted || (i == 1 && r.Cause != "duplicate") {
			t.Fatal(i, r, err)
		}
	}
	e.PayloadJson = []byte(`{}`)
	if r, _ := saveEvent(dir, e); r.GetAccepted() {
		t.Fatal("missing result")
	}
}
func TestDictionaryInteroperability(t *testing.T) {
	if len(smsDict) != 2453 {
		t.Fatal("dictionary size changed")
	}
	d := device{pending: map[uint32]partial{}, recent: map[uint32]time.Time{}}
	f := encodePartsMode(157, smsDict, true, true)
	if f[0][1] != 131 || !bytes.Equal(f[0][10:14], []byte{0x6b, 0x83, 0x32, 0xa3}) {
		t.Fatal("zlib dictionary mismatch")
	}
	for j := len(f) - 1; j >= 0; j-- {
		_, got, ok := d.feed(f[j])
		if !ok || j == 0 && !bytes.Equal(got, smsDict) {
			t.Fatal("round trip")
		}
	}
	for _, v := range []byte{1, 2, 3} {
		if got, e := unpack(v, []byte("abc")); e != nil || string(got) != "abc" {
			t.Fatal("raw")
		}
	}
	if _, err := unpack(131, f[0][8:len(f[0])-1]); err == nil {
		t.Fatal("truncated")
	}
	f[0][10] ^= 1
	if _, err := unpack(131, f[0][8:]); err == nil {
		t.Fatal("wrong dictionary")
	}
	if x := encodePartsMode(158, smsDict, true, false); x[0][1] == 131 {
		t.Fatal("no negotiation")
	}
}
