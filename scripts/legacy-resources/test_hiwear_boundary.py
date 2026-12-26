import subprocess
import tempfile
import time
import unittest
from pathlib import Path

from hiwear_boundary import PREFIX, project

HERE = Path(__file__).resolve().parent


class FailureBoundaryTest(unittest.TestCase):
    def test_allowlist_reconstructs_only_bounded_unique_failure(self):
        good = PREFIX + b'round-180 held-await-original-about 419 226 10 5 -1\r\n'
        self.assertEqual(list(project([good])), [
            'HIWEAR_FAILURE_OBSERVATION shape=round scale=180 phase=held-await-original-about '
            'line=419 caller=226 owner_bits_before=10 after=5 failure=-1'])
        for bad in (good+good, good.replace(b' 226 ',b' 5000 '), good.replace(b' 10 ',b' 64 '),
                    good.replace(b'round',b'ROUND'), good.replace(b'\r\n',b' https://private\n'),
                    good.replace(b'held-await-original-about',b'account-cookie'),
                    good.replace(b'-1\r',b'-9\r'), b'XX'+good, good.replace(b'180',b'150'),
                    good.replace(b'\r\n',b' '+b'X'*300)):
            self.assertEqual(list(project([bad])), [])
        self.assertEqual(list(project([good,good])), [])
        self.assertEqual(list(project([b'Test success: private info'])), [])

    def test_failed_suite_is_durable_before_optional_probe_even_if_adb_stalls(self):
        source=(HERE/'device.sh').read_text()
        helpers=source[source.index('copy_menu_shot() {'):source.index('\nwear_ime_pending=0\ntrap cleanup EXIT')]
        for stall,code in ((False,17),(True,124)):
            with self.subTest(stall=stall), tempfile.TemporaryDirectory() as td:
                root=Path(td); (root/'legacy-evidence').mkdir()
                scripts=HERE.parent
                (root/'scripts').symlink_to(scripts,target_is_directory=True)
                # Real outer GNU timeout/process group; only shorten its fixed
                # production deadline to exercise expiry without waiting 50 s.
                sh=r'''set -Eeuo pipefail
API=21; pid=999999; app=com.example.fixture; wear_ime_pending=0
hiwear_manual_started=1; hiwear_account_started=0
current_suite=hiwear-manual-180; last_suite=hiwear-manual-100; legacy_phase=device-exercise
timeout(){ [[ $1 == --kill-after=2 && $2 == 50 ]]; shift 2; command timeout --kill-after=1 "$LIMIT" "$@"; }
kill(){ return 1; }; wait(){ return 1; }
'''
                sh+=helpers+'\ntrap cleanup EXIT\nexit '+str(code)
                fake=root/'adb'
                fake.write_text("""#!/bin/bash
grep -Fq 'last_verified=hiwear-manual-100 rc=' legacy-evidence/first-failure-stage.txt || exit 13
if [[ $STALL == yes ]]; then sleep 20; exit; fi
case "$*" in
  *hiwear-square-100-back-diagnostics.txt) printf '%s\\n' 'HIWEAR_BACK_DIAGNOSTIC_ONLY schema=1 tag=square-100';;
esac
""")
                fake.chmod(0o755)
                import os
                start=time.monotonic()
                r=subprocess.run(['bash','-c',sh],cwd=root,capture_output=True,text=True,timeout=15,
                    env={**os.environ,'PATH':str(root)+':'+os.environ['PATH'],
                         'STALL':'yes' if stall else 'no','LIMIT':'0.4' if stall else '10'})
                self.assertEqual(r.returncode,code,r.stderr)
                self.assertIn('current=hiwear-manual-180 last_verified=hiwear-manual-100 rc='+str(code),r.stderr)
                self.assertNotIn('LEGACY_SUITE_VERIFIED',r.stderr)
                track=(root/'legacy-evidence/optional-track.txt').read_text()
                existing=root/'legacy-evidence/hiwear-square-100-back-diagnostics.txt'
                if stall:
                    self.assertLess(time.monotonic()-start,5)
                    self.assertNotIn('end hiwear-manual',track)
                    self.assertIn('OPTIONAL_NOT_COLLECTED_OR_INCOMPLETE family=hiwear-manual',r.stderr)
                    self.assertIn('family=rotary',r.stderr)
                    self.assertFalse(existing.exists())
                else:
                    self.assertIn('end hiwear-manual',track)
                    self.assertIn('end rotary',track)
                    self.assertEqual(existing.read_text(),'HIWEAR_BACK_DIAGNOSTIC_ONLY schema=1 tag=square-100\n')
                    self.assertNotIn('OPTIONAL_NOT_COLLECTED',r.stderr)
