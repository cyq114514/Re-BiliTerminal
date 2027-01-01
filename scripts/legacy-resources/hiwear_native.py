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
LIBS = {"libc", "libart", "libhwui", "libandroid_runtime", "libskia", "libbinder",
        "libgui", "libGLESv2", "libGLESv2_enc", "libEGL", "libutils", "libui",
        "libandroidfw", "libjavacore", "libcrypto", "libssl", "libcutils", "libicuuc"}
PID = r"([1-9][0-9]{0,6})"



def round_gc_relpcs(raw, pid, logger, header, signal_line):
    """Red-only hint: four module-relative PCs, never an ELF match or a test receipt."""
    unknown = "UNKNOWN"
    if not re.fullmatch(r"signal 11 \(SIGSEGV\), code -?[0-9]{1,3} \([A-Z][A-Z0-9_]{0,31}\), "
                        r"fault addr (?:0x[0-9a-f]{1,8}|[0-9a-f]{8}|--------|\(nil\))", signal_line):
        return unknown
    rows = raw.replace("\r\n", "\n").split("\n")
    checkpoint = re.compile(r"I/HiwearAutoStep *\( *"+re.escape(pid)+r"\): round disabled-badge")
    positions = [i for i, line in enumerate(rows) if checkpoint.fullmatch(line)]
    if len(positions) != 1 or rows[-1] != "":
        return unknown
    # Unlike the old coarse classification, keep physical log record boundaries:
    # never join frames across a malformed/foreign line that a filter ignored.
    record = re.compile(r"[IF]/DEBUG *\( *"+re.escape(logger)+r"\): ([ -~]{0,1024})")
    messages = []
    for line in rows[positions[0]+1:-1]:
        if line in ("--------- beginning of main", "--------- beginning of system",
                    "--------- beginning of crash") and not messages:
            continue
        item = record.fullmatch(line)
        if not item:
            return unknown
        messages.append(item[1])
    heads = [i for i, msg in enumerate(messages) if msg.lstrip().startswith("pid:")]
    if len(heads) != 1 or messages[heads[0]] != header:
        return unknown
    # Frames have debuggerd's logger PID, not a second target TID. Use only the
    # initial crashing-thread header and refuse inserted/repeated thread markers.
    if any(re.match(r"\s*(?:pid|tid|thread)\b", msg, re.I) for i,msg in enumerate(messages)
           if i != heads[0]):
        return unknown
    if messages[heads[0]+1:heads[0]+2] != [signal_line]:
        return unknown
    if [msg for msg in messages if msg.lstrip().startswith("signal ")] != [signal_line]:
        return unknown
    blocks = [i for i,msg in enumerate(messages) if msg.strip() == "backtrace:"]
    if len(blocks) != 1 or blocks[0] <= heads[0]+1 or messages[blocks[0]] != "backtrace:":
        return unknown
    # Between the primary signal and its backtrace the Android 5 x86 formatter
    # may emit blank rows and register rows. Do not cross a secondary thread,
    # free text, or another debuggerd section. Nothing here is ever exported.
    reg = r"(?:eax|ebx|ecx|edx|esi|edi|ebp|esp|eip|eflags|flags|efl|e?cs|e?ds|e?es|e?fs|e?gs|e?ss|xcs|xds|xes|xfs|xgs|xss|orig_eax)"
    regs = re.compile(r"\s*"+reg+r" +[0-9a-f]{4,8}(?: +"+reg+r" +[0-9a-f]{4,8}){0,7} *")
    if any(msg.strip() and not regs.fullmatch(msg) for msg in messages[heads[0]+2:blocks[0]]):
        return unknown
    stack = messages[blocks[0]+1:]
    low = [m[1] for msg in messages if (m := re.match(r" *#0([0-3]) +pc\b", msg))]
    if len(stack) < 5 or low != list("0123"):
        return unknown
    # Require a completed first four-frame block; never allow a truncated fourth frame.
    if not (re.match(r" +#04 +pc +[0-9a-f]{8} +/", stack[4]) or
            stack[4] in ("", "stack:")):
        return unknown
    pcs = []
    for i, msg in enumerate(stack[:4]):
        m = re.fullmatch(r" +#0"+str(i)+r" +pc +([0-9a-f]{8}) +/system/lib/libart\.so"
                         r"(?: +\(art::[A-Za-z_~][A-Za-z0-9_:<>, *&().+~\[\]-]{0,384}\))?", msg)
        # Reject null/large values even in syntactically valid rows; this ceiling
        # is a conservative disclosure limit, not evidence of any ELF's extent.
        if not m or not 0 < int(m[1], 16) < 0x01000000:
            return unknown
        pcs.append(m[1])
    return ",".join(pcs)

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
    identity = ""
    if (suite == "hiwear-auto-round" and phase == "disabled-badge" and thread == "gc"
            and signals[0].startswith("signal 11 (SIGSEGV),")):
        envelope = (b"INSTRUMENTATION_RESULT: shortMsg=Native crash\n"
                    b"INSTRUMENTATION_RESULT: longMsg=Native crash: Segmentation fault\n"
                    b"INSTRUMENTATION_CODE: 0\n")
        paired = isinstance(result, bytes) and result.endswith((envelope, envelope.replace(b"\n", b"\r\n")))
        value = round_gc_relpcs(raw, pid, logger, header, signals[0]) if paired else "UNKNOWN"
        identity = " relpc4="+value+" exactElf=UNKNOWN"
    return (summary + (" libs="+",".join(frames) if frames else "")
            + (" art="+",".join(categories) if categories else "")
            + (" gcScope="+",".join(gc_scopes) if gc_scopes else "") + identity)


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
