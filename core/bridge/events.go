package main

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	pb "github.com/acore2026/free6gc-api-go/free6gc/v1"
	"google.golang.org/protobuf/proto"
	"log"
	"os"
	"path/filepath"
	"strings"
)

// ACF emits results to the owner of the workflow. Preserve other CSF routes.
func (l *lab) ContinueProcedure(ctx context.Context, e *pb.ProcedureEvent) (*pb.ProcedureEventResult, error) {
	if !from(ctx, os.Getenv("NAS_ACF")) || e.GetSourceModule() != "acf" {
		return &pb.ProcedureEventResult{Cause: "unbound"}, nil
	}
	if !strings.HasPrefix(e.ProcedureId, "sms-") {
		return l.csf.ContinueProcedure(ctx, e)
	}
	return saveEvent("group-events", e)
}
func saveEvent(dir string, e *pb.ProcedureEvent) (*pb.ProcedureEventResult, error) {
	var body struct {
		Group   string `json:"group_id"`
		Version uint64 `json:"group_version"`
		Result  string
		Members []struct{ Status string } `json:"member_results"`
	}
	want := map[string]string{"acn.group.configuration_succeeded.v1": "CONFIGURATION_SUCCEEDED", "acn.group.configuration_failed.v1": "CONFIGURATION_FAILED", "acn.group.compensation_completed.v1": "COMPENSATION_COMPLETED"}[e.EventType]
	if want == "" || json.Unmarshal(e.PayloadJson, &body) != nil || body.Group == "" || body.Version == 0 || body.Result != want || !strings.HasPrefix(e.EventId, body.Group+":") || !strings.HasSuffix(e.EventId, ":"+e.ProcedureId+":"+e.EventType) {
		return &pb.ProcedureEventResult{Cause: "invalid_event"}, nil
	}
	if want == "CONFIGURATION_SUCCEEDED" {
		if len(body.Members) != 2 || body.Members[0].Status != "accepted" || body.Members[1].Status != "accepted" {
			return &pb.ProcedureEventResult{Cause: "missing_ack"}, nil
		}
	}
	if err := os.MkdirAll(dir, 0700); err != nil {
		return nil, err
	}
	key := filepath.Join(dir, fmt.Sprintf("%x.pb", sha256.Sum256([]byte(e.EventId))))
	raw, err := proto.MarshalOptions{Deterministic: true}.Marshal(e)
	if err != nil {
		return nil, err
	}
	temp, err := os.CreateTemp(dir, "pending-")
	if err != nil {
		return nil, err
	}
	defer os.Remove(temp.Name())
	_, err = temp.Write(raw)
	if err == nil {
		err = temp.Sync()
	}
	ce := temp.Close()
	if err != nil {
		return nil, err
	}
	if ce != nil {
		return nil, ce
	}
	if err = os.Link(temp.Name(), key); os.IsExist(err) {
		prev, err := os.ReadFile(key)
		if err != nil {
			return nil, err
		}
		var prior pb.ProcedureEvent
		if proto.Unmarshal(prev, &prior) != nil || !bytes.Equal(prior.PayloadJson, e.PayloadJson) {
			return &pb.ProcedureEventResult{Cause: "conflict"}, nil
		}
		return &pb.ProcedureEventResult{Accepted: true, Cause: "duplicate"}, nil
	} else if err != nil {
		return nil, err
	}
	log.Printf("ACF group event %s v%d %s", body.Group, body.Version, body.Result)
	return &pb.ProcedureEventResult{Accepted: true}, nil
}
