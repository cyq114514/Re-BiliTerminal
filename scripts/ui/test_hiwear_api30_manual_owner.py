"""Execute exact Java test-only policies with synthetic identity/registry/gesture witnesses.

No Android or real touch is claimed by these host checks.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountVisualEvidence.java"

class Api30ManualOwnerTest(unittest.TestCase):
    def run_java(self,source):
        with tempfile.TemporaryDirectory() as td:
            path=Path(td)/"ManualOwner.java";path.write_text(source)
            subprocess.run(["java",str(path)],check=True,timeout=30)

    def test_retained_identity_requires_exact_returned_pair(self):
        code=SRC.read_text().split("// BEGIN RETAINED RETURN IDENTITY")[1].split("// END RETAINED RETURN IDENTITY")[0]
        self.run_java("""class ManualOwner{
          METHOD
          static void need(boolean b){if(!b)throw new AssertionError();}
          public static void main(String[] args){
            String a="470:1:1:false:false:[0,0][360,360];",h="469:1:0:true:true:[0,0][360,360];";
            for(String g:new String[]{a+h,h+a}){
              need("account-above".equals(returnIdentity(470,469,360,360,g,g)));
              need("other-layout".equals(returnIdentity(471,469,360,360,g,g)));
              need(returnIdentity(469,469,360,360,g,g)==null);
              need(returnIdentity(-1,469,360,360,g,g)==null);
              need(returnIdentity(470,Integer.MAX_VALUE,360,360,g,g)==null);
              for(String b:new String[]{g+a,g.replace("false","true"),g.replace("360","359"),
                      g.replace(":1:1:",":2:1:"),g.replace("470","471"),g.replace("469","468")}){
                need(returnIdentity(470,469,360,360,g,b)==null);
                need("other-layout".equals(returnIdentity(470,469,360,360,b,b)));
              }
            }
          }
        }""".replace("METHOD",code))

    def test_exact_scope_token_and_visibility_policies(self):
        s=SRC.read_text()
        policy=s[s.index("    static boolean legacyVisibleRegistryPair("):s.index("    static boolean hiddenResultAccepted(")]
        program=r"""class ManualOwner{
        POLICY
        static void need(boolean v){if(!v)throw new AssertionError();}
        public static void main(String[] args){
          need(api30ManualNoticeScope(30,true,true,true));
          for(int sdk:new int[]{19,21,28,29,31})need(!api30ManualNoticeScope(sdk,true,true,true));
          need(!api30ManualNoticeScope(30,false,true,true));
          need(!api30ManualNoticeScope(30,true,false,true));
          need(!api30ManualNoticeScope(30,true,true,false));
          Object decor=new Object(),token=new Object();
          need(manualTokenMatches(3,3,decor,decor,token,token));
          need(!manualTokenMatches(3,4,decor,decor,token,token));
          need(!manualTokenMatches(-1,-1,decor,decor,token,token));
          need(!manualTokenMatches(Integer.MAX_VALUE,Integer.MAX_VALUE,decor,decor,token,token));
          need(!manualTokenMatches(3,3,decor,new Object(),token,token));
          need(!manualTokenMatches(3,3,decor,decor,token,new Object()));
          need(!manualTokenMatches(3,3,decor,decor,null,null));
          need(!manualTokenMatches(3,3,null,null,token,token));
          // Same fresh hidden node permits only asking for stronger proof.
          need(mayCheckApi30ManualInvisible(true,true,true,true,false,true));
          for(int i=0;i<6;i++){
            boolean[] p={true,true,true,true,false,true};p[i]=!p[i];
            need(!mayCheckApi30ManualInvisible(p[0],p[1],p[2],p[3],p[4],p[5]));
          }
          need(stableManualGeometry("complete","complete"));
          need(!stableManualGeometry("",""));
          need(!stableManualGeometry("complete","changed"));
          need(!stableManualGeometry(null,"complete"));
          need(stableManualGeometry("a".repeat(1799),"a".repeat(1799)));
          need(!stableManualGeometry("a".repeat(1800),"a".repeat(1800)));
          // All 11 conditions are mandatory: known unique/fresh/visible
          // exact roots on each query, no IME/foreign owner, stable geometry/token.
          need(api30ManualVisiblePair(true,true,false,true,true,true,false,true,true,true,true));
          for(int i=0;i<11;i++){
            boolean[] p={true,true,false,true,true,true,false,true,true,true,true};p[i]=!p[i];
            need(!api30ManualVisiblePair(p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7],p[8],p[9],p[10]));
          }
        }
        }""".replace("POLICY",policy)
        self.run_java(program)
        self.assertIn("root.refresh()&&root.getWindowId()==id",s)
        self.assertIn("exactRoot=ownFreshRoot&&w.isActive()&&w.isFocused()",s)
        self.assertIn("&&(rootVisibility=(root.isVisibleToUser()?1:0))==1",s)
        self.assertIn("ownFreshRoot,foreignApplicationActive",s)
        self.assertIn("if(manualInvisible)return manualVisibleRegistryOwner(a,local,before)",s)
        self.assertIn("before!=null&&sameManualOwner(before,manualPin)&&currentManualOwner(a,local)",s)
        self.assertIn("owner==ownedWindow(a)&&score[0]>=.45&&score[1]>=20",s)
        self.assertIn("proof.snapshot.same(snapshot(a,view,scrollId,true))&&clearPointerNow",s)

    def test_exact_registry_pair_attempt_rejects_missing_hidden_ime_foreign_and_changed_token(self):
        s=SRC.read_text()
        policy=s[s.index("    static boolean legacyVisibleRegistryPair("):s.index("    static boolean hiddenResultAccepted(")]
        fallback=s[s.index("    private int manualVisibleRegistryOwner("):s.index("    private int ownedWindow(")]
        program=r"""class ManualOwner{
        POLICY
        // Synthetic transport stubs exercise the actual alternative proof method.
        static class Activity {}
        static class PointerWindow{
          boolean known,exact,ime,ownImeRoute; String geometry;
          PointerWindow(boolean k,boolean e,boolean i,boolean o,String g){known=k;exact=e;ime=i;ownImeRoute=o;geometry=g;}
        }
        static class Api21{
          static PointerWindow first,second;static int calls;
          static PointerWindow pointer(Object r,Activity a,int id,Object path){if(id!=7||path!=null)throw new AssertionError();return ++calls==1?first:second;}
        }
        static class android {static class util {static class Log {static void i(String a,String b){}}}}
        enum OwnerProbe {EXACT,REGISTRY}
        OwnerProbe outcome;Object runner=new Object();
        String manualRejection;
        PointerWindow manualFirstFocus,manualSecondFocus;
        int manualRegistryAttempts,manualRegistryAccepted,manualRegistryFailed;
        Object stable=new Object(),changed=new Object();Object manualPin=stable;
        boolean changeFirst,changeSecond;
        Object manualDecor(Activity a,int i){return Api21.calls==1&&changeFirst||Api21.calls==2&&changeSecond?changed:stable;}
        boolean sameManualOwner(Object a,Object b){return a!=null&&a==b;}
        boolean currentManualOwner(Activity a,int i){return i==7&&sameManualOwner(manualPin,manualDecor(a,i));}
        int ownerResult(int result,OwnerProbe p){outcome=p;return result;}
        void ownerNote(String ignored){}
        FALLBACK
        static PointerWindow yes(){return new PointerWindow(true,true,false,true,"same");}
        static void need(boolean v){if(!v)throw new AssertionError();}
        static void run(PointerWindow first,PointerWindow second,boolean change1,boolean change2,boolean accepted){
          ManualOwner m=new ManualOwner();
          Api21.first=first;Api21.second=second;Api21.calls=0;m.changeFirst=change1;m.changeSecond=change2;
          need(m.manualVisibleRegistryOwner(new Activity(),7,m.stable)==(accepted?7:-1));
          need(Api21.calls==2&&m.manualRegistryAttempts==1&&m.manualRegistryAccepted==(accepted?1:0)&&m.manualRegistryFailed==(accepted?0:1));
          need(m.outcome==(accepted?OwnerProbe.EXACT:OwnerProbe.REGISTRY));
          if("root-or-focus".equals(m.manualRejection)){
            need(!accepted&&m.manualFirstFocus==first&&m.manualSecondFocus==second);
          }else need(m.manualFirstFocus==null&&m.manualSecondFocus==null);
        }
        public static void main(String[] args){
          run(yes(),yes(),false,false,true);
          for(int i=0;i<2;i++){
            PointerWindow[] p={yes(),yes()};p[i].known=false;run(p[0],p[1],false,false,false);
            p=new PointerWindow[]{yes(),yes()};p[i].exact=false;run(p[0],p[1],false,false,false);
            p=new PointerWindow[]{yes(),yes()};p[i].ime=true;run(p[0],p[1],false,false,false);
            p=new PointerWindow[]{yes(),yes()};p[i].ownImeRoute=false;run(p[0],p[1],false,false,false);
          }
          PointerWindow swapped=yes();swapped.geometry="different";run(yes(),swapped,false,false,false);
          PointerWindow truncated1=yes(),truncated2=yes();truncated1.geometry=truncated2.geometry="a".repeat(1800);
          run(truncated1,truncated2,false,false,false);
          PointerWindow empty1=yes(),empty2=yes();empty1.geometry=empty2.geometry="";run(empty1,empty2,false,false,false);
          run(yes(),yes(),true,false,false);run(yes(),yes(),false,true,false);
        }
        }""".replace("POLICY",policy).replace("FALLBACK",fallback.replace("ManualOwner initial","Object initial"))
        self.run_java(program)

    def test_retained_focus_metadata_does_not_infer_unobserved_root(self):
        s=SRC.read_text()
        source=s[s.index("    static final class PointerWindow {"):s.index("    // BEGIN HIWEAR WINDOW PATH")]
        program=r"""class ManualOwner{
        METADATA
        static void check(String got,String expected){
          if(!java.util.Objects.equals(got,expected))throw new AssertionError(got);
        }
        static PointerWindow sample(boolean exact,int a,int f,boolean oa,boolean of,int v){
          return new PointerWindow(true,exact,false,false,true,"not diagnostic","not diagnostic",a,f,oa,of,v);
        }
        public static void main(String[] args){
          check(manualFocusFields(sample(true,1,1,true,true,1)),"1,1,true,true,true");
          check(manualFocusFields(sample(false,1,1,true,true,0)),"1,1,true,true,false");
          check(manualFocusFields(sample(false,0,1,false,true,-1)),"0,1,false,true,u");
          check(manualFocusFields(sample(false,2,1,true,true,1)),"2,1,true,true,true");
          check(manualFocusFields(sample(false,1,1,true,true,-1)),null);
          check(manualFocusFields(sample(false,1,1,false,true,0)),null);
          check(manualFocusFields(sample(false,0,1,true,true,0)),null);
          check(manualFocusFields(sample(false,100,1,true,true,0)),null);
          check(manualFocusFields(sample(false,1,1,true,true,1)),null);
          check(manualFocusFields(null),null);
        }
        }""".replace("METADATA",source)
        self.run_java(program)
        # The original pointer queries stay the only calls in the fallback.
        fallback=s[s.index("    private int manualVisibleRegistryOwner("):s.index("    private int ownedWindow(")]
        self.assertEqual(fallback.count("Api21.pointer("),2)
        failure=s[s.index("    public void failure("):s.index('note("manual-root-focus first=')]
        self.assertIn('manualFocusFields(manualFirstFocus)',failure)

    def test_original_timeout_cannot_be_accepted_late(self):
        s=SRC.read_text()
        deadline=s[s.index("    private boolean beforeManualDeadline("):s.index("    private int manualVisibleRegistryOwner(")]
        program=r"""class ManualOwner{
        static class Activity{}
        static class SystemClock{static long time;static long uptimeMillis(){return time;}}
        boolean manual;Object manualPin;
        boolean manualNoticeStage(Activity a){return manual;}
        DEADLINE
        static void need(boolean v){if(!v)throw new AssertionError();}
        public static void main(String[] args){
          ManualOwner m=new ManualOwner();Activity a=new Activity();m.manual=true;
          SystemClock.time=6499;need(m.beforeManualDeadline(a,6500));
          SystemClock.time=6500;need(!m.beforeManualDeadline(a,6500));
          SystemClock.time=8000;need(!m.beforeManualDeadline(a,6500));
          m.manual=false;need(m.beforeManualDeadline(a,6500));
          m.manualPin=new Object();need(!m.beforeManualDeadline(a,6500));
        }
        }""".replace("DEADLINE",deadline)
        self.run_java(program)
        self.assertIn("if(id>=0&&last==id&&beforeManualDeadline(a,end))return id;",s)
        self.assertIn("if(clear&&prior&&beforeManualDeadline(a,end))return;",s)
        self.assertIn("oldFrame!=null&&\n                                     beforeManualDeadline(a,end)",s)

    def test_exact_manual_tap_cancels_token_change_without_up_or_replay(self):
        s=SRC.read_text()
        gesture=s[s.index("    private void guardManualGesture("):s.index("    private void tapAt(")]
        program=r"""class ManualOwner{
        static class Activity{}
        static class MotionEvent{static final int ACTION_DOWN=0,ACTION_UP=1,ACTION_CANCEL=3;}
        static class SystemClock{static long uptimeMillis(){return 1L;}static void sleep(int n){}}
        static class Runner{void waitForIdleSync(){}}
        Runner runner=new Runner();
        java.util.List<Integer> calls=new java.util.ArrayList<>();
        boolean own=true,changeOnDown=false,brokenAfterDown=false,broken=false;
        RuntimeException unreachable=new IllegalStateException("synthetic observation failure");
        boolean currentManualOwner(Activity a,int owner){if(broken)throw unreachable;return own&&owner==7;}
        void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
        void event(long down,int action,int x,int y){
          calls.add(action);
          if(action==MotionEvent.ACTION_DOWN&&changeOnDown)own=false;
          if(action==MotionEvent.ACTION_DOWN&&brokenAfterDown)broken=true;
        }
        GESTURE
        static void need(boolean v){if(!v)throw new AssertionError();}
        static void fail(Runnable r){try{r.run();}catch(AssertionError expected){return;}throw new AssertionError();}
        public static void main(String[] args){
          ManualOwner ok=new ManualOwner();ok.manualTapAt(new Activity(),7,5,6);need(ok.calls.equals(java.util.List.of(0,1)));
          ManualOwner before=new ManualOwner();before.own=false;
          fail(()->before.manualTapAt(new Activity(),7,5,6));need(before.calls.isEmpty());
          ManualOwner after=new ManualOwner();after.changeOnDown=true;
          fail(()->after.manualTapAt(new Activity(),7,5,6));need(after.calls.equals(java.util.List.of(0,3)));
          ManualOwner broken=new ManualOwner();broken.brokenAfterDown=true;
          try{broken.manualTapAt(new Activity(),7,5,6);throw new AssertionError();}
          catch(IllegalStateException same){need(same==broken.unreachable);}
          need(broken.calls.equals(java.util.List.of(0,3)));
        }
        }""".replace("GESTURE",gesture)
        self.run_java(program)
        self.assertIn("if(manualPin!=null||manualNoticeStage(a))manualTapAt",s)
        self.assertIn("guardManualGesture(a,owner,down,x,previous);event(down,MotionEvent.ACTION_MOVE",s)
        self.assertIn("guardManualGesture(a,owner,down,x,to);event(down,MotionEvent.ACTION_UP",s)

    def test_api30_stale_observer_refresh_is_bounded_and_scoped(self):
        s=SRC.read_text()
        await_block=s[s.index("    public int awaitOwner(Activity a){"):s.index("    private static Rect pointPath(")]
        self.assertEqual(1, await_block.count("HiwearWindowObserver.refresh("))
        self.assertIn("private boolean refreshedStaleObserver;", s)
        self.assertIn("enteredAccount&&manualPin!=null&&manualRegistryAccepted==0", await_block)
        self.assertIn('"account-above".equals(returnIdentity(outgoingWindow,manualPin.window,', await_block)
        self.assertEqual(1, s.count("refreshedStaleObserver="))
        self.assertIn("!refreshedStaleObserver&&Build.VERSION.SDK_INT==30&&manualNoticeStage(a)", await_block)
        self.assertIn('lastOwnerProbe==OwnerProbe.REGISTRY&&"root-or-focus".equals(manualRejection)', await_block)
        self.assertIn('"1,1,true,true,false".equals(manualFocusFields(manualFirstFocus))', await_block)
        self.assertIn('"1,1,true,true,false".equals(manualFocusFields(manualSecondFocus))', await_block)
        self.assertIn("refreshedStaleObserver=true;", await_block)

if __name__=="__main__":unittest.main()
