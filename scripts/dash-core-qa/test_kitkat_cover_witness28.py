"""Run the real observer against an Intent-copying host boundary; never a device verdict."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
PKG = "com.RobinNotBad.BiliClient.activity.music"
PAGE = "com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity"
CORE = ROOT / "app/src/androidTest/java" / Path(*PKG.split(".")) / "CoverLaunchWitness28.java"
STUB = {
    "android.os.Build": "public class Build {public static class VERSION {public static int SDK_INT=28;}}",
    "android.os.Bundle": "public class Bundle {}",
    "android.os.Looper": """public class Looper {public static boolean idle,fail;
        public static Looper getMainLooper(){return new Looper();} public Looper getQueue(){return this;}
        public boolean isIdle(){if(fail)throw new LinkageError();return idle;}}""",
    "android.content.Context": "public class Context {public Context getApplicationContext(){return this;}}",
    "android.content.Intent": """public class Intent {public String component="target";
        public java.util.Map<String,Long> extras=new java.util.HashMap<>(); public Intent(){}
        public Intent(Intent i){component=i.component;extras.putAll(i.extras);}
        public boolean filterEquals(Intent i){return i!=null&&component.equals(i.component);}
        public boolean hasExtra(String k){return extras.containsKey(k);}
        public long getLongExtra(String k,long unknown){return extras.getOrDefault(k,unknown);}
        public Intent putExtra(String k,long v){extras.put(k,v);return this;}
        public void removeExtra(String k){extras.remove(k);}}""",
    "android.app.Activity": """public class Activity {public android.content.Intent intent;
        public android.content.Intent getIntent(){return intent;}}""",
    "android.app.Application": """public class Application extends android.content.Context {
        public boolean fail; public ActivityLifecycleCallbacks cb;
        public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){if(fail)throw new IllegalStateException();cb=c;}
        public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){if(cb==c)cb=null;}
        public interface ActivityLifecycleCallbacks {
            void onActivityCreated(Activity a,android.os.Bundle b); void onActivityStarted(Activity a);
            void onActivityResumed(Activity a); void onActivityPaused(Activity a); void onActivityStopped(Activity a);
            void onActivityDestroyed(Activity a); void onActivitySaveInstanceState(Activity a,android.os.Bundle b);}}""",
    PAGE: "public class AudioPlayerActivity extends android.app.Activity {}",
}
MAIN = """import android.app.Application;
import android.content.Intent;
import android.os.*;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
public class WitnessHost {
 static AudioPlayerActivity page(Intent intent){AudioPlayerActivity a=new AudioPlayerActivity();a.intent=intent;return a;}
 static void expect(CoverLaunchWitness28 w,String life,String idle){
    if(!CoverLaunchWitness28.snapshot(w).equals(" life="+life+" idle="+idle))throw new AssertionError(life);}
 public static void main(String[] args){
    Application app=new Application();Intent sent=new Intent();
    CoverLaunchWitness28 w=CoverLaunchWitness28.attach(app,sent);expect(w,"NONE","NO");
    String key=sent.extras.keySet().iterator().next();long token=sent.getLongExtra(key,0);
    if(token==0 || CoverLaunchWitness28.attach(app,sent)!=null || app.cb!=w || sent.getLongExtra(key,0)!=token)throw new AssertionError();
    Intent otherToken=new Intent(sent);otherToken.putExtra(key,token+1);
    Intent otherComponent=new Intent(sent);otherComponent.component="other";
    for(Intent i:new Intent[]{new Intent(),otherToken,otherComponent}){app.cb.onActivityCreated(page(i),null);expect(w,"NONE","NO");}
    android.app.Activity wrongType=new android.app.Activity(); wrongType.intent=new Intent(sent);
    app.cb.onActivityCreated(wrongType,null);expect(w,"NONE","NO");
    AudioPlayerActivity a=page(new Intent(sent));app.cb.onActivityCreated(a,null);expect(w,"CREATED","NO");
    app.cb.onActivityStarted(a);expect(w,"STARTED","NO");app.cb.onActivityResumed(a);Looper.idle=true;expect(w,"RESUMED","YES");
    app.cb.onActivityPaused(a);expect(w,"PAUSED","YES");app.cb.onActivityStopped(a);expect(w,"STOPPED","YES");
    app.cb.onActivityDestroyed(a);expect(w,"DESTROYED","YES");
    app.cb.onActivityCreated(page(new Intent(sent)),null);expect(w,"MULTIPLE","YES");
    app.cb.onActivityStarted(a);expect(w,"MULTIPLE","YES");
    Looper.fail=true;expect(w,"MULTIPLE","UNAVAILABLE");Looper.fail=false;
    w.close();if(app.cb!=null || sent.hasExtra(key))throw new AssertionError();
    w=CoverLaunchWitness28.attach(app,sent);app.cb.onActivityResumed(page(new Intent(sent)));expect(w,"UNAVAILABLE","YES");w.close();
    app.fail=true;if(CoverLaunchWitness28.attach(app,sent)!=null || sent.hasExtra(key))throw new AssertionError();
    expect(null,"UNAVAILABLE","YES");Build.VERSION.SDK_INT=21;app.fail=false;
    if(CoverLaunchWitness28.attach(app,sent)!=null || app.cb!=null || sent.hasExtra(key))throw new AssertionError();
 }
}"""


class Witness28(unittest.TestCase):
    def test_real_source_owner_lifecycle_and_unavailable(self):
        with tempfile.TemporaryDirectory() as t:
            tmp = Path(t)
            files = [str(CORE)]
            for name, body in {**STUB, PKG + ".WitnessHost": MAIN}.items():
                package, short = name.rsplit(".", 1)
                path = tmp / (short + ".java")
                path.write_text(f"package {package};\n{body}")
                files.append(str(path))
            subprocess.run(["java", "-m", "jdk.compiler/com.sun.tools.javac.Main",
                            "-d", str(tmp), *files], check=True, timeout=30)
            subprocess.run(["java", "-cp", str(tmp), PKG + ".WitnessHost"], check=True, timeout=15)


if __name__ == "__main__":
    unittest.main()
