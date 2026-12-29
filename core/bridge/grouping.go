package main

import (
	"context"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"github.com/acore2026/free6gc-lib/nas/acn"
	api "github.com/acore2026/free6gc/ec/acf/api"
	"google.golang.org/protobuf/types/known/timestamppb"
	"log"
	"time"
)

// Run the lab ACN group-create workflow through ACF, keeping uplink available
// for invitation and configuration responses while CreateGroup is waiting.
func (d *device) group(w []byte, id uint32) {
	defer func() { <-d.groupBusy }()
	ctx, end := context.WithTimeout(context.Background(), 100*time.Second)
	defer end()
	c := d.l.groups
	x, e := c.DecodeGroupingRequest(ctx, &api.DecodeGroupingRequestRequest{NasPdu: w})
	var config struct {
		DNN   string
		Scope string
		Max   int `json:"max_members"`
	}
	if e != nil || len(x.TargetAgentIds) != 1 || json.Unmarshal(x.GroupConfigJson, &config) != nil || config.DNN != "internet" || config.Scope != "private" || config.Max != 2 {
		log.Printf("group invalid id=%08x %v", id, e)
		reject, _ := acn.EncodePlainNAS(&acn.AgentGroupingReject{Header: acn.Header{TransactionID: w[8]}, Cause: acn.GroupingRejectInternalError})
		if len(reject) > 0 {
			d.enqueue(id, reject, true)
		}
		return
	}
	g, e := c.CreateGroup(ctx, &api.CreateGroupRequest{SourceAgentId: x.SourceAgentId, TargetAgentIds: x.TargetAgentIds, Timestamp: x.Timestamp, Proof: x.Proof, SourceSupi: d.supi, GroupConfigJson: x.GroupConfigJson, SourceTransactionId: x.TransactionId})
	if e != nil {
		log.Printf("group create id=%08x err=%v", id, e)
		return
	}
	log.Printf("group id=%s version=%d reused=%t", g.GroupId, g.GroupVersion, g.AlreadyConfigured)
	if g.AlreadyConfigured {
		return
	}
	result, e := c.ApplyGroupNetwork(ctx, &api.ApplyGroupNetworkRequest{GroupId: g.GroupId, GroupVersion: g.GroupVersion, Dnn: g.Dnn, MemberBindings: g.MemberBindings})
	if e != nil {
		log.Printf("group apply %v", e)
		return
	}
	log.Printf("VN id=%s result=%v policy=%d upf=%d cause=%s %s", g.GroupId, result.Result, result.PolicyGeneration, result.UpfGeneration, result.Cause, result.Detail)
	policy := api.GroupPolicyApplyResult_GROUP_POLICY_APPLY_RESULT_FAILURE
	if result.Result == api.GroupNetworkResult_GROUP_NETWORK_RESULT_SUCCESS {
		policy = api.GroupPolicyApplyResult_GROUP_POLICY_APPLY_RESULT_SUCCESS
	}
	out, e := c.RecordGroupPolicyResult(ctx, &api.GroupPolicyResultRequest{
		ProcedureId: fmt.Sprintf("sms-%08x-%d", id, time.Now().UnixMilli()), GroupId: g.GroupId, GroupVersion: g.GroupVersion, Result: policy,
		SourceTransactionId: x.TransactionId, Cause: result.Cause, RelatedAgentId: result.RelatedAgentId, CompletedAt: timestamppb.Now(),
		MemberNetworkConfigurations: result.MemberNetworkConfigurations, PolicyGeneration: result.PolicyGeneration, UpfGeneration: result.UpfGeneration})
	log.Printf("group id=%s policy ack=%v err=%v", g.GroupId, out.GetState(), e)
}
func (d *device) enqueue(id uint32, p []byte, v2 bool) bool {
	mode := byte(1)
	if v2 {
		mode = 2
	}
	select {
	case d.out <- packet{16002, join(binary.BigEndian.AppendUint32(nil, id), []byte{mode}, p)}:
		return true
	default:
		return false
	}
}
