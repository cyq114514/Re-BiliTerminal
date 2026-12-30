"""Fixed-source, red-only diagnostics; unknown content must never reach CI logs."""
from pathlib import Path
import sys
import unittest
from xml.etree import ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parent))
from hiwear_failure_summary import account_summary, failed_locations, UI, ACCOUNT_LIMIT


HEADER = b"HIWEAR_DIAGNOSTIC_ONLY schema=1 tag=square-100\n"
FRAME = " at " + UI + "HiwearAutomaticContract.tapPopup(HiwearAutomaticContract.java:221)"
ACCOUNT_FRAME = " at com.RobinNotBad.BiliClient.hiwear.HiwearAccountUiContract.run(HiwearAccountUiContract.java:103)"


def report(trace, method="automaticMenuAndRecommendation", test="HiwearAnnouncementDeviceTest",
           failure=True, duplicate=False, skip=False):
    root = ET.Element("testsuites")
    suite = ET.SubElement(root, "testsuite", name="ui-smoke")
    for _ in range(2 if duplicate else 1):
        case = ET.SubElement(suite, "testcase", classname=UI + test, name=method)
        if skip:
            ET.SubElement(case, "skipped")
        if failure:
            ET.SubElement(case, "failure", message="SECRET failure text").text = trace
    return ET.tostring(root, encoding="UTF-8")


class HiwearFailureSummaryTest(unittest.TestCase):
    def test_logout_consent_is_one_fixed_phase_only(self):
        row = b"4 logout-consent first-failure AssertionError\n"
        def summary(data):
            return account_summary(HEADER + data, "square-100")[1]
        self.assertEqual(summary(row), [
            "HiWear diagnostic square-100 phase=logout-consent exception=AssertionError"])
        for bad in (row + row, row.replace(b"consent", b"consent-other"),
                    row.replace(b"AssertionError", b"UnsafeText"), row[:-1]):
            self.assertEqual(summary(bad), [])

    def test_verify_pre_touch_requires_one_adjacent_fixed_category(self):
        def summary(data):
            return account_summary(HEADER + data, "square-100")[1]
        def observed(data):
            return any("verify pre-touch" in line for line in summary(data))
        for phase, other in ((b"tap-login", b"tap-verify"), (b"tap-verify", b"tap-login")):
            failure = b"4 " + phase + b" first-failure AssertionError\n"
            for reason in (b"owner-changed", b"snapshot-unavailable", b"snapshot-changed"):
                row = b"3 " + phase + b" verify-pre-touch " + reason + b"\n"
                self.assertEqual(summary(row + failure)[-1],
                                 "HiWear verify pre-touch square-100 phase=" + phase.decode("ascii") +
                                 " reason=" + reason.decode("ascii"))
                for invalid in (row + row, row.replace(reason, b"SECRET"), row.replace(phase, other),
                                row + b"other\n", row + failure, row[:-1]):
                    self.assertFalse(observed(invalid + failure))
                self.assertFalse(observed(row + failure.replace(b"AssertionError", b"IllegalStateException")))
                for rejected in (b"tap-otp", b"tap-login-name", b"tap-login-password", b"tap-resource-123"):
                    self.assertFalse(observed(row.replace(phase, rejected) + failure.replace(phase, rejected)))

    def test_wear_hide_counts_require_one_matching_failure_and_monotonic_stages(self):
        row = b"3 tap-login-name ime-timeout 80,77,76,75,74,73,72,71,70,0\n"
        failure = b"4 tap-login-name first-failure AssertionError\n"
        def summary(data):
            return account_summary(HEADER + data, "square-100")[1]
        self.assertTrue(summary(row + failure)[1].endswith("captured=70 painted=0"))
        for invalid in (row + row, row.replace(b"80", b"85"), row.replace(b"70", b"72"),
                        row.replace(b"70", b"SECRET"), row.replace(b"login-name", b"login-password"),
                        row + b"other\n", row.replace(b",0", b""), row + failure):
            self.assertFalse(any("IME timeout" in line for line in summary(invalid + failure)))

    def test_manual_primary_frame_and_loaded_counts(self):
        frame=" at "+UI+"HiwearManualAnnouncementContract.painted(HiwearManualAnnouncementContract.java:803)\n"
        for method in ("manualReadOnlyRoundAtHighScale","manualReadOnlySquareAtNormalScale"):
            def data(counts="13,13,13,12,12,0",body=frame,duplicate=False):
                message="no two real stable complete glyph frames loaded "+counts
                return report("java.lang.AssertionError: "+message+"\n"+body,method,duplicate=duplicate).replace(
                    b"SECRET failure text",message.encode())
            expected=[f"HiWear failed {method} HiwearManualAnnouncementContract.java:803"]
            self.assertEqual(failed_locations(data()),expected+[
                f"HiWear loaded {method} polls/owners/targets/frames/stable/qualified=13,13,13,12,12,0"])
            for bad in ("13,14,13,12,12,0","135,0,0,0,0,0","12,0,0,0,0,0 SECRET","1,0,0,0,0,00"):
                self.assertEqual(failed_locations(data(bad)),expected)
            for bad in (data(duplicate=True),data(body="Caused by: invalid\n"+frame),
                        data(body=frame.replace(UI,"wrong.")),data(body=frame.replace(":803",":0")),
                        data(body=frame.replace("Contract.java","Other.java"))):
                self.assertEqual(failed_locations(bad),[])

    def test_account_envelope_and_category(self):
        body = (b"123 shot-remember first-failure AssertionError\n"
                b"123 shot-remember contract-line 12345\nSECRET\n")
        expected = ["HiWear diagnostic square-100 phase=shot-remember exception=AssertionError"]
        self.assertEqual(account_summary(HEADER + body, "square-100"), (True, expected))
        self.assertEqual(account_summary((HEADER + body).replace(b"\n", b"\r\n"), "square-100"),
                         (True, expected))
        for raw in (body + HEADER, HEADER + HEADER + body, HEADER + body + b"truncated",
                    HEADER + body.replace(b"AssertionError", b"Assertion\rError"),
                    HEADER + b"x" * ACCOUNT_LIMIT,
                    b"HIWEAR_DIAGNOSTIC_ONLY schema=1 tag=round-180\n" + body):
            self.assertEqual(account_summary(raw, "square-100"), (False, []))

    def test_account_unknown_phase_exception_or_duplicate_failure_has_no_output(self):
        for line in (b"123 secret-token first-failure AssertionError\n",
                     b"123 shot-remember first-failure Secret123\n",
                     b"123 shot-remember first-failure AssertionError trailing-secret\n",
                     b"123 tap-resource-9999999999 first-failure AssertionError\n",
                     b"123 " + b"z" * 80 + b" first-failure AssertionError\n",
                     b"123 shot-remember first-failure AssertionError\n"
                     b"124 shot-remember first-failure AssertionError\n"):
            self.assertEqual(account_summary(HEADER + line, "square-100"), (True, []))
        for resource in (b"-1", b"2131297256"):
            line = b"123 tap-resource-" + resource + b" first-failure AssertionError\n"
            self.assertEqual(account_summary(HEADER + line, "square-100"),
                             (True, ["HiWear diagnostic square-100 phase=tap-resource exception=AssertionError"]))

    def test_owner_timeout_only_counts_same_fixed_failed_touch(self):
        observed=(b"123 tap-notice-attachment owner-timeout samples=20 decor=2 foreign=1 mismatch=3"
                  b" hidden=4 changed=1 root=0 legacy=0 registry=8 exact=1\n")
        failure=b"124 tap-notice-attachment first-failure AssertionError\n"
        expected_category="HiWear diagnostic square-100 phase=tap-notice-attachment exception=AssertionError"
        expected_count=("HiWear owner timeout square-100 phase=tap-notice-attachment samples=20"
                        " decor=2 foreign=1 mismatch=3 hidden=4 changed=1 root=0 legacy=0 registry=8 exact=1")
        for raw in (HEADER+observed+failure,(HEADER+observed+failure).replace(b"\n",b"\r\n")):
            self.assertEqual(account_summary(raw,"square-100"),(True,[expected_category,expected_count]))
        for bad in (observed.replace(b"tap-notice-attachment",b"tap-login"),
                    observed.replace(b"samples=20",b"samples=99"),
                    observed.replace(b"registry=8",b"registry=9"),
                    observed.replace(b"exact=1",b"exact=1 arbitrary-token"),
                    observed.replace(b"decor=2",b"decor=02"),
                    observed+observed, observed+b"another-event\n",
                    observed.replace(b"exact=1",b"exact=256"),
                    observed.replace(b"foreign=1",b"foreign=secret")):
            self.assertEqual(account_summary(HEADER+bad+failure,"square-100"),(True,[expected_category]))
        self.assertEqual(account_summary(HEADER+observed+failure[:-1],"square-100"),(False,[]))
        self.assertEqual(account_summary(HEADER+observed.replace(b"foreign=1",b"foreign=1\r")+failure,"square-100"),(False,[]))
        generic=b"124 tap-resource-2131297256 first-failure AssertionError\n"
        self.assertEqual(account_summary(HEADER+observed+generic,"square-100"),
                         (True,["HiWear diagnostic square-100 phase=tap-resource exception=AssertionError"]))

    def test_rejected_manual_focus_pair_is_bound_to_actual_timeout_and_fixed_fields(self):
        timeout=(b"123 tap-notice-attachment owner-timeout samples=3 decor=0 foreign=0 "
                 b"mismatch=0 hidden=0 changed=0 root=0 legacy=0 registry=3 exact=0\n")
        failure=b"124 tap-notice-attachment first-failure AssertionError\n"
        receipt=b"125 tap-notice-attachment manual-registry attempts=3 accepted=0 failed=3\n"
        rejection=b"126 tap-notice-attachment manual-last-rejection return root-or-focus\n"
        focus=b"127 tap-notice-attachment manual-root-focus first=1,1,true,true,false second=1,1,true,true,true\n"
        prefix=HEADER+timeout+failure+receipt+rejection
        expected=account_summary(prefix,"square-100")[1]

        def verify(extra, accepted=False, before=prefix):
            valid, observed=account_summary(before+extra,"square-100")
            if accepted:
                self.assertTrue(valid)
            details=[line for line in observed if line.startswith("HiWear rejected registry pair ")]
            self.assertEqual(bool(details),accepted)
            self.assertTrue(all("SECRET" not in line for line in observed))
            return details

        self.assertEqual(verify(focus,True),[
            "HiWear rejected registry pair square-100 first=1,1,true,true,false second=1,1,true,true,true"])
        verify(focus.replace(b"1,1,true,true,false",b"0,1,false,true,u"),True)
        verify(focus.replace(b"1,1,true,true,false",b"2,1,true,true,true"),True)
        for bad in (focus+focus,focus[:-1],b"127 unrelated\n"+focus,
                    focus.replace(b"first=",b"first=SECRET"),
                    focus.replace(b"1,1,true,true,false",b"01,1,true,true,false"),
                    focus.replace(b"1,1,true,true,false",b"100,1,true,true,false"),
                    focus.replace(b"1,1,true,true,false",b"1,1,true,true,true"),
                    focus.replace(b"1,1,true,true,false",b"0,1,true,true,false"),
                    focus.replace(b"1,1,true,true,false",b"1,1,false,true,false"),
                    focus.replace(b"1,1,true,true,false",b"1,1,true,true,u"),
                    focus.replace(b"tap-notice-attachment",b"tap-login"),focus[:-1]+b" SECRET\n"):
            verify(bad)
        for bad_prefix in (prefix.replace(timeout,b""),
                           prefix.replace(b"registry=3 exact=0",b"registry=2 exact=1"),
                           prefix.replace(b"attempts=3",b"attempts=2").replace(b"failed=3",b"failed=2"),
                           prefix.replace(b"root-or-focus",b"geometry"),
                           prefix.replace(b"AssertionError",b"IllegalStateException")):
            verify(focus,before=bad_prefix)
        hidden=focus.replace(b"second=1,1,true,true,true",b"second=1,1,true,true,false")
        identity=b"128 tap-notice-attachment manual-return-identity account-above\n"
        def identities(raw):
            return [line for line in account_summary(raw,"square-100")[1] if "return registry" in line]
        self.assertEqual(identities(prefix+hidden+identity),["HiWear return registry square-100 account-above"])
        for bad in (prefix+hidden+identity+identity, prefix+focus+identity,
                    prefix.replace(b"return",b"initial")+hidden+identity,
                    prefix+hidden+b"other\n"+identity, prefix+hidden+identity[:-1],
                    prefix+hidden+identity.replace(b"account-above",b"account-above SECRET")):
            self.assertEqual(identities(bad),[])
        base=prefix+hidden+identity
        row=(b"129 tap-notice-attachment manual-return-probe local=true refreshed=false "
             b"registryOverlap=true registryRemainder=false retiredLifecycle=true retiredDetached=true retiredTokenNull=true\n")
        for tag in ("round-180","square-180","round-100"):
            fixture=(base+row).replace(HEADER,HEADER.replace(b"square-100",tag.encode("ascii")))
            tagged_base=fixture[:-len(row)]
            def receipts(value):
                valid, observed=account_summary(value,tag)
                self.assertTrue(valid)
                self.assertIn(f"HiWear diagnostic {tag} phase=tap-notice-attachment exception=AssertionError",observed)
                return [x for x in observed if "return probe" in x]
            self.assertEqual(receipts(fixture),[])  # newly admitted profile requires both fixed fields
            pair=b" surfacePair=PRESENTED_HISTORY,NOT_AVAILABLE"
            result=receipts(fixture[:-1]+pair+b"\n")
            self.assertEqual(len(result),int(tag=="round-180"))
            if result:self.assertIn("return probe round-180 local=true",result[0])
            if result:self.assertTrue(result[0].endswith(pair.decode("ascii")))
            unknown=row.split(b"local=")[0]+b"unknown"
            self.assertEqual(len(receipts(tagged_base+unknown+b"\n")),int(tag=="round-180"))
            for bad in (fixture[:-1]+pair+pair+b"\n",fixture[:-1]+pair+b"\n"+row,
                        fixture[:-1]+b" surfacePair=EMPTY,CHANGED /private\n",
                        fixture[:-1]+b" surfacePair=activity#15,3\n",
                        fixture[:-1]+b" surfacePair=EMPTY\n",
                        fixture[:-1]+b" surfacePair=EMPTY,\n",
                        tagged_base+unknown+pair+b"\n"):
                self.assertEqual(receipts(bad),[])
            if tag=="round-180":
                # A body with a valid receipt cannot be attributed to a mismatched profile header.
                self.assertEqual(account_summary(fixture[:-1]+pair+b"\n","square-100"),(False,[]))
        def probe(raw):
            return [x for x in account_summary(raw,"square-100")[1] if "return probe" in x]
        self.assertEqual(probe(base+row),["HiWear return probe square-100 local=true refreshed=false "
                                          "registryOverlap=true registryRemainder=false retiredLifecycle=true retiredDetached=true retiredTokenNull=true"])
        self.assertEqual(probe(base+row.split(b"local=")[0]+b"unknown\n"),["HiWear return probe square-100 unknown"])
        self.assertEqual(probe(base+row[:-1]+b" surfacePair=EMPTY,NOT_AVAILABLE\n"),[])
        self.assertEqual(probe(base+row.split(b"local=")[0]+b"unknown surfacePair=EMPTY,NOT_AVAILABLE\n"),[])
        for bad in (base+row+row,base+row[:-1],base+b"other\n"+row,base+row[:-1]+b" SECRET\n",
                    base+row.replace(b"Overlap=true",b"Overlap=false"),base+row.replace(b"refreshed=false",b"refreshed=true"),
                    base+row.replace(b"retiredDetached=true",b"retiredDetached=unknown"),
                    base+row.replace(b"retiredLifecycle=true",b"retiredLifecycle=SECRET"),
                    base.replace(b"account-above",b"other-layout")+row,prefix+focus+identity+row,
                    base.replace(b"return root",b"initial root")+row,base.replace(b"registry=3",b"registry=2")+row):
            self.assertEqual(probe(bad),[])
        self.assertTrue(expected)  # The original failure and owner counts remain.

    def test_scoped_manual_registry_count_receipt_is_strict_and_red_only(self):
        failure=b"124 tap-notice-attachment first-failure AssertionError\n"
        receipt=b"125 tap-notice-attachment manual-registry attempts=6 accepted=2 failed=4\n"
        expected=["HiWear diagnostic square-100 phase=tap-notice-attachment exception=AssertionError",
                  "HiWear manual registry square-100 attempts=6 accepted=2 failed=4"]
        self.assertEqual(account_summary(HEADER+failure+receipt,"square-100"),(True,expected))
        self.assertEqual(account_summary((HEADER+failure+receipt).replace(b"\n",b"\r\n"),"square-100"),(True,expected))
        reason=b"126 tap-notice-attachment manual-last-rejection return root-or-focus\n"
        prefix=HEADER+failure+receipt
        self.assertEqual(account_summary(prefix+reason,"square-100"),
                         (True,expected+["HiWear last registry rejection square-100 return root-or-focus"]))
        for extra in (reason+reason,reason.replace(b"root-or-focus",b"input"),reason.replace(b"tap-notice-attachment",b"tap-login"),
                      b"126 unrelated\n"+reason):
            self.assertEqual(account_summary(prefix+extra,"square-100"),(True,expected))
        for bad in (receipt.replace(b"failed=4",b"failed=3"),
                    receipt.replace(b"attempts=6",b"attempts=0"),
                    receipt.replace(b"accepted=2",b"accepted=02"),
                    receipt.replace(b"accepted=2",b"accepted=secret"),
                    receipt.replace(b"tap-notice-attachment",b"tap-login"),
                    receipt.replace(b"failed=4",b"failed=4 secret-id"),
                    receipt+receipt,b"125 tap-notice-attachment other\n"+receipt):
            self.assertEqual(account_summary(HEADER+failure+bad,"square-100"),(True,expected[:1]))
        self.assertEqual(account_summary(HEADER+failure+receipt[:-1],"square-100"),(False,[]))
        self.assertEqual(account_summary(HEADER+receipt+failure,"square-100"),(True,expected[:1]))

    def test_junit_exact_failure_case_source_and_bound(self):
        trace = ("SECRET stack message\n" + FRAME + "\n"
                 + FRAME.replace(":221", ":222") + "\n" + FRAME + "\n"
                 + FRAME.replace(":221", ":223") + "\n" + FRAME.replace(":221", ":224") + "\n"
                 + FRAME.replace(":221", ":225") + "\n")
        expected = [f"HiWear failed automaticMenuAndRecommendation HiwearAutomaticContract.java:{n}"
                    for n in (221, 222, 223, 224)]
        self.assertEqual(failed_locations(report(trace)), expected)
        self.assertEqual(failed_locations(report(trace).replace(b"\n", b"\r\n")), expected)
        self.assertEqual(failed_locations(report(ACCOUNT_FRAME + "\n", method="explicitAccountAttachmentSquareNormal",
                                                  test="HiwearAccountDeviceTest")),
                         ["HiWear failed explicitAccountAttachmentSquareNormal HiwearAccountUiContract.java:103"])
        for frame in (FRAME.replace(UI, "com.unknown."), FRAME.replace("tapPopup(", "bad-method("),
                      FRAME.replace("Contract.java", "Foreign.java"),
                      FRAME.replace(":221", ":0"), FRAME.replace(":221", ":100000"),
                      FRAME + " SECRET", ACCOUNT_FRAME):
            self.assertEqual(failed_locations(report(frame + "\n")), [])
        # Ordinary CRLF is valid, but bare CR and decoded numeric CR references
        # cannot manufacture a line boundary that looks like a real stack frame.
        framed = report("prefix\n" + FRAME + "\n")
        self.assertEqual(failed_locations(framed.replace(b"prefix\n", b"prefix\r")), [])
        for encoded in (b"&#13;", b"&#xD;", b"&#x0d;", b"&#13;&#10;"):
            self.assertEqual(failed_locations(framed.replace(b"prefix\n", b"prefix" + encoded)), [])
        self.assertEqual(failed_locations(
            b'<?xml version="1.0" encoding="ISO-8859-1"?>' + framed), [])
        self.assertEqual(failed_locations(
            b'<?xml version="1.0" encoding="UTF-8"?>' + framed),
            ["HiWear failed automaticMenuAndRecommendation HiwearAutomaticContract.java:221"])
        self.assertEqual(failed_locations(framed.replace(b"prefix", b"prefix\xff")), [])
        for value in (report(FRAME), report(FRAME + "\n", failure=False),
                      report(FRAME + "\n", duplicate=True), report(FRAME + "\n", skip=True),
                      report(FRAME + "\n", method="other"), report(FRAME + "\n", test="Unknown"),
                      b"<!DOCTYPE testsuites [<!ENTITY secret 'value'>]>" + report(FRAME + "\n"),
                      report(FRAME + "\n").decode().encode("utf-16"),
                      report(FRAME + "\n")[:-1]):
            self.assertEqual(failed_locations(value), [])


if __name__ == "__main__":
    unittest.main()
