import json, re, sys
from pathlib import Path
roles = {"round-watch": ("baseline", "30"), "small-phone": ("fixed", "26")}
branch = "test/api19-cache-ab"
repo = "cyq114514/Re-BiliTerminal"
def check(pins, event, device):
    if len(pins) != 4 or any(not re.fullmatch(r"[0-9a-f]{40}", s) for s in pins):
        raise ValueError("Replace all four UNSET pins with verified full SHAs")
    if len(set(pins[1:])) != 3:
        raise ValueError("Three distinct landed changes required")
    pr = event.get("pull_request", {})
    head, base = pr.get("head", {}), pr.get("base", {})
    if (head.get("ref") != branch or head.get("repo", {}).get("full_name") != repo
        or base.get("ref") != "main" or base.get("repo", {}).get("full_name") != repo
        or base.get("sha") != pins[0]):
        raise ValueError("PR scope or exact main base mismatch")
    if device not in roles:
        raise ValueError("Unsupported host role")
    return (*roles[device], *pins)
if __name__ == "__main__":
    try:
        print("\n".join(check(Path(sys.argv[1]).read_text().splitlines(),
            json.loads(Path(sys.argv[2]).read_text()), sys.argv[3])))
    except (ValueError, OSError, AttributeError, TypeError, IndexError) as e:
        sys.exit("API19 A/B refused: " + str(e))
