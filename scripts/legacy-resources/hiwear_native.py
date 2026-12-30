"""Red-only, API21 synthetic-AVD native fault classification. No raw log export."""
import re
import sys
import subprocess
from pathlib import Path

from evidence import hiwear_auto_failure_diagnostic

STEPS = ["observer"] + [host+"-"+step for host in ("menu", "recommend")
                        for step in ("open", "title", "button", "tap", "after", "retire")] + ["reopen"]
for phase in ("menu-collect", "menu-gc-returned", "menu-prefs-start", "menu-prefs-committed"):
    STEPS.insert(STEPS.index("recommend-open"), phase)
STEPS.insert(STEPS.index("recommend-title")+1, "recommend-feed")
# Last observed checkpoint only. Never infer that cleanup completed from the last one.
STEPS.extend(("reopen-badge", "disable", "disabled-badge", "disabled-state",
              "disabled-owner", "off-reported"))
# Historical red receipts keep their original exact sequence. New runs only
# report a verified fixture frame boundary; they never claim an explicit GC.
NATURAL_STEPS = STEPS.copy()
NATURAL_STEPS[STEPS.index("menu-collect")] = "menu-frame-check"
NATURAL_STEPS[STEPS.index("menu-gc-returned")] = "menu-frames-released"
LIBS = {"libc", "libart", "libhwui", "libandroid_runtime", "libskia", "libbinder",
        "libgui", "libGLESv2", "libGLESv2_enc", "libEGL", "libutils", "libui",
        "libandroidfw", "libjavacore", "libcrypto", "libssl", "libcutils", "libicuuc"}
PID = r"([1-9][0-9]{0,6})"


def classify(result, suite, raw):
    if suite not in ("hiwear-auto-square", "hiwear-auto-round") or len(raw) > 1048576 or not raw.endswith("\n"):
        return
    if not hiwear_auto_failure_diagnostic(result, suite, "21").endswith(" platformPair=Native-crash"):
        return
    shape = suite.rsplit("-", 1)[1]
    steps, debug = [], []
    for line in raw.replace("\r\n", "\n").split("\n"):
        step = re.fullmatch(r"I/HiwearAutoStep *\( *"+PID+r"\): "+shape+r" ([a-z-]{1,24})", line)
        if step:
            if any(line.startswith("pid: ") for _,line in debug):
                return
            steps.append(step.groups())
        item = re.fullmatch(r"[IF]/DEBUG *\( *"+PID+r"\): ([ -~]{1,1024})", line)
        if item and steps:
            debug.append(item.groups())
    phases = [s for _,s in steps]
    if (not steps or not any(phases == order[:len(phases)] for order in (STEPS, NATURAL_STEPS))
            or len({pid for pid,_ in steps}) != 1):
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
    roles = {"RenderThread": "render", "HeapTaskDaemon": "heap", "FinalizerDaemon": "finalizer",
             "ReferenceQueueD": "reference", "JDWP": "debugger", "Signal Catcher": "signal"}
    roles.update({"GCDaemon":"gc", "HeapTrimmerDaem":"trim", "DefaultDispatch":"dispatcher",
                  "FinalizerWatchd":"watchdog", "ReferenceQueueD":"reference"})
    thread = "main" if tid == pid else roles.get(name, "other")
    if tid != pid and re.fullmatch(r"Binder_[0-9A-F]{1,4}", name):
        thread = "binder"
    lines = [s for _,s in debug[start+1:]]
    signals = [s for s in lines if s.startswith("signal ")]
    if len(signals) != 1 or lines[0] != signals[0]:
        return summary
    signal = re.fullmatch(r"signal (?:11 \(SIGSEGV\)|6 \(SIGABRT\)|7 \(SIGBUS\)|4 \(SIGILL\)|8 \(SIGFPE\)), code .*", signals[0])
    if not signal:
        return summary
    summary += " thread="+thread+" signal="+signals[0].split("(")[1].split(")")[0]
    if lines.count("backtrace:") != 1:
        return summary
    frames = []
    categories = []
    # Only known ART subsystem names, never the native PC, offset or raw symbol.
    symbols = {"gc::":"gc", "verifier::":"verify", "ClassLinker::":"class-link",
               "interpreter::":"interpreter", "JNI::":"jni", "Thread::":"thread",
               "mirror::":"mirror", "Monitor::":"monitor", "Runtime::":"runtime",
               "StackVisitor::":"stack", "instrumentation::":"instrumentation"}
    gc_scopes = []
    for i, line in enumerate(lines[lines.index("backtrace:")+1:][:4]):
        frame = re.fullmatch(r" +#0"+str(i)+r" +pc +[0-9a-f]{8} +([^ ]+)(?: .*)?", line)
        if not frame:
            break
        lib = re.fullmatch(r"/system/lib/(lib[A-Za-z0-9_]+)\.so", frame[1])
        frames.append(lib[1] if lib and lib[1] in LIBS else "other")
        if frames[-1] == "libart":
            for prefix, category in symbols.items():
                if re.fullmatch(r" +#0"+str(i)+r" +pc +[0-9a-f]{8} +/system/lib/libart\.so +\(art::"
                                +re.escape(prefix)+r"[A-Za-z_][ -~]*\)",line):
                    categories.append(str(i)+"-"+category)
                    if category == "gc":
                        scope = re.match(r" +\(art::gc::(collector|space|accounting|Heap)::[A-Za-z_]", line.split(".so", 1)[1])
                        if scope:
                            gc_scopes.append(str(i)+"-"+scope[1].lower())
                    break
    return (summary + (" libs="+",".join(frames) if frames else "")
            + (" art="+",".join(categories) if categories else "")
            + (" gcScope="+",".join(gc_scopes) if gc_scopes else ""))


def collect(result, suite):
    if not hiwear_auto_failure_diagnostic(result, suite, "21").endswith(" platformPair=Native-crash"):
        return
    try:
        raw = subprocess.check_output(["adb", "logcat", "-b", "main", "-b", "system", "-b", "crash",
                                       "-d", "-v", "brief", "-s", "HiwearAutoStep:I", "DEBUG:I", "*:S"],
                                      stderr=subprocess.DEVNULL, timeout=5)
    except (OSError, subprocess.SubprocessError):
        return
    return classify(result, suite, raw.decode("ascii", "replace"))


if __name__ == "__main__":
    report = collect(Path(sys.argv[1]).read_bytes(), sys.argv[2])
    if report:
        print(report)
