"""Actual pure Java identity + evidence receipts; no simulated Android success."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from verify_offline_acore_receipt import verify, BEFORE, TAIL, ACTION, AFTER
from test_check_offline_feed_log import hidden_fixture_png
import hashlib

ROOT=Path(__file__).resolve().parents[2]
UI=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"

class OfflineAcoreGuardTest(unittest.TestCase):
    def test_actual_identity(self):
        src=(UI/"OfflineAcoreCrash.java").read_text()
        body=src.split("// BEGIN PURE ACORE IDENTITY",1)[1].split("// END PURE ACORE IDENTITY",1)[0]
        program=r'''
public class AcoreControls {
    static final String MODEL="android.process.acore",SHARED="android.uid.shared";
    static void need(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        need(stock(1,1,2,10123,10123,SHARED,"/system/priv-app/ContactsProvider.apk"));
        need(!stock(0,1,2,10123,10123,SHARED,"/system/priv-app/ContactsProvider.apk"));
        need(!stock(3,1,2,10123,10123,SHARED,"/system/priv-app/ContactsProvider.apk"));
        need(!stock(1,1,2,10122,10123,SHARED,"/system/priv-app/ContactsProvider.apk"));
        need(!stock(1,1,2,10123,10123,"other","/system/priv-app/ContactsProvider.apk"));
        need(!stock(1,1,2,10123,10123,SHARED,"/data/app/ContactsProvider.apk"));
        need(!stock(1,1,2,10123,10123,SHARED,"/system/priv-app/../ContactsProvider.apk"));
        for(int mask=0;mask<128;mask++){
            need(error((mask&1)==0?1:2,(mask&2)==0?1:2,1,(mask&4)==0?MODEL:"other",
                (mask&8)==0?10123:10124,10123,(mask&16)==0?200:0,(mask&32)==0?300:200,
                (mask&64)==0?10125:10123)==(mask==0));
        }
        String stat="200 (android.process.acore) S"+" 1".repeat(18)+" 777 1\n";
        need(start(stat,200)==777);need(start(stat,201)==0);
        need(start(stat.replace(" S"," Z"),200)==0);
        need(start(stat.replace(" 777 "," 999999999999999999999999999 "),200)==0);
        need(start(stat.trim(),200)==0);
        String status="Tgid:\t200\nPid:\t200\nUid:\t10123\t10123\t10123\t10123\n";
        need(status(status,200,10123));need(!status(status+status,200,10123));
        need(!status(status.replace("Pid:\t200","Pid:\t201"),200,10123));
        need(!status(status.replace("Uid:\t10123","Uid:\t10122"),200,10123));
        need(!status(status.replace("Tgid:","TgidX:"),200,10123));
        need(command(MODEL+"\0\0"));need(!command(MODEL));need(!command(MODEL+"\0other"));
        need(!command("other\0"));need(!command(MODEL+"x\0"));
    }
}
'''
        program=program.replace("    static void need(boolean ok)",body+"\n    static void need(boolean ok)")
        with tempfile.TemporaryDirectory() as d:
            f=Path(d)/"AcoreControls.java";f.write_text(program)
            r=subprocess.run(["java",str(f)],capture_output=True,text=True,timeout=30)
            self.assertEqual(r.returncode,0,r.stderr)
    def test_receipts_and_red_prefix(self):
        png=hidden_fixture_png()
        before=BEFORE+hashlib.sha256(png).hexdigest()+TAIL
        def pair(line):
            return "INSTRUMENTATION_STATUS: stream=\n"+line+"\n\nINSTRUMENTATION_STATUS_CODE: 2\n"
        a,b,c=map(pair,(before,ACTION,AFTER))
        good=a+b+c
        touch=pair("OFFLINE_ENTRY_TOUCH card=fixture")
        self.assertTrue(verify("",19,True,b""))
        self.assertTrue(verify(a,19,False,png))
        self.assertTrue(verify(a+b,19,False,png))
        self.assertTrue(verify(good+touch,19,True,png))
        for bad in (b,c,a+c,good+b,good.replace("livePid=true","livePid=false"),
                    "prefix "+good,good+"\nOFFLINE_ACORE SECRET",good.replace("CODE: 2","CODE: 1"),
                    before,good.replace(before,a),touch+good,a+touch):
            self.assertFalse(verify(bad,19,False,png))
        self.assertFalse(verify(a,19,True,png))
        self.assertFalse(verify(good,19,True,png))
        self.assertFalse(verify(good+touch,21,True,png))
        self.assertFalse(verify(good+touch,19,True,b""))
        self.assertFalse(verify(good+touch,19,True,png[:-1]))
        self.assertFalse(verify("",19,True,png))
        self.assertFalse(verify("",19,True,b"",True))
        self.assertFalse(verify(good+touch,19,True,png,False))
        self.assertFalse(verify(good+"OFFLINE_ENTRY_TOUCH card=fake",19,True,png))
        # A hash-matched truncated or wrong-header PNG must still fail the
        # same complete decoder used by the real hidden-control evidence.
        bogus=png[:-1]
        self.assertFalse(verify(good+touch,19,True,bogus))
        self.assertFalse(verify((good+touch).replace(hashlib.sha256(png).hexdigest(),hashlib.sha256(bogus).hexdigest()),
                                19,True,bogus))
    def test_scope_and_deadline(self):
        source=(UI/"OfflineAcoreCrash.java").read_text()
        self.assertIn('inst.getClass()!=KitkatWatchUiDeviceTest.class',source)
        self.assertIn('Build.VERSION.SDK_INT!=19',source)
        self.assertIn('end=SystemClock.uptimeMillis()+10000',source)
        self.assertEqual(source.count('performAction(AccessibilityNodeInfo.ACTION_CLICK)'),1)
        self.assertLess(source.index('attempted=true;owner=first'),source.index('save.proof(frame,"acore-before")'))
        self.assertLess(source.index('save.proof(frame,"acore-before")'),source.index('finalDialog.button.performAction'))
        self.assertIn('!entryState[0]&&entryState[1]&&entryState[2]&&entryState[3]',source)
        self.assertIn('restored!=null&&!owner.same(restored)',source)
        self.assertIn('restored!=null&&restored.focused&&time(end)',source)
        self.assertIn('crash.same(still)',source)
        self.assertIn('pm.checkSignatures(PROVIDER,name)',source)
        self.assertIn('root.getWindowId()!=id',source)
        self.assertNotIn('sendPointerSync',source)
        self.assertNotIn('setServiceInfo',source)
        test=(UI/"OfflineFeedPlaybackDeviceTest.java").read_text()
        self.assertLess(test.index('acore.awaitEntry'),test.index('OfflineFeedDeviceEvidence.reach(inst,listing'))
        self.assertLess(test.index('OfflineFeedDeviceEvidence.reach(inst,listing'),test.index('touch(inst,target.x,target.y)'))
        self.assertIn('awaitControlsHidden(inst, playing)',test)
        self.assertIn('saveProof(ctx, screen, "failure")',test)
        workflow=(ROOT/".github/workflows/short-video-legacy.yml").read_text()
        self.assertIn('if [[ "$TEST_API" == 19 ]]; then acore_args=',workflow)
        self.assertIn('verify_short_hidden_receipts.py "$out"',workflow)
        self.assertIn('verify_offline_acore_receipt.py "$out"',workflow)
        self.assertIn('RB_ACORE_FILE=0',workflow)
        self.assertIn('RB_ACORE_FILE=1',workflow)
        self.assertNotIn("if grep -q '^OFFLINE_ACORE before='",workflow)
        self.assertIn('frameSha(output)',source)
if __name__=="__main__":unittest.main()
