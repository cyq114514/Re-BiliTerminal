"""Failure-only categorical fixture provider diagnostics; no log payload or paths."""
import re
import sys

STAGE = re.compile(r"^I/HIWEAR-SINK\(\s*\d+\): stage=(create|read-start|read-ready|write-start|write-ready|delete-start|delete-complete|delete-missing) pid=(\d{1,9}) uid=(\d{1,9}) caller=(\d{1,9})\s*$")
ANR = re.compile(r"^[EW]/ActivityManager\(\s*\d+\): ANR in com\.RobinNotBad\.BiliClient\.re\.test(?:\.test(?::hiwear_fixture_sink)?)?(?:\s|$)")

def diagnostic(lines):
    events=[];anrs=0
    for line in lines:
        match=STAGE.fullmatch(line.rstrip("\r\n"))
        if match:
            events.append("stage=%s pid=%s uid=%s caller=%s" % match.groups())
            events=events[-40:]
        elif ANR.match(line):anrs=min(anrs+1,999)
    return ["scope=fixture-only anrs=%d events=%d" % (anrs,len(events))]+events

if __name__=="__main__":print("\n".join(diagnostic(sys.stdin)))
