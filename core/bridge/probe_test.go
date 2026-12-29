package main

import (
	"bytes"
	"encoding/hex"
	"fmt"
	"testing"
	"time"
)

func TestAndroidMO(t *testing.T) {
	// TPDU observed at the Android RIL, excludes the SMSC field.
	tp, e := hex.DecodeString("410008819811061000042E0605043E8100007B227563223A22554331222C226F70223A2270726F6265222C226964223A22313032323035227D")
	if e != nil {
		t.Fatal(e)
	}
	rp := join([]byte{0, 1, 0, 5, 0x81, 0x98, 0x11, 6, 0}, lv(tp))
	port, data := parse(rp)
	if port != 16001 || policy(data) == nil {
		t.Fatal("MO correlation")
	}
	for i := range rp {
		if port, _ := parse(rp[:i]); port != 0 {
			t.Fatal(i)
		}
	}
	rp[24] ^= 1
	if port, _ := parse(rp); port == 16001 {
		t.Fatal("other port")
	}
}
func TestLabMT(t *testing.T) {
	b := mt(16001, []byte("lab-123456"), 54)
	if int(b[2]) != len(b)-3 || b[0] != 9 || b[1] != 1 || b[3] != 1 || !bytes.Contains(b, []byte{6, 5, 4, 62, 129, 62, 129}) || !bytes.Contains(b, []byte("lab-123456")) {
		t.Fatal("MT framing")
	}
}
func TestFragments(t *testing.T) {
	for _, n := range []int{1, 124, 125, 126, 1024, 255 * chunk} {
		src := bytes.Repeat([]byte{0x42}, n)
		d := device{pending: map[uint32]partial{}, recent: map[uint32]time.Time{}}
		f := fragment(123, src)
		for i := len(f) - 1; i >= 0; i-- {
			id, data, ok := d.feed(f[i])
			if !ok || id != 123 || (i != 0 && data != nil) || (i == 0 && !bytes.Equal(src, data)) {
				t.Fatal(n, i)
			}
		}
	}
}
func TestPolicy(t *testing.T) {
	for op, act := range map[string]string{"sendIntent": "QOS_L1", "deleteIntent": "RESET"} {
		r := policy([]byte(fmt.Sprintf(`{"uc":"UC1","id":"abc","op":"%s"}`, op)))
		if !bytes.Contains(r, []byte(act)) || !bytes.Contains(r, []byte("abc")) {
			t.Fatal(op)
		}
	}
}
