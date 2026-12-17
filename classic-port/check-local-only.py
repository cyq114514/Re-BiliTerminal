#!/usr/bin/env python3
"""Source guard. Execute before a lab build, even when no emulator is available."""
from pathlib import Path
import re
root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/RobinNotBad/BiliClient'
def read(key):
    return (root / (key + '.java')).read_text()
for stub in ('CrashUploader', 'LaunchPing'):
    text = read('util/' + stub)
    if not re.search(r'final class ' + stub + r'\s*\{\s*private ' + stub + r'\(\)\s*\{\s*\}\s*\}\s*$', text):
        raise SystemExit('Network component must remain inert: ' + stub)
for name in ('isEnabled', 'isUsageStatsEnabled'):
    if not re.search(r'boolean ' + name + r'\(\)\s*\{\s*return false;\s*\}', read('util/CrashReportUtil')):
        raise SystemExit('Preferences must never authorize ' + name)
for cls in ('ErrorCatch','BiliTerminal','util/CrashReportUtil','util/ExitReasonCollector',
            'util/PlayerSentinel','activity/CatchActivity'):
    text = read(cls)
    if re.search(r'(CrashUploader|LaunchPing|flushPending|flushEarly|tryUpload|applyCrashUploadTls|crash-upload)', text):
        raise SystemExit('Unexpected sender in ' + cls)
    if cls not in ['BiliTerminal','activity/CatchActivity'] and re.search(
        r'(https?://|okhttp3|java\.net\.|NetWorkUtil|\.enqueue\(|\.submit\()', text):
        raise SystemExit('Unexpected network/queue in ' + cls)
for p in root.rglob('*.java'):
    if re.search(r'\b(?:CrashUploader|LaunchPing)\s*\.', p.read_text()):
        raise SystemExit('External sender reference: ' + p.name)
print('Local only: no startup, crash, pending, sentinel, exit or daily sender; all preferences denied.')
