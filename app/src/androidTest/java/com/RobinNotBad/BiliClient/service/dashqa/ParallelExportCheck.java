package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.*;
import android.net.Uri;
import android.os.SystemClock;
import java.io.*;
import java.lang.reflect.Method;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Isolated API28 synthetic run only. Observe the real export Activity's chooser without
 * launching another app or sending the file. All transferred bytes must match the journal. */
final class ParallelExportCheck {
    final Instrumentation inst; final Context ctx; final Object trace; final Method network, player;
    ParallelExportCheck(Instrumentation i)throws Exception {
        inst=i;ctx=i.getTargetContext();
        if(!ctx.getPackageName().endsWith(".re.dashparallel") || android.os.Build.VERSION.SDK_INT!=28)throw new AssertionError("exportEnvironment");
        Class<?> t=ctx.getClassLoader().loadClass("com.RobinNotBad.BiliClient.util.DashCoreTrace");
        trace=t.getConstructor(Context.class).newInstance(ctx);network=t.getMethod("network",String.class,boolean.class,long.class,long.class,long.class,long.class);
        player=t.getMethod("player",String.class,long.class,long.class,long.class);
    }
    void event(Object[] args)throws Exception {network.invoke(trace,args);}
    void finish(long first,long afterSeek)throws Exception {
        player.invoke(trace,"fixture_rendered",first,afterSeek,0L);
        File journal=new File(new File(ctx.getFilesDir(),"terminal"),"dash-core.txt");
        byte[] file=null; long end=SystemClock.elapsedRealtime()+5000;
        while(SystemClock.elapsedRealtime()<end){
            if(journal.isFile())try(FileInputStream f=new FileInputStream(journal)){
                byte[] b=read(f);String s=new String(b,"UTF-8");
                if(s.contains(",fixture_rendered,-,")&&s.contains(",prefetch_plan,")&&s.contains(",manifest_indexed,")){file=b;break;}
            }
            SystemClock.sleep(80);
        }
        if(file==null)throw new AssertionError("exportJournalNoPlaybackTimeline");
        // Positive content allowlist, not a blacklist of possible credential names.
        String report=new String(file,"UTF-8");
        for(String row:report.split("\n")) if(!(row.equals("Re DASH playback report v1")||row.matches("=== session [a-f0-9-]{36} ===")||
                row.equals("elapsed_ms,event,track,request,a,b,c")||row.matches("dropped=[0-9]+")||row.matches("[0-9]+,[a-z0-9_]+,[-av],-?[0-9]+,-?[0-9]+,-?[0-9]+,-?[0-9]+")||row.isEmpty()))
            throw new AssertionError("exportUnexpectedField");
        final CountDownLatch found=new CountDownLatch(1);
        final AtomicReference<Intent> captured=new AtomicReference<>();
        Instrumentation.ActivityMonitor monitor=new Instrumentation.ActivityMonitor(){
            @Override public Instrumentation.ActivityResult onStartActivity(Intent in){
                if(in!=null && Intent.ACTION_CHOOSER.equals(in.getAction())){
                    captured.set(new Intent(in));found.countDown();return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null);
                }return null;
            }
        };
        inst.addMonitor(monitor);
        try{
            ctx.startActivity(new Intent().setClassName(ctx,"com.RobinNotBad.BiliClient.activity.settings.DashCoreExportActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            if(!found.await(7,TimeUnit.SECONDS))throw new AssertionError("exportNoChooser");
        }finally{inst.removeMonitor(monitor);}
        Intent share=captured.get().getParcelableExtra(Intent.EXTRA_INTENT);
        if(share==null||!Intent.ACTION_SEND.equals(share.getAction())||!"text/plain".equals(share.getType()))throw new AssertionError("exportSendIntent");
        int f=share.getFlags();
        if((f&Intent.FLAG_GRANT_READ_URI_PERMISSION)==0||(f&Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=0)throw new AssertionError("exportFilePermissions");
        Uri u=share.getParcelableExtra(Intent.EXTRA_STREAM);ClipData clips=share.getClipData();
        if(u==null||!"content".equals(u.getScheme())||!(ctx.getPackageName()+".FileProvider").equals(u.getAuthority())||clips==null||
           clips.getItemCount()!=1||!u.equals(clips.getItemAt(0).getUri()))throw new AssertionError("exportUri");
        byte[] delivered=null;
        for(int attempt=0;attempt<5;attempt++){
            byte[] current;
            try(InputStream in=ctx.getContentResolver().openInputStream(u)){current=read(in);}
            try(InputStream in=new FileInputStream(journal)){
                if(java.util.Arrays.equals(current,read(in))){delivered=current;break;}
            }
        }
        if(delivered==null)throw new AssertionError("exportFileMismatch");
        String actual=new String(delivered,"UTF-8");
        if(!actual.contains(",fixture_rendered,-,")||!actual.contains(",prefetch_plan,")||!actual.contains(",manifest_indexed,"))throw new AssertionError("exportMissingTimeline");
        for(String row:actual.split("\n"))if(!(row.equals("Re DASH playback report v1")||row.matches("=== session [a-f0-9-]{36} ===")||
                row.equals("elapsed_ms,event,track,request,a,b,c")||row.matches("dropped=[0-9]+")||row.matches("[0-9]+,[a-z0-9_]+,[-av],-?[0-9]+,-?[0-9]+,-?[0-9]+,-?[0-9]+")||row.isEmpty()))throw new AssertionError("exportUnexpectedSharedField");
        File dir=ctx.getExternalFilesDir("dash-qa");if(dir==null||(!dir.isDirectory()&&!dir.mkdirs()))throw new IOException("exportSampleDir");
        try(OutputStream out=new FileOutputStream(new File(dir,"synthetic-dash-core.txt"))){out.write(delivered);}
    }
    private static byte[] read(InputStream in)throws IOException{
        if(in==null)throw new EOFException("noInput");ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] chunk=new byte[1024];int n;
        while((n=in.read(chunk))!=-1){if(b.size()+n>256*1024)throw new IOException("exportSizeCap");b.write(chunk,0,n);}return b.toByteArray();
    }
}
