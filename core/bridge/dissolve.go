package main

import (
	"context"
	"encoding/json"
	"google.golang.org/protobuf/types/known/structpb"
	"log"
	"regexp"
	"strconv"
	"time"
)

type dissolveRequest struct {
	UC, Op, ID, GID string
	V               uint64
}

var validGID = regexp.MustCompile("^group-[a-f0-9]{32}$")
var validReq = regexp.MustCompile("^[a-f0-9]{1,8}$")

func readDissolve(p []byte) (dissolveRequest, bool) {
	var q dissolveRequest
	ok := len(p) <= 133 && json.Unmarshal(p, &q) == nil && q.UC == "UC1" && q.Op == "dissolve" && validReq.MatchString(q.ID) && validGID.MatchString(q.GID) && q.V > 0
	return q, ok
}
func (d *device) dissolve(q dissolveRequest) {
	defer func() { <-d.groupBusy }()
	ctx, end := context.WithTimeout(context.Background(), 8*time.Second)
	defer end()
	req, _ := structpb.NewStruct(map[string]any{"supi": d.supi, "gid": q.GID, "v": strconv.FormatUint(q.V, 10)})
	out := new(structpb.Struct)
	err := d.l.groupConn.Invoke(ctx, "/lab.acn.v1.Groups/Dissolve", req, out)
	act := out.GetFields()["act"].GetStringValue()
	if err != nil || act == "" {
		act = "UNCONFIRMED"
	}
	log.Printf("dissolve %s group=%s version=%d result=%s err=%v", d.supi, q.GID, q.V, act, err)
	data, _ := json.Marshal(map[string]any{"op": q.Op, "id": q.ID, "gid": q.GID, "v": q.V, "act": act})
	if len(data) <= 133 {
		select {
		case d.out <- packet{16001, data}:
		case <-time.After(time.Second):
			log.Printf("dissolve result queue full")
		}
	}
}
