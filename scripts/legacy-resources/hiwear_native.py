"""Red-only, API21 synthetic-AVD native fault classification. No raw log export."""
import re
import sys
from pathlib import Path

from evidence import hiwear_auto_failure_diagnostic

STEPS = ["observer"] + [host+"-"+step for host in ("menu", "recommend")
                        for step in ("open", "title", "button", "tap", "after", "retire")] + ["reopen"]
LIBS = {"libc", "libart", "libhwui", "libandroid_runtime", "libskia", "libbinder",
        "libgui", "libGLESv2", "libGLESv2_enc", "libEGL", "libutils", "libui",
        "libandroidfw", "libjavacore", "libcrypto", "libssl", "libcutils", "libicuuc"}
PID = r"([1-9][0-9]{0,6})"


def classify(result, suite, raw):
    if suite not in ("hiwear-auto-square", "hiwear-auto-round") or len(raw) > 1048576:
        return
    if not hiwear_auto_failure_diagnostic(result, suite, "21").endswith(" platformPair=Native-crash"):
        return
    shape = suite.rsplit("-", 1)[1]
    steps, debug = [], []
    for line in raw.replace("\r\n", "\n").split("\n"):
        step = re.fullmatch(r"I/HiwearAutoStep *\( *"+PID+r"\): "+shape+r" ([a-z-]{1,24})", line)
        if step:
            steps.append(step.groups())
        item = re.fullmatch(r"[IF]/DEBUG *\( *"+PID+r"\): ([ -~]{1,1024})", line)
        if item and steps:
            debug.append(item.groups())
    if not steps or [s for _,s in steps] != STEPS[:len(steps)] or len({pid for pid,_ in steps}) != 1:
        return
    pid, phase = steps[-1]
    summary = "API21 native lastStep="+phase
    headers = [i for i,(_,s) in enumerate(debug) if s.startswith("pid: ")]
    if len(headers) != 1:
        return summary
    start = headers[0]
    logger, header = debug[start]
    match = re.fullmatch("pid: "+pid+r", tid: "+PID+r", name: ([ -~]{1,32}?) +>>> com\.RobinNotBad\.BiliClient\.re\.test <<<", header)
    if not match or any(p != logger for p,_ in debug[start:]):
        return summary
    tid, name = match.groups()
    thread = "main" if tid == pid else "render" if name == "RenderThread" else "other"
    lines = [s for _,s in debug[start+1:]]
    signals = [s for s in lines if s.startswith("signal ")]
    if len(signals) != 1:
        return summary
    signal = re.fullmatch(r"signal (?:11 \(SIGSEGV\)|6 \(SIGABRT\)|7 \(SIGBUS\)|4 \(SIGILL\)|8 \(SIGFPE\)), code .*", signals[0])
    if not signal:
        return summary
    summary += " thread="+thread+" signal="+signals[0].split("(")[1].split(")")[0]
    if lines.count("backtrace:") != 1:
        return summary
    frames = []
    for i, line in enumerate(lines[lines.index("backtrace:")+1:][:4]):
        frame = re.fullmatch(r" +#0"+str(i)+r" +pc +[0-9a-f]{8} +([^ ]+)(?: .*)?", line)
        if not frame:
            break
        lib = re.fullmatch(r"/system/lib/(lib[A-Za-z0-9_]+)\.so", frame[1])
        frames.append(lib[1] if lib and lib[1] in LIBS else "other")
    return summary + (" libs="+",".join(frames) if frames else "")


if __name__ == "__main__":
    report = classify(Path(sys.argv[1]).read_bytes(), sys.argv[2],
                      sys.stdin.buffer.read(1048577).decode("ascii", "replace"))
    if report:
        print(report)
