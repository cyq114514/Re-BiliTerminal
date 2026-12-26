package com.RobinNotBad.BiliClient.hiwear;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.util.concurrent.*;
import okhttp3.OkHttpClient;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;

/** Explicit account/attachment entry only. No startup hook, system backup domain, storage permission
 * or Bilibili SharedPreferences. A caller should create this on its I/O worker on first open. */
public final class HiwearPrivateStore {
    private static HiwearSessions shared;
    private static OkHttpClient transport;
    // An explicit screen only. One network worker with bounded queued work, no permanent thread.
    private static final Executor NETWORK=new ThreadPoolExecutor(0,1,20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4));
    private HiwearPrivateStore() {}

    public static synchronized HiwearForeground foreground(Context ctx) {
        Context app=ctx.getApplicationContext();
        if(shared==null) {
            File root=privateRoot(app);
            shared=new HiwearSessions(new HiwearCredentialFile(root,r->CenterThreadPool.run(r)));
        }
        Handler main=new Handler(Looper.getMainLooper());
        // Existing API <=22 compatibility helper uses system trust, not the Bili client/cookies.
        // It throws instead of falling back to trust-all; the opening UI must surface a neutral error.
        if(transport==null) {
            OkHttpClient.Builder builder=new OkHttpClient.Builder();
            if(Build.VERSION.SDK_INT<=22)NetWorkUtil.setOkHttpSsl(builder);
            transport=builder.build();
        }
        return new HiwearForeground(shared,new HiwearAccountClient(transport),new HiwearAttachmentTransfer(transport),new HiwearAttachmentCatalog(transport),
                new File(app.getFilesDir(),"HiWearDownloads"),NETWORK,main::post);
    }
    static File privateRoot(Context app) {
        return Build.VERSION.SDK_INT>=21 ? Api21.root(app) : new File(app.getApplicationInfo().dataDir,"no_backup");
    }
    @android.annotation.TargetApi(21)
    private static final class Api21 {
        static File root(Context app) { return app.getNoBackupFilesDir(); }
    }
}
