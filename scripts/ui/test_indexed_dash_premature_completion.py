"""Execute the real completion/resume branches with fake UI/native endpoints.

The helper/controller logic is actual checked-in Java; these are host controls,
not Android playback, native seek, timing or decoder validation.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "app/src/main/java/com/RobinNotBad/BiliClient"
PLAYER = APP / "activity/player/PlayerActivity.java"


def between(text, start, end):
    first = text.index(start)
    return text[first:text.index(end, first)]


def java_body(path, class_name):
    text = path.read_text()
    return text.split("\n", 1)[1].replace("public final class " + class_name,
                                           "final class " + class_name, 1)


class IndexedDashPrematureCompletionTest(unittest.TestCase):
    def test_native_completion_manual_recovery_and_other_paths(self):
        src = PLAYER.read_text()
        begin = "        ijkPlayer.setOnCompletionListener(iMediaPlayer -> {\n"
        completion = src.split(begin, 1)[1].split("            finishWatching = true;", 1)[0]
        completion += "            finishWatching = true;\n"
        helpers = between(src, "    private DashReadFailure dashDemand() {",
                          "    private void dashCoreEvent(")
        resume = between(src, "    private DashReadFailure recoverableDash() {",
                         "    @Override\n    public void onConfigurationChanged")
        repaint_guard = between(src, "    private void repaintPausedFrame(boolean confirmForegroundFrame) {",
                                "        finishPausedRepaint();")
        repaint_guard = repaint_guard.replace("private void repaintPausedFrame", "private boolean mayRepaint")
        repaint_guard = repaint_guard.replace("return;", "return false;") + "        return true;\n    }\n"
        control = between(src, "    public void controlVideo() {", "    private boolean isNativeSingleFileCandidate()")
        # The genuine replay/explicit-play entry is executed, not simulated by a
        # scalar selection. UI/network refresh actions below are only fake endpoints.
        sources = [
            java_body(APP / "service/dash/DashReadFailure.java", "DashReadFailure"),
            java_body(APP / "service/dash/IndexedDashSeekQueue.java", "IndexedDashSeekQueue"),
            java_body(APP / "activity/player/PlaybackSeekGuard.java", "PlaybackSeekGuard"),
        ]
        with tempfile.TemporaryDirectory() as d:
            file = Path(d) / "Driver.java"
            file.write_text(HARNESS.replace("/* COMPLETION */", completion)
                            .replace("/* HELPERS */", helpers)
                            .replace("/* RESUME */", resume)
                            .replace("/* REPAINT */", repaint_guard)
                            .replace("/* CONTROL */", control) + "\n" + "\n".join(sources))
            subprocess.run(["java", str(file)], check=True, timeout=30)

    def test_source_samples_current_generation_and_no_automatic_start(self):
        src = PLAYER.read_text()
        progress = between(src, "    private void progressChange() {", "    private void syncClipSkipPosition()")
        read = progress.index("player.getCurrentPosition()")
        self.assertLess(progress.index("sampledDemand.generation()"), read)
        self.assertLess(progress.index("mayObserveIndexedCompletion(player, sampledCore, generation)"), read)
        self.assertLess(progress.index("readStartedAt = sampledDemand"), read)
        after = progress[read:]
        self.assertIn("indexedEligible && mayObserveIndexedCompletion(player, sampledCore, generation)", after)
        self.assertIn("sampledCore != indexedDashCore", after)
        self.assertIn("sampledTicket != sampledDemand.generation() || sampledDemand.isPrematureNativeStop()", after)
        self.assertIn("observeIndexedPosition(sampledTicket, generation", after)
        self.assertIn("discardIndexedPosition(sampledTicket)", after)
        self.assertIn("synchronized (sampledDemand)", after)
        callback = src.split("ijkPlayer.setOnCompletionListener(iMediaPlayer -> {", 1)[1].split(
            "        final boolean nativeDirectAttempt", 1)[0]
        self.assertNotIn("getCurrentPosition()", callback)
        self.assertLess(callback.index("q.onNativeComplete()"), callback.index("stopIfPrematureIndexedCompletion"))
        self.assertLess(callback.index("isRepaintCompletion"), callback.index("stopIfPrematureIndexedCompletion"))
        self.assertLess(callback.index("stopIfInterrupted"), callback.index("stopIfPrematureIndexedCompletion"))
        self.assertLess(callback.index("stopIfPrematureIndexedCompletion"), callback.index("finishWatching = true;"))
        self.assertIn("!indexedSeekWasPending", callback)
        self.assertIn("if (target > 0 && prematureIndexedStop() == null)", src)
        # Explicit gesture/buttons/external play opt in; automatic callbacks retain
        # the no-argument entry and cannot start a latched native decoder.
        self.assertEqual(src.count("playerResume(true);"), 4)
        self.assertTrue("if (!isFinishing() && !isDestroyed()) playerResume();" in src,
                        "automatic panel close must not opt in to the recovery")
        interaction_resume = between(src, "if (shouldResume && !isPlaying && !finishWatching",
                                     "updateInteractionBacktrackVisibility();")
        self.assertIn("playerResume();", interaction_resume)
        self.assertNotIn("playerResume(true);", interaction_resume)
        self.assertIn("private void playerResume() {\n        playerResume(false);", src)


HARNESS = r"""
class Driver {
    static long tick=1300;
    static class SystemClock {static long elapsedRealtime(){return tick;}}
    static class IjkMediaPlayer {
        int starts, seeks;
        long seek=-1;
        void start(){starts++;}
        void seekTo(long p){seek=p;seeks++;}
    }
    static class IndexedDashCore {
        final DashReadFailure state=new DashReadFailure();
        DashReadFailure demand(){return state;}
    }
    static class DashPlaybackProxy {
        final DashReadFailure state=new DashReadFailure();
        DashReadFailure demand(){return state;}
    }
    static class PausedSurfaceRenderTail {
        static boolean isRepaintCompletion(boolean repainting,boolean muteHeld,boolean playing){
            return repainting || (muteHeld && !playing);
        }
    }
    static class FirstFrame {void finish(){}}
    static class View {static final int VISIBLE=0;}
    static class Control {
        void setImageResource(int i){}
        void setVisibility(int i){}
    }
    static class Hud {void setPlaying(boolean b){}}
    static class Dm {void pause(){} void resume(){}}
    static class Logu {static void w(String a,String b){} static void v(String a){}}
    static class LiveAttempt {void resetForManualRetry(){}}
    static class Startup {boolean canRetryEarly(){return false;}void reset(){}}
    static class Interaction {Edges edges=new Edges();}
    static class Edges {Object questions=new Object();}
    enum Reload {RETRY}
    IjkMediaPlayer ijkPlayer=new IjkMediaPlayer();
    IndexedDashCore indexedDashCore=new IndexedDashCore();
    DashPlaybackProxy dashProxy;
    IndexedDashSeekQueue indexedDashSeekQueue;
    IjkMediaPlayer indexedDashSeekPlayer;
    final PlaybackSeekGuard seekGuard=new PlaybackSeekGuard();
    String dashAudio="fixture";
    boolean destroyed,isPrepared=true,isPlaying=true,userPaused,finishWatching,playerError,refreshingSource;
    boolean isOnlineVideo=true,isLiveMode,isThirdPartyPlayback,isAudioOnlyMode,castStarted,questionShown;
    boolean inBackground,hasDanmaku,liveReconnectDeferred,danmakuPausedByBuffering;
    boolean checkTextureOnPlay,surfaceNeedsRebind,hasSurface=true;
    long pendingPausedSeekMs=-1,foregroundRepaintResumePosition=-1,seekHoldTargetMs=-1,progress_history;
    int video_now=119754,video_now_last=119754,video_all=404000,currentQuality;
    long videoDurationMs=404667;
    IjkMediaPlayer pausedRepaintPlayer,mutedAfterSurfaceRenderTail,mutedAfterRepaintPauseFailure;
    final FirstFrame firstFrameLoading=new FirstFrame();
    final Startup startup=new Startup();
    Control btn_control=new Control(); Hud qookieHud=new Hud(); Dm mDanmakuView=new Dm();
    LiveAttempt liveRouteAttempt;
    Interaction interactionData;
    int pauses,rebuilds,repaintFinishes;
    long rebuildTarget=-1;
    void clearBuffering(){}
    void closeLiveDanmaku(){}
    int playIconRes(boolean b){return 0;}
    boolean hasMediaSession(){return false;}
    void updateMediaSessionPlaybackState(){}
    void showcon(){}
    void finishPausedRepaint(){if(pausedRepaintPlayer!=null)repaintFinishes++;pausedRepaintPlayer=null;}
    void playerPause(){playerPause(true);}
    void playerPause(boolean pauseNative){isPlaying=false;userPaused=true;pauses++;}
    void dashCoreEvent(String k,long a,long b,long c){}
    void reconnectLiveAfterBackground(){}
    boolean isFinishing(){return false;}
    void applyVolumeGain(){}
    void watchTextureResume(boolean x){}
    long safeDanmakuTime(){return 0;}
    boolean hasPlaybackSurface(){return hasSurface;}
    void retryAfterPlayerError(){retryAfterPlayerError(video_now);}
    void retryAfterPlayerError(long target){
        rebuilds++;rebuildTarget=target;isPrepared=false;isPlaying=false;
        if(indexedDashCore!=null)indexedDashCore.demand().reset();
        indexedDashCore=null;ijkPlayer=null;
    }
    boolean canRefreshSource(){return false;}
    void switchQuality(int q,Reload r){throw new AssertionError("unexpected refresh");}
    void autohideReset(){}
    void seekDanmakuTo(long t,String reason){}
    /* HELPERS */
    /* RESUME */
    /* REPAINT */
    /* CONTROL */
    void complete(IjkMediaPlayer iMediaPlayer) {
    /* COMPLETION */
    }

    DashReadFailure demand(){return indexedDashCore.demand();}
    void prime(int position) throws Exception {
        video_now=position;video_now_last=position;
        DashReadFailure state=demand();
        // Same harness successfully compiles with the old sources. The old
        // model has no periodic evidence receiver, and fails the actual callback assertion.
        java.lang.reflect.Method method;
        try{
            method=DashReadFailure.class.getMethod("observeIndexedPosition",long.class,long.class,
                    int.class,long.class,long.class);
        }catch(NoSuchMethodException old){return;}
        long ticket=state.generation(),seek=seekGuard.generation();
        method.invoke(state,ticket,seek,position-250,1000L,1010L);
        method.invoke(state,ticket,seek,position,1250L,1260L);
    }
    boolean premature() throws Exception {
        try{return (Boolean)DashReadFailure.class.getMethod("isPrematureNativeStop").invoke(demand());}
        catch(NoSuchMethodException old){return false;}
    }
    void require(boolean x,String message){if(!x)throw new AssertionError(message);}
    static Driver early() throws Exception {
        tick=1300;Driver d=new Driver();d.prime(119754);d.complete(d.ijkPlayer);
        d.require(!d.finishWatching,"mid-stream native completion was reported as episode end");
        d.require(d.premature()&&d.userPaused&&!d.isPlaying&&d.pauses==1,"early completion not latched");
        return d;
    }
    void userPlay() throws Exception {
        try{
            java.lang.reflect.Method m=Driver.class.getDeclaredMethod("playerResume",boolean.class);
            m.invoke(this,true);
        }catch(NoSuchMethodException old){playerResume();}
    }
    void automaticPlay() throws Exception {
        java.lang.reflect.Method m=Driver.class.getDeclaredMethod("playerResume");
        m.invoke(this);
    }
    void useQueue(){
        indexedDashSeekPlayer=ijkPlayer;
        indexedDashSeekQueue=new IndexedDashSeekQueue(ijkPlayer::seekTo,new IndexedDashSeekQueue.Timer(){
            public void schedule(Runnable r,long ms){}
            public void cancel(Runnable r){}
        },null);
    }
    public static void main(String[] args) throws Exception {
        Driver d=early();
        IjkMediaPlayer dead=d.ijkPlayer;
        d.complete(dead);
        d.require(!d.finishWatching&&d.pauses==1,"duplicate completion was not suppressed");
        d.require(!d.mayRepaint(true),"a latched completed decoder must not repaint by starting");
        d.automaticPlay();
        d.require(d.rebuilds==0&&dead.starts==0,"automatic resume must not restart a latched decoder");
        // Normal UI play path must choose rebuild before any replay seek or bare START.
        d.controlVideo();
        d.require(d.rebuilds==1&&d.rebuildTarget==119754&&dead.starts==0&&dead.seeks==0,"manual play must rebuild exact saved progress");
        d.controlVideo();d.require(d.rebuilds==1,"repeated play rebuilt the same retired source");

        for(long target:new long[]{0,125000,403900}){
            d=early();dead=d.ijkPlayer;d.pendingPausedSeekMs=target;d.video_now=(int)target;
            d.controlVideo();
            d.require(d.rebuilds==1&&d.rebuildTarget==target&&dead.starts==0&&dead.seeks==0,
                    "explicit paused seek must outrank the recovery or replay");
        }
        d=early();dead=d.ijkPlayer;d.userPlay();
        d.require(d.rebuilds==1&&d.rebuildTarget==119754&&dead.starts==0,"external/gesture play must recover too");
        // Real near-tail completion and legacy paths continue through the original finish assignment.
        d=new Driver();d.prime(403900);d.complete(d.ijkPlayer);d.require(d.finishWatching&&!d.premature(),"near-end completion changed");
        d=new Driver();d.videoDurationMs=0;d.prime(119754);d.complete(d.ijkPlayer);d.require(d.finishWatching&&!d.premature(),"unknown duration misclassified");
        d=new Driver();d.prime(119754);tick=2800;d.complete(d.ijkPlayer);d.require(d.finishWatching&&!d.premature(),"stale sample misclassified");tick=1300;
        d=new Driver();d.prime(119754);d.complete(new IjkMediaPlayer());d.require(!d.finishWatching&&!d.premature(),"foreign player completion affected active source");
        d=new Driver();d.prime(119754);d.indexedDashCore=new IndexedDashCore();d.complete(d.ijkPlayer);
        d.require(d.finishWatching&&!d.premature(),"old proxy sample reused by replacement");
        d=new Driver();d.prime(119754);d.submitNativeSeek(d.ijkPlayer,0);d.complete(d.ijkPlayer);
        d.require(d.finishWatching&&!d.premature(),"old progress used after explicit replay seek");
        d=new Driver();d.prime(119754);d.useQueue();d.indexedDashSeekQueue.request(404000);d.complete(d.ijkPlayer);
        d.require(d.finishWatching&&!d.premature(),"completion of terminal queued seek misclassified");
        d=new Driver();d.prime(119754);d.useQueue();d.indexedDashSeekQueue.request(404000);d.indexedDashSeekQueue.request(2000);
        d.complete(d.ijkPlayer);d.require(!d.finishWatching&&!d.premature()&&d.ijkPlayer.seek==2000&&d.ijkPlayer.starts==1,
                "newer queued seek lost precedence");
        d=new Driver();d.prime(119754);d.pausedRepaintPlayer=d.ijkPlayer;d.isPlaying=false;d.userPaused=true;
        d.complete(d.ijkPlayer);d.require(d.repaintFinishes==1&&!d.finishWatching&&!d.premature(),"repaint completion changed");
        d=new Driver();d.prime(119754);d.isPlaying=false;d.userPaused=true;d.complete(d.ijkPlayer);
        d.require(d.finishWatching&&!d.premature(),"paused user completion misclassified");
        d=new Driver();d.prime(119837);d.demand().missing(d.demand().generation(),true,43813562);
        d.complete(d.ijkPlayer);d.require(!d.finishWatching&&!d.premature()&&d.userPaused,"old missing-range path lost");
        d.userPlay();d.require(d.rebuilds==0&&d.ijkPlayer.seeks==1&&d.ijkPlayer.seek==119837&&d.ijkPlayer.starts==1,
                "existing Indexed missing-range seek path changed");
        d=new Driver();d.indexedDashCore=null;d.dashAudio=null;d.complete(d.ijkPlayer);
        d.require(d.finishWatching&&!d.userPaused,"MP4 completion changed before normal tail routing");
        d=new Driver();d.prime(119754);d.isLiveMode=true;d.complete(d.ijkPlayer);
        d.require(!d.finishWatching&&d.userPaused&&!d.premature(),"live completion changed");
        d=new Driver();d.prime(119754);d.isThirdPartyPlayback=true;d.complete(d.ijkPlayer);
        d.require(d.finishWatching&&!d.premature(),"non-Indexed scope escaped");
        System.out.println("Native completion host controls: actual branches; no real device playback claim.");
    }
}
"""
