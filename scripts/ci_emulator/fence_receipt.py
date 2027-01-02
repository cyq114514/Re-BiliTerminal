"""Validate the complete isolation transcript without echoing arbitrary guest output."""
import re
import sys

from preflight import RELOC

V4 = ["REBILI_PHASE=iptables:" + phase for phase in ("create", "rules", "verify")]
V6 = [line.replace("iptables", "ip6tables") for line in V4]
V6_ABSENT = ["REBILI_PHASE=ip6tables:absent"]
TERMINAL = ["REBILI_OFFLINE_GUARD_OK", "REBILI_GUEST_EXIT=0"]
LIMIT = 16384


def verified(raw, mode, adb_rc):
    if len(raw) > LIMIT:
        return False
    # shell-v1 may give CRCRLF. Never join a split token, trim a blank row,
    # or treat an incomplete final echo as a complete receipt.
    rows = re.sub(rb"\r{1,2}\n", b"\n", raw).decode("ascii", errors="replace").split("\n")
    complete = rows[-1] == ""
    rows = rows[:-1] if complete else rows
    if complete and adb_rc == "0":
        while rows and RELOC.fullmatch(rows[0]):
            rows.pop(0)
        if mode == "directory":
            return rows == ["REBILI_PRIVATE_DIR_OK"]
        # The guest always walks IPv4. Only the no-IPv6-stack branch
        # skips a family; require its explicit absence marker. Silently
        # missing IPv6 rows could otherwise mimic that successful branch.
        if mode == "guard" and rows in (V4 + V6_ABSENT + TERMINAL, V4 + V6 + TERMINAL):
            return True
    if mode == "guard":
        for row in rows:
            if row in V4 + V6 + V6_ABSENT or re.fullmatch(r"REBILI_(GUEST_EXIT|XT_RC)=[0-9]{1,3}", row):
                print(row, file=sys.stderr)
    return False


if __name__ == "__main__":
    sys.exit(0 if verified(sys.stdin.buffer.read(LIMIT + 1), *sys.argv[1:]) else 1)
