import ipaddress
import asyncio, sys, time, os, select, re
from agent_sdk.sms_group import identity, snapshot
from agent_sdk.sms_nas import RM520, Inbox, lab_imsi
from agent_sdk import AgentSdk


# Publish only numeric measurements from the existing serving-cell poll.
class ListeningModem(RM520):
    def at(self, command):
        reply = super().at(command)
        if command == 'AT+QENG="servingcell"':
            try:
                row = next(x.split(',') for x in reply.splitlines()
                           if x.startswith('+QENG: "servingcell",'))
                if row[2] == '"NR5G-SA"':
                    band, p, q, s = (int(row[i]) for i in (10, 12, 13, 14))
                    if 0 < band <= 1024 and -156 <= p <= -20 and -50 <= q <= 20 and -50 <= s <= 60:
                        name = f'/run/user/{os.getuid()}/sky-nr.signal'
                        tmp = name + '.part'
                        with open(tmp, 'w', encoding='ascii') as stream:
                            print(time.clock_gettime_ns(time.CLOCK_BOOTTIME), band, p, q, s, file=stream)
                        os.replace(tmp, name)
            except (StopIteration, IndexError, OSError, ValueError):
                pass
        return reply



def keep_lab_link(m):
    # An active CID alone does not guarantee a route for network-initiated SMS.
    if not any(
        line.startswith('+CGDCONT: 1,"IP","internet",')
        for line in m.at("AT+CGDCONT?").splitlines()
    ):
        return False
    if not re.search(r'\+CGPADDR: 1,"10\.60\.\d+\.\d+"', m.at("AT+CGPADDR=1")):
        return False
    m.check()
    target = ipaddress.IPv4Address(os.environ["SMS_PING_IP"])
    result = m.at(f'AT+QPING=1,"{target}",2,1')
    deadline = time.monotonic() + 3.5
    while time.monotonic() < deadline:
        if f'+QPING: 0,"{target}",' in result:
            print(
                "Lab link OK",
                next(
                    line
                    for line in result.splitlines()
                    if line.startswith("+QPING: 0,")
                ),
            )
            return True
        if re.search(r"\+QPING: [1-9]", result):
            break
        if not select.select([m.p.stdout], [], [], max(0, deadline - time.monotonic()))[
            0
        ]:
            break
        data = os.read(m.p.stdout.fileno(), 65536)
        if not data:
            break
        result += data.decode("ascii", "ignore")
    print(
        "Lab link unconfirmed",
        [line for line in result.splitlines() if line.startswith("+QPING:")],
    )
    return False


async def create():
    sdk = AgentSdk()
    try:
        await sdk.init_control(
            channel="sms", service_endpoint="http://127.0.0.1:18791/A2A/message"
        )
        local = identity()
        peer = (
            sys.argv[2]
            if len(sys.argv) == 3
            else next(
                (aid for aid in snapshot().get("members", {}) if aid != local), None
            )
        )
        if not peer or peer == local:
            raise ValueError("pass the peer DID or accept a group first")
        print(
            await sdk.create_group(local, [peer], "RM520-C6", "internet", max_members=2)
        )
    finally:
        await sdk.close()


if __name__ == "__main__":
    if sys.argv[1:2] == ["create"] and len(sys.argv) in (2, 3):
        asyncio.run(create())
    elif sys.argv[1:] == ["listen"]:
        box = Inbox()
        # Restore the 00102 lab session lost when the radio restarts.
        check_after = ping_after = 0.0

        while True:
            try:
                with ListeningModem("00102", listener=True) as m:
                    print("AT listener ready", flush=True)
                    next_scan = check_network = burst_until = 0.0
                    while not m.foreground_waiting():
                        if time.monotonic() >= check_network:
                            if lab_imsi(m.plmn) not in m.at("AT+CIMI").splitlines():
                                raise ConnectionError("unexpected SIM")
                            m.check()
                            check_network = time.monotonic() + 4
                        if time.monotonic() >= next_scan or m.new_sms:
                            if m.drain(box):
                                burst_until = time.monotonic() + 2.5
                            now = time.monotonic()
                            next_scan = now + (0.06 if now < burst_until else 0.32)
                        if os.getenv("SMS_RESTORE_CID") == "1" and time.monotonic() >= check_after:
                            check_after = time.monotonic() + 20
                            if "+CGACT: 1,0" in m.at("AT+CGACT?").splitlines() and any(
                                x.startswith('+CGDCONT: 1,"IP","internet",')
                                for x in m.at("AT+CGDCONT?").splitlines()
                            ):
                                m.check()
                                check_after = time.monotonic() + 90
                                ping_after = 0.0
                                m.exchange(r"AT+CGACT=1,1\r", 35)
                                print(
                                    "Lab CID 1 restored",
                                    m.at("AT+CGPADDR=1").strip(),
                                    flush=True,
                                )
                        if os.getenv("SMS_PING_IP") and time.monotonic() >= ping_after:
                            ping_after = time.monotonic() + 15
                            if keep_lab_link(m):
                                ping_after = time.monotonic() + 90
                        if m.wait_sms(min(0.16, max(0, next_scan - time.monotonic()))):
                            next_scan = 0.0
                time.sleep(0.08)
                continue
            except BlockingIOError:
                time.sleep(0.18)
                continue
            except ConnectionError as e:
                check_after = ping_after = 0.0
                print("waiting", str(e), flush=True)
            except Exception as e:
                print("waiting", str(e), flush=True)
            time.sleep(2)
    else:
        sys.exit("use create or listen")
