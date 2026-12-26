"""Classify only the existing backup exporter error, never save raw log payload or paths."""
import re
import sys

TAG="SettingsBackupUtil>exportToFile"
PREFIX="设置导出失败>"
CLASS=r"(?:[A-Za-z_$][A-Za-z0-9_$]*\.)+(?:[A-Za-z_$][A-Za-z0-9_$]*)?(?:Exception|Error|Throwable)"


def classify(raw):
    return classify_lines(raw.splitlines())


def classify_lines(lines):
    seen=[]
    for idx,line in enumerate(lines):
        if idx>=50000:
            seen.append("scan-limit");break
        line=line.rstrip("\r\n")[:4096]
        # adb logcat -v brief; Logu can fall back to System.out on old framework stubs.
        hit=re.fullmatch(r"E/"+re.escape(TAG)+r"\(\s*\d+\):\s*"+re.escape(PREFIX)+r"(.*)",line)
        if hit is None:
            hit=re.fullmatch(r"I/System\.out\(\s*\d+\):\s*"+re.escape(TAG)+r":\s*"+re.escape(PREFIX)+r"(.*)",line)
        if hit is None:continue
        value=hit[1]
        if value.startswith("无法创建目录 "):safe="directory-create-failed"
        elif value.startswith("目录不可写 "):safe="directory-not-writable"
        else:
            error=re.match(r"^("+CLASS+r")(?:[:\s]|$)",value)
            safe="exception="+error[1] if error is not None and len(error[1])<=128 else "other-export-error"
        if safe not in seen:seen.append(safe)
    return seen or ["no-matching-export-error"]


if __name__=="__main__":
    # Streaming, bounded classification. Never materialize or print the log payload.
    for item in classify_lines(sys.stdin):
        print("HIWEAR_BACKUP_DIAGNOSTIC_ONLY log="+item)
