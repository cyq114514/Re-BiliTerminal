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


# Only positive observations in the same four frames as the existing summary.
# API21 debuggerd logs HEADER and BACKTRACE, but not STACK or MAPS. Never
# infer a complete trace, invoking thread, or GC cause from this prefix.
MS_SITES = {
    "ScanObject": "scan", "ProcessMarkStack": "stack", "ProcessMarkStackParallel": "stack",
    "MarkObject": "object", "MarkObjectNonNull": "object", "MarkingPhase": "mark",
    "MarkRoots": "roots", "MarkThreadRoots": "roots", "MarkConcurrentRoots": "roots",
    "MarkReachableObjects": "mark", "RecursiveMarkDirtyObjects": "dirty",
    "MarkRootsCheckpoint": "roots", "ProcessReferences": "refs", "Sweep": "sweep",
    "SweepArray": "sweep", "SweepSystemWeaks": "weak", "ReclaimPhase": "reclaim",
}


def intact_prefix(raw, shape, steps, logger, header, compatible_orders):
    # Recheck physical records independently of the historical lossy summary.
    # device.sh runs square then round on the same AVD, never the reverse.
    pid = steps[0][0]
    prior, banners, block = [], set(), []
    seen = 0
    records = raw.replace("\r\n", "\n")[:-1].split("\n")
    # android-5.0.2_r1 debuggerd/tombstone.cpp:776 emits one final ALOGI
    # with a leading newline. Brief format prefixes both lines identically.
    tag = "I/DEBUG   ("+logger.rjust(5)+"): "
    if (len(records) >= 2 and records[-2] == tag and records[-1].startswith(tag)
            and re.fullmatch(r"Tombstone written to: /data/tombstones/tombstone_0[0-9]",
                             records[-1][len(tag):])):
        del records[-2:]
    for line in records:
        if not block:
            banner = re.fullmatch(r"--------- beginning of (main|system|crash)", line)
            if banner:
                if banner[1] in banners or len(prior) not in (0, len(STEPS)) or seen not in (0, len(steps)):
                    return False
                banners.add(banner[1])
                continue
            step = re.fullmatch(r"I/HiwearAutoStep *\( *"+PID+r"\): (square|round) ([a-z-]{1,24})", line)
            if step:
                if step[2] == shape:
                    seen += 1  # Already checked for order and PID by classify.
                elif shape != "round" or seen or len(prior) >= len(STEPS):
                    return False
                else:
                    prior.append((step[1], step[3]))
                continue
        item = re.fullmatch(r"[IF]/DEBUG *\( *"+logger+r"\): ([ -~]{0,1024})", line)
        if not item or seen != len(steps):
            return False
        block.append(item[1])
    # If current phases have not yet diverged, either complete exact prior
    # sequence is compatible. Once they diverge, both shapes in the same
    # run must use the same exact sequence; mixed or partial runs are noise.
    if logger == pid or (prior and (prior[0][0] in (pid, logger)
                                    or not any(prior == [(prior[0][0], s) for s in order]
                                               for order in compatible_orders))):
        return False

    # android-5.0.2_r1 debuggerd/tombstone.cpp and x86/machine.cpp.
    # Accept the complete preamble/register groups or their absence. Only
    # the leading newline of "\nbacktrace:\n" can give an empty DEBUG row.
    if block[:1] == [" ".join(["***"]*16)]:
        if (len(block) < 4 or not re.fullmatch(r"Build fingerprint: '[^']+'", block[1])
                or not re.fullmatch(r"Revision: '[^']+'", block[2]) or block[3] != "ABI: 'x86'"):
            return False
        block = block[4:]
    if len(block) < 7 or block[0] != header:
        return False
    pos = 2  # The original parser already binds the signal immediately after pid.
    if block[pos].startswith("    eax "):
        for keys in ("eax ebx ecx edx", "esi edi", "xcs xds xes xfs xss", "eip ebp esp flags"):
            if not re.fullmatch("    "+"  ".join(k+" [0-9a-f]{8}" for k in keys.split()), block[pos]):
                return False
            pos += 1
    if block[pos] == "":
        pos += 1
    return (block[pos:pos+1] == ["backtrace:"] and len(block) >= pos+5
            and all(re.fullmatch(r" +#%02d +pc +[0-9a-f]{8} +[^ ]+.*" % i, row)
                    for i, row in enumerate(block[pos+1:])))


def collector_prefix(lines):
    signal = re.fullmatch(r"signal 11 \(SIGSEGV\), code (1 \(SEGV_MAPERR\)|2 \(SEGV_ACCERR\)), "
                          r"fault addr (?:0x[0-9a-f]{1,8}|0|\(nil\))", lines[0])
    if not signal:
        return ""
    start = lines.index("backtrace:") + 1
    if len(lines) < start+4 or any(re.match(r" +#0[0-3] ", s) for s in lines[start+4:]):
        return ""
    sites = []
    for i, line in enumerate(lines[start:start+4]):
        # Requiring the exact library and sequence prevents a match in arguments,
        # another library, or unrelated text after an incomplete frame.
        frame = re.fullmatch(r" +#0%d +pc +[0-9a-f]{8} +/system/lib/libart\.so(?: +\(([ -~]+)\))?" % i, line)
        if not frame:
            return ""
        site = re.fullmatch(r"art::gc::collector::MarkSweep::([A-Za-z]+)\([a-zA-Z0-9_: *,&<>]*\)"
                            r"(?:\+[0-9]{1,10})?", frame[1] or "")
        if site and site[1] in MS_SITES:
            sites.append(str(i)+"-ms-"+MS_SITES[site[1]])
    fault = "unmapped" if signal[1].startswith("1 ") else "protection"
    return " fault="+fault+(" gcSites="+",".join(sites) if sites else "")


def classify(result, suite, raw, *, live=False):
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
    compatible_orders = tuple(order for order in (STEPS, NATURAL_STEPS)
                              if phases == order[:len(phases)])
    if (not steps or not compatible_orders or len({pid for pid,_ in steps}) != 1):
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
    detail = (gc_scopes == ["1-collector", "2-collector", "3-collector"]
              and logger != tid and intact_prefix(raw, shape, steps, logger, header, compatible_orders))
    extra = collector_prefix(lines) if detail else ""
    if live and thread == "gc" and extra in (
            " fault=unmapped gcSites=1-ms-stack,2-ms-mark,3-ms-mark",
            " fault=unmapped gcSites=1-ms-stack,2-ms-stack,3-ms-mark"):
        try:
            from hiwear_art_r05 import suffix
            first = lines.index("backtrace:")+1
            extra += suffix(lines[first:first+4], [s for _, s in debug[:start]])
        except (ImportError, MemoryError):
            pass  # Optional diagnostics must not discard the R4 receipt.
    return (summary + (" libs="+",".join(frames) if frames else "")
            + (" art="+",".join(categories) if categories else "")
            + (" gcScope="+",".join(gc_scopes) if gc_scopes else "")
            + extra)


def collect(result, suite):
    if not hiwear_auto_failure_diagnostic(result, suite, "21").endswith(" platformPair=Native-crash"):
        return
    try:
        raw = subprocess.check_output(["adb", "logcat", "-b", "main", "-b", "system", "-b", "crash",
                                       "-d", "-v", "brief", "-s", "HiwearAutoStep:I", "DEBUG:I", "*:S"],
                                      stderr=subprocess.DEVNULL, timeout=5)
    except (OSError, subprocess.SubprocessError):
        return
    return classify(result, suite, raw.decode("ascii", "replace"), live=True)


if __name__ == "__main__":
    report = collect(Path(sys.argv[1]).read_bytes(), sys.argv[2])
    if report:
        print(report)
