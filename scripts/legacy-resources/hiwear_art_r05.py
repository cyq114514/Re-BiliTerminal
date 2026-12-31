"""Optional post-failure classification for the API21 default x86 r05 AVD."""
import hashlib
import os
import re
import select
import struct
import subprocess
import time

# Google x86-21_r05.zip (SDK SHA1 00f0eb0a1003efe3316347f762e20a85d8749cff).
# No GNU Build ID. Only inspect the exact file after checking size and digest.
SIZE = 5977925
DIGEST = "5c570909695ffceb19fee1d307342953c19bd2a444f2a370475c1cb564d10bee"
ENV = {"GITHUB_ACTIONS": "true", "RUNNER_ENVIRONMENT": "github-hosted",
       "ANDROID_SERIAL": "emulator-5554", "API": "21", "CI_EXPECTED_API": "21"}
# API21 shell-v1 cannot attest remote exit status. Require a complete trailer.
READ = ('[ "$(getprop ro.kernel.qemu)" = 1 ] || [ "$(getprop ro.boot.qemu)" = 1 ] || exit 1; '
        'sdk=$(getprop ro.build.version.sdk) && abi=$(getprop ro.product.cpu.abi) && '
        '[ "$sdk" = 21 ] && [ "$abi" = x86 ] && echo "$sdk $abi" && '
        'cat /system/lib/libart.so && echo R5END')
HEADER, END = b"21 x86\n", b"R5END\n"


def guest():
    deadline = time.monotonic() + 2
    data = bytearray()
    limit = len(HEADER) + SIZE + len(END)
    proc = subprocess.Popen(["adb", "-s", ENV["ANDROID_SERIAL"], "exec-out", READ],
                            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                            stderr=subprocess.DEVNULL)
    # Only close the pipe via context management. Popen.__exit__ waits forever.
    with proc.stdout:
        try:
            while len(data) <= limit:
                left = deadline - time.monotonic()
                if left <= 0 or not select.select([proc.stdout], [], [], left)[0]:
                    return
                chunk = os.read(proc.stdout.fileno(), min(65536, limit+1-len(data)))
                if not chunk:
                    if (len(data) == limit and data.startswith(HEADER) and data.endswith(END)
                            and proc.wait(timeout=deadline-time.monotonic()) == 0):
                        return data[len(HEADER):-len(END)]
                    return
                data.extend(chunk)
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait(timeout=0.05)  # TimeoutExpired falls back to R4 in suffix.


# ELF32 .dynsym slot, SHA256 of full demangled name, bit i = instruction
# starts at byte i in that function (GNU objdump -dC, r05 only). Names and
# PCs from the diagnostic never become output or subprocess arguments.
SITES = {
    "timing-start": (432, "27456e50665e265ca803d8b7b7663f5e0c0ab09dc6ad2e78225ecba2ffd4df89",
        int("90892121187c8848251248a482094888a92492a90224544492888a2a48a2a0a52822082092a9187c"
            "8924a222aa24484444821f", 16)),
    "timing-end": (434, "93f2031d02219081fd46e74ee577a8a98e646ce2e4aa403bde23bb8e715add1f",
        int("9084a101044421089112112104212094492292104a4454924aa918951122502228a922a20a112282"
            "082412a91f904a082a09204aaa24548492087b", 16)),
    "parallel": (2333, "4b21ac73d3f110abedab66b96a979cbab852a6a85a632688aa2e23cdc22fbccb",
        int("44242444240424442404244424442442444244244244442240404044410441044110441104410884"
            "84888488848884888488488848884884888488488848888448080808882282208822088220882208"
            "8211094121013f2a0822124408104424424040442244224882211222221122022408948a09150a52"
            "8111208a4412491050424549044122090404821f", 16)),
    "pool-wait": (2338, "8b69b13053add12da382ae7a89ad182ddb54862f816e1ba3ca03626b261bef22",
        int("22118290a95249051091524905184424441442244949141424440884a90924824924829f90911054"
            "424414925441084911044884410889f", 16)),
    "reference-visit": (2349, "eb6cc16db63650a256df60f2302e7957afccf98a3e646f8ce45ae24019442a12",
        int("84421222142210911425112a448291aa82915094251122a44a915520a21088424442108488424442"
            "11084888422104910a48841488248a48a914251122a44a95520a8485120aaa5424829294a0a082a8"
            "a88115045045010825524a120a4a5282820aa8911188414882488248a9104550825525424829294a"
            "0a082a8a8922120884124412441154209549284829294a0a082a8a89221104410491842424444445"
            "044109104550825525424829294a0a082a8a89221822104911fca241554a84905252941410551511"
            "102a291f9520a41504541089f", 16)),
    "ordinary": (2351, "0ed0ac8b4b755a35fa0c112e97b26c355fbea9c819eb28b305165dd389bc5379",
        int("2411f909109104a48209255a11112224a222aa482244948924929144051041415048488904520a12"
            "490427b", 16)),
    "reach": (2353, "6d2e50c87905685cc0154cdfca4495990b99363c8facf903e393e6be0b27fc5e",
        int("1e42420242441212122084f", 16)),
    "mark": (2368, "a9819ba9bbf2c38cdfa16afa6ac62f98550fd952c0f1260a6d9cc8165857f1d7",
        int("6141112984244248844482424251010441fc848848849284884884a2202088449104242442511104"
            "108922084848808288c8282020290101282112209090914109224042424950941482112209091042"
            "77", 16)),
}

# Verified return displacements within callers, not absolute PCs. The r05
# ordinary path inlines RecursiveMark and ScanObject. MarkingPhase uses
# virtual dispatch. Require all three callers to match the audited path.
PATHS = {
    "reference-visit": (("ordinary", 253), ("reach", 74), ("mark", 471)),
    "timing-start": (("ordinary", 79), ("reach", 74), ("mark", 471)),
    "timing-end": (("ordinary", 324), ("reach", 74), ("mark", 471)),
    "pool-wait": (("parallel", 350), ("ordinary", 312), ("reach", 74)),
}


def mapped(lib, frames):
    ranges = {}
    for key, (slot, digest, starts) in SITES.items():
        # Pinned ELF: the only executable LOAD starts at file and virtual page zero.
        start, size = struct.unpack_from("<II", lib, 328 + 16*slot + 4)
        if not size or start+size > len(lib) or starts.bit_length() > size:
            return ""
        if any(start < b and a < start+size for a, b in ranges.values()):
            return ""
        ranges[key] = (start, start+size)
    found = []
    for index, line in enumerate(frames):
        frame = re.fullmatch(r" +#0%d +pc +([0-9a-f]{8}) +/system/lib/libart\.so"
                             r"(?: +\(([^+]+)(?:\+([1-9][0-9]{0,9}))?\))?" % index, line)
        if not frame or (index and not frame[2]):
            return ""
        pc = int(frame[1], 16)
        for key, (a, b) in ranges.items():
            if a <= pc < b:
                _, digest, starts = SITES[key]
                offset = pc-a
                if not (starts >> offset) & 1:
                    return ""
                if frame[2] and (hashlib.sha256(frame[2].encode()).hexdigest() != digest
                                 or int(frame[3] or 0) != offset):
                    return ""
                found.append((key, offset))
                break
        else:
            return ""
    if len(found) != 4 or PATHS.get(found[0][0]) != tuple(found[1:]):
        return ""
    return " frame0="+found[0][0]+" markStack="+found[1][0]


def suffix(frames, preamble):
    # R4 already validated the optional four-row preamble, including x86.
    if preamble and (len(preamble) != 4 or preamble[1] != (
            "Build fingerprint: 'generic_x86/sdk_phone_x86/generic_x86:5.0.2/LSY66K/4174711:eng/test-keys'")):
        return ""
    if any(os.environ.get(k) != v for k, v in ENV.items()):
        return ""
    try:
        lib = guest()
        if lib and len(lib) == SIZE and hashlib.sha256(lib).hexdigest() == DIGEST:
            return mapped(lib, frames)
    except (OSError, subprocess.SubprocessError, ValueError, struct.error):
        pass
    return ""
