"""Exercise the actual teardown against a synthetic Wear power transition."""
from pathlib import Path
import subprocess
import tempfile
import unittest


class RoundBatteryReset(unittest.TestCase):
    def test_reset_once_and_observe_only_exact_wear_transition(self):
        source = (Path(__file__).resolve().parents[2] /
                  "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/PlayerBatteryAudioDeviceTest.java").read_text()
        self.assertIn("try { resetBattery(context); } finally { restorePrefs(prefs, previous); }", source)
        method = source[source.index("    private static void resetBattery("):
                        source.index("    private static void battery(")]
        program = """
import java.io.IOException;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

class Battery {
    static int resets, waits, recycled;
    static String shape="round", mode="normal";
    static boolean watch=true;
    static class Build { static class VERSION { static int SDK_INT=30; } }
    static class Context {
        Context getPackageManager(){return this;}
        boolean hasSystemFeature(String name){return watch && name.equals("android.hardware.type.watch");}
    }
    static class InstrumentationRegistry {
        static InstrumentationRegistry getArguments(){return new InstrumentationRegistry();}
        static InstrumentationRegistry getInstrumentation(){return getArguments();}
        String getString(String key){return key.equals("shape") ? shape : null;}
        UiAutomation getUiAutomation(){return new UiAutomation();}
    }
    static class AccessibilityEvent {
        static final int TYPE_WINDOW_STATE_CHANGED=32;
        int type=32;
        String pkg="com.google.android.wearable.sysui";
        String cls="com.google.android.clockwork.sysui.experiences.charging.ChargingActivity";
        int getEventType(){return type;}
        String getPackageName(){return pkg;}
        String getClassName(){return cls;}
        void recycle(){recycled++;}
    }
    static class UiAutomation {
        AccessibilityEvent executeAndWaitForEvent(Runnable command, Predicate<AccessibilityEvent> filter,
                                                   long timeout) throws TimeoutException {
            waits++;
            require(timeout==3000 && resets==0);
            if(mode.equals("unavailable")) throw new IllegalStateException();
            command.run();
            require(resets==1);
            if(mode.equals("absent")) throw new TimeoutException();
            AccessibilityEvent event=new AccessibilityEvent();
            require(filter.test(event));
            event.type=1; require(!filter.test(event)); event.type=32;
            event.pkg="other"; require(!filter.test(event));
            event.pkg="com.google.android.wearable.sysui"; event.cls="other"; require(!filter.test(event));
            return event;
        }
    }
    static class android { static class util { static class Log { static void i(String tag,String message){} } } }
    static void battery(String command) throws IOException {
        require(command.equals("reset")); resets++;
        if(mode.equals("io")) throw new IOException();
    }
    static void require(boolean ok){if(!ok)throw new AssertionError(mode);}
    METHOD
    static void check(String kind,int expectedWaits,boolean failure) throws IOException {
        resets=waits=recycled=0; mode=kind;
        try { resetBattery(new Context()); require(!failure); }
        catch(IllegalStateException error) { require(failure); }
        require(resets==1 && waits==expectedWaits && recycled==(kind.equals("normal")?1:0));
    }
    public static void main(String[] args) throws IOException {
        check("normal",1,false); check("absent",1,false);
        check("io",1,true); check("unavailable",1,true);
        shape="square";check("other",0,false);
        shape="round";watch=false;check("other",0,false);
        watch=true;Build.VERSION.SDK_INT=29;check("other",0,false);
    }
}
""".replace("METHOD", method)
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "Battery.java"
            path.write_text(program)
            subprocess.run(["java", str(path)], check=True, timeout=30)
