#!/usr/bin/env python3
"""Host-only negative controls for the exact fixture reverse lifecycle.
The subprocess PATH starts with a disposable mock adb, never the real SDK.
"""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

HELPER = Path(__file__).resolve().with_name('reverse.sh')
PORT = 'tcp:18753'
OTHER = ['transport tcp:22222 tcp:33333']

MOCK = r'''#!/usr/bin/env python3
import json,os,sys
from pathlib import Path
p=Path(os.environ["MOCK_STATE"]); s=json.loads(p.read_text()); args=sys.argv[1:]
s["calls"].append(args)
def done(code=0, out=None):
    p.write_text(json.dumps(s))
    if out is not None: print(out)
    sys.exit(code)
if args == ["get-serialno"]: done(out=s["serial"])
if args[:2] != ["-s",s["serial"]]: done(99)
args=args[2:]
if args == ["get-state"]: done(out=s.get("state","device"))
if args == ["shell","getprop","ro.kernel.qemu"]: done(out=s.get("qemu","1"))
if args == ["shell","getprop","ro.boot.qemu"]: done(out=s.get("boot",""))
if args == ["reverse","--list"]:
    s["lists"]+=1
    if s["lists"]==3 and s.get("change_before_cleanup"):
        s["mapping"]=[x for x in s["mapping"] if "tcp:18753" not in x]
        s["mapping"].append("transport tcp:18753 tcp:99999")
    if s["lists"] in s.get("fail_lists",[]): done(1)
    if s["lists"] in s.get("missing_lists",[]): done(out="")
    if s["lists"] in s.get("bad_lists",[]): done(out="unrecognized warning")
    if s["lists"] in s.get("duplicate_lists",[]): done(out="\n".join(s["mapping"]*2))
    done(out="\n".join(s["mapping"]))
if args == ["reverse","--no-rebind","tcp:18753","tcp:18753"]:
    if s.get("install_race"):
        s["mapping"].append("transport tcp:18753 tcp:99999")
        done(1)
    if any(x.split()[1]=="tcp:18753" for x in s["mapping"] if len(x.split())==3): done(1)
    s["mapping"].append("transport tcp:18753 tcp:18753")
    done()
if args == ["reverse","--remove","tcp:18753"]:
    if s.get("remove_fails"): done(1)
    s["mapping"]=[x for x in s["mapping"] if x.split()[1]!="tcp:18753"]
    done()
done(98)
'''

RUN = r'''
set -euo pipefail
source "$1"
cleanup() {
    local rc=$?
    if ! live_qa_remove_reverse; then exit 74; fi
    exit "$rc"
}
trap cleanup EXIT
live_qa_select_guest
live_qa_install_reverse
if [[ "${MOCK_BODY_FAIL:-0}" == 1 ]]; then exit 33; fi
'''

class FixtureReverse(unittest.TestCase):
    def run_case(self, options=None, body_fail=False, expected_serial=None):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            state=root/'state.json'
            initial={'serial':'emulator-5554','calls':[],'lists':0,'mapping':OTHER.copy()}
            initial.update(options or {})
            state.write_text(json.dumps(initial))
            fake=root/'adb'
            fake.write_text(MOCK)
            fake.chmod(0o755)
            env=os.environ.copy()
            env.pop('ANDROID_SERIAL',None)
            if expected_serial is not None: env['ANDROID_SERIAL']=expected_serial
            env.update(PATH=str(root)+os.pathsep+env['PATH'], MOCK_STATE=str(state),
                       MOCK_BODY_FAIL='1' if body_fail else '0')
            result=subprocess.run(['bash','-c',RUN,'mock-run',str(HELPER)],env=env,
                                  capture_output=True,text=True,timeout=20)
            return result,json.loads(state.read_text())

    def assert_no_mutation(self,s):
        self.assertFalse(any('--remove' in c or '--remove-all' in c or '--no-rebind' in c
                             for c in s['calls']),s)

    def test_success_only_owned_port_removed_and_other_preserved(self):
        r,s=self.run_case()
        self.assertEqual(0,r.returncode,r.stderr)
        self.assertIn('LIVE_QA_REVERSE_READY',r.stdout)
        self.assertIn('LIVE_QA_REVERSE_REMOVED',r.stdout)
        self.assertEqual(OTHER,s['mapping'])
        self.assertEqual(1,sum('--no-rebind' in c for c in s['calls']))
        self.assertEqual(1,sum('--remove' in c for c in s['calls']))
        self.assertFalse(any('--remove-all' in c for c in s['calls']))

    def test_guest_failure_still_cleans_exact_mapping(self):
        r,s=self.run_case(body_fail=True)
        self.assertEqual(33,r.returncode,r.stderr)
        self.assertEqual(OTHER,s['mapping'])
        self.assertIn('LIVE_QA_REVERSE_REMOVED',r.stdout)

    def test_non_emulator_and_unverified_qemu_never_mutate(self):
        for opts in ({'serial':'physical-1234'}, {'qemu':'0','boot':'0'}, {'state':'offline'}):
            with self.subTest(opts=opts):
                r,s=self.run_case(opts)
                self.assertNotEqual(0,r.returncode)
                self.assert_no_mutation(s)

    def test_explicit_serial_mismatch(self):
        r,s=self.run_case(expected_serial='emulator-5560')
        self.assertNotEqual(0,r.returncode)
        self.assert_no_mutation(s)

    def test_any_existing_fixture_endpoint_refused_even_identical(self):
        for existing in ('transport tcp:18753 tcp:18753',
                         'transport tcp:18753 tcp:99999','transport tcp:11111 tcp:18753',
                         'transport tcp:018753 tcp:99999',
                         'transport tcp:11111 tcp:127.0.0.1:18753',
                         'transport tcp:11111 tcp:[::1]:18753'):
            with self.subTest(existing=existing):
                r,s=self.run_case({'mapping':[existing,*OTHER]})
                self.assertNotEqual(0,r.returncode,r.stdout)
                self.assert_no_mutation(s)
                self.assertEqual([existing,*OTHER],s['mapping'])

    def test_no_rebind_conflict_preserves_unowned_mapping(self):
        r,s=self.run_case({'install_race':True})
        self.assertNotEqual(0,r.returncode)
        self.assertEqual(OTHER+['transport tcp:18753 tcp:99999'],s['mapping'])
        self.assertEqual(1,sum('--no-rebind' in c for c in s['calls']))
        self.assertFalse(any('--remove' in c for c in s['calls']))

    def test_unknown_initial_listing_or_unavailable_listing_refused(self):
        for options in ({'bad_lists':[1]}, {'fail_lists':[1]}):
            with self.subTest(options=options):
                r,s=self.run_case(options)
                self.assertNotEqual(0,r.returncode)
                self.assert_no_mutation(s)

    def test_missing_post_install_witness_fails_and_cleans_if_exact_owner_reobserved(self):
        for options in ({'missing_lists':[2]},{'fail_lists':[2]},{'bad_lists':[2]},
                        {'duplicate_lists':[2]}):
            with self.subTest(options=options):
                r,s=self.run_case(options)
                self.assertNotEqual(0,r.returncode)
                self.assertNotIn('LIVE_QA_REVERSE_READY',r.stdout)
                self.assertIn('LIVE_QA_REVERSE_REMOVED',r.stdout)
                self.assertEqual(OTHER,s['mapping'])

    def test_missing_cleanup_witness_must_not_remove_blindly(self):
        r,s=self.run_case({'missing_lists':[3]})
        self.assertEqual(74,r.returncode)
        self.assertFalse(any('--remove' in c for c in s['calls']))

    def test_changed_mapping_must_not_be_removed_on_exit(self):
        r,s=self.run_case({'change_before_cleanup':True})
        self.assertEqual(74,r.returncode)
        self.assertFalse(any('--remove' in c for c in s['calls']))
        self.assertEqual(OTHER+['transport tcp:18753 tcp:99999'],s['mapping'])

    def test_removal_failure_is_not_reported_as_success(self):
        r,s=self.run_case({'remove_fails':True})
        self.assertEqual(74,r.returncode)
        self.assertNotIn('LIVE_QA_REVERSE_REMOVED',r.stdout)

    def test_empty_initial_reverse_list_is_valid(self):
        r,s=self.run_case({'mapping':[]})
        self.assertEqual(0,r.returncode,r.stderr)
        self.assertEqual([],s['mapping'])

if __name__=='__main__': unittest.main()
