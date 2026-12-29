"""Two-member private lab group. Check the published identity and signed member bindings."""

import base64, json, os, time, ipaddress
from datetime import datetime
from pathlib import Path
from cryptography.hazmat.primitives.serialization import load_der_public_key
from .security import verify_proof

from .sms_nas import SmsRuntimeTransport, lab_imsi


def core_key():
    return load_der_public_key(base64.b64decode(os.environ["ACN_CORE_SPKI"], validate=True))


def path():
    return (
        Path(os.environ.get("XDG_STATE_HOME", Path.home() / ".local/state"))
        / "agent-sdk"
        / "sms-group.json"
    )


def snapshot():
    try:
        return json.loads(path().read_text())
    except FileNotFoundError:
        return {}


def identity():
    for profile in (path().parent / "agents").glob("*.json"):
        value = json.loads(profile.read_text())
        if value.get("runtime") == {"host": SmsRuntimeTransport().state_host, "port": 16002}:
            return value["profile"]["agent_id"]
    raise ValueError("no lab agent profile")


def handle(kind, data):
    local = identity()
    if kind == 16:
        i = data["group_info"]
        if (
            i["target_agent_id"] != local
            or not data["group_administrator"]["agent_id"]
            or data["group_administrator"]["agent_id"] == local
        ):
            raise ValueError("foreign invitation")
        return i["group_id"]
    if (
        kind != 18
        or data.get("target_agent_id") != local
        or data.get("notification_type")
        not in ("acf_group_config", "acf_group_invalidated")
    ):
        raise ValueError("group config")
    verify_proof(data, core_key(), expected_purpose="assertionMethod")
    if (
        abs(
            datetime.fromisoformat(data["timestamp"].replace("Z", "+00:00")).timestamp()
            - time.time()
        )
        > 300
    ):
        raise ValueError("stale config")
    gid = data["group_id"]
    version = data["group_version"]
    if not gid or not isinstance(version, int) or version < 1:
        raise ValueError("invalid group version")
    tomb = path().with_name("sms-retired.json")
    retired = json.loads(tomb.read_text()) if tomb.exists() else {}
    retired = {k: v for k, v in retired.items() if v[1] > time.time() - 660}
    if data["notification_type"] == "acf_group_invalidated":
        retired[gid] = [max(version, retired.get(gid, [0])[0]), time.time()]
        tmp = tomb.with_suffix(".tmp")
        tmp.write_text(json.dumps(retired))
        tmp.chmod(0o600)
        tmp.replace(tomb)
        existing = snapshot()
        if existing.get("group_id") == gid and existing["group_version"] == version:
            path().unlink(missing_ok=True)
        return gid
    if gid in retired and retired[gid][0] >= version:
        raise ValueError("invalidated group")
    members = data["members"]
    if len(members) not in (1, 2) or local not in members:
        raise ValueError("group members")
    for k in members:
        s = lab_imsi("00102", "ACN_LAB_IMSI" if k == local else "ACN_PEER_IMSI")
        item = members[k]
        if (
            item["agent_id"] != k
            or item["supi"] != "imsi-" + s
            or ipaddress.ip_address(item["agent_ip"])
            not in ipaddress.ip_network("10.60.0.0/16")
        ):
            raise ValueError("member binding")
    old = snapshot()
    if (
        old.get("group_id") == data["group_id"]
        and old["group_version"] > data["group_version"]
    ):
        raise ValueError("stale version")
    if len(members) == 1 and old.get("group_id") != gid:
        # A late solo update must not evict a different active pairing.
        return gid
    p = path()
    p.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    temp = p.with_suffix(".tmp")
    temp.write_text(json.dumps(data))
    temp.chmod(0o600)
    temp.replace(p)
    return data["group_id"]
