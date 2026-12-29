package main

import (
	"bytes"
	"compress/zlib"
	"crypto/rand"
	_ "embed"
	"encoding/binary"
	"fmt"
	"io"
	"log"
	"time"
)

// Frozen ACN field templates only. Never populate this from live subscriber data.
//
//go:embed sms_v3.dict
var smsDict []byte

const maxWire = 255 * chunk

type transaction struct {
	id uint32
	v2 bool
	at time.Time
}

func newID() uint32   { var b [4]byte; rand.Read(b[:]); return binary.BigEndian.Uint32(b[:]) }
func parts(n int) int { return (n + chunk - 1) / chunk }
func pack(w []byte, v2 bool) (byte, []byte) {
	if !v2 {
		return 1, w
	}
	if len(w) > chunk {
		var b bytes.Buffer
		z, _ := zlib.NewWriterLevel(&b, zlib.BestCompression)
		z.Write(w)
		z.Close()
		if parts(b.Len()) < parts(len(w)) {
			return 0x82, b.Bytes()
		}
	}
	return 2, w
}
func unpack(v byte, p []byte) ([]byte, error) {
	if len(p) == 0 || len(p) > maxWire {
		return nil, fmt.Errorf("size")
	}
	if v == 1 || v == 2 || v == 3 {
		return p, nil
	}
	if v != 0x82 && v != 0x83 {
		return nil, fmt.Errorf("version")
	}
	r := bytes.NewReader(p)
	var z io.ReadCloser
	var e error
	if v == 0x83 {
		if len(p) < 6 || p[1]&32 == 0 {
			return nil, fmt.Errorf("missing SMS dictionary")
		}
		z, e = zlib.NewReaderDict(r, smsDict)
	} else {
		z, e = zlib.NewReader(r)
	}
	if e != nil {
		return nil, e
	}
	defer z.Close()
	w, e := io.ReadAll(io.LimitReader(z, maxWire+1))
	if e != nil || len(w) > maxWire || len(w) == 0 || r.Len() != 0 {
		return nil, fmt.Errorf("invalid zlib frame")
	}
	return w, nil
}
func encodeParts(id uint32, w []byte, v2 bool) [][]byte {
	return encodePartsMode(id, w, v2, false)
}
func encodePartsMode(id uint32, w []byte, v2, dict bool) [][]byte {
	version, p := pack(w, v2)
	if v2 && dict && parts(len(p)) > 1 {
		var b bytes.Buffer
		z, _ := zlib.NewWriterLevelDict(&b, zlib.BestCompression, smsDict)
		z.Write(w)
		z.Close()
		if parts(b.Len()) < parts(len(p)) {
			version, p = 0x83, b.Bytes()
		}
	}
	out := fragment(id, p)
	for _, f := range out {
		f[1] = version
	}
	log.Printf("ACN DL id=%08x codec=%02x bytes=%d wire=%d sms=%d", id, version, len(w), len(p), len(out))
	return out
}
