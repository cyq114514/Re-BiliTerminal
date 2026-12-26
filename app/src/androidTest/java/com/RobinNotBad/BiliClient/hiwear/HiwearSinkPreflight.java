package com.RobinNotBad.BiliClient.hiwear;

import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import com.RobinNotBad.BiliClient.ui.HiwearAccountVisualEvidence;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/** Independent bounded target-UID round trip before the actual SAF operation.
 * Only the separate androidTest APK's UUID cache leaf, never a real document. */
final class HiwearSinkPreflight {
    // BEGIN SINK COMPLETION GATE (host-tested exact source)
    private enum Stage { START, OPEN_WRITE, WRITE, CLOSE_WRITE, OPEN_READ, READ, CLOSE_READ, DELETE, COMPLETE }
    private static void require(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    static void awaitComplete(FutureTask<Void> task,AtomicReference<Stage> stage,long wait,TimeUnit unit)throws Exception{
        task.get(wait,unit);
        require(stage.get()==Stage.COMPLETE,"actual sink round-trip terminal");
    }
    // END SINK COMPLETION GATE
    static void verify(Instrumentation runner,HiwearAccountVisualEvidence visual)throws Exception {
        Context target=runner.getTargetContext(),test=runner.getContext();
        String testPackage=test.getPackageName(),authority=testPackage+".hiwearfixture";
        ProviderInfo provider=target.getPackageManager().resolveContentProvider(authority,0);
        require(provider!=null&&provider.enabled&&provider.exported&&authority.equals(provider.authority)
                &&testPackage.equals(provider.packageName)&&HiwearFixtureDocuments.class.getName().equals(provider.name)
                &&(testPackage+":hiwear_fixture_sink").equals(provider.processName)
                &&(provider.applicationInfo.flags&ApplicationInfo.FLAG_TEST_ONLY)!=0
                &&provider.applicationInfo.uid!=target.getApplicationInfo().uid
                &&android.os.Process.myUid()==target.getApplicationInfo().uid
                &&target.getPackageManager().checkSignatures(provider.applicationInfo.uid,android.os.Process.myUid())==PackageManager.SIGNATURE_MATCH,
                "actual separate synthetic sink provider identity/target UID");
        Uri probe=Uri.parse("content://"+authority+"/"+UUID.randomUUID());
        require(HiwearAccountActivity.safeDestination(target,probe),"actual distinct synthetic sink destination");
        AtomicReference<Stage> stage=new AtomicReference<>(Stage.START);
        byte[] sample={3,9,27};
        FutureTask<Void> task=new FutureTask<>(()->{
            boolean created=false;
            try{
                stage.set(Stage.OPEN_WRITE);
                try(OutputStream out=target.getContentResolver().openOutputStream(probe,"w")){
                    require(out!=null,"preflight writable stream");created=true;
                    stage.set(Stage.WRITE);out.write(sample);out.flush();stage.set(Stage.CLOSE_WRITE);
                }
                stage.set(Stage.OPEN_READ);
                try(InputStream in=target.getContentResolver().openInputStream(probe)){
                    require(in!=null,"preflight readable stream");stage.set(Stage.READ);
                    for(byte expected:sample)require(in.read()==(expected&255),"preflight exact synthetic bytes");
                    require(in.read()==-1,"preflight exact EOF");stage.set(Stage.CLOSE_READ);
                }
                stage.set(Stage.DELETE);
                require(target.getContentResolver().delete(probe,null,null)==1,"preflight owned leaf removed");
                created=false;stage.set(Stage.COMPLETE);return null;
            }finally{
                if(created)try{target.getContentResolver().delete(probe,null,null);}catch(RuntimeException ignored){}
            }
        });
        Thread lane=new Thread(task,"hiwear-sink-preflight");lane.setDaemon(true);lane.start();
        try{
            awaitComplete(task,stage,12,TimeUnit.SECONDS);
            visual.exportDiagnostic("sink preflight COMPLETE targetUid="+android.os.Process.myUid()+
                    " providerUid="+provider.applicationInfo.uid+" distinctProcess=true");
        }catch(Throwable failed){
            visual.exportDiagnostic("sink preflight failed stage="+stage.get().name()+" kind="+
                    failed.getClass().getSimpleName()+" workerCause="+
                    (failed.getCause()==null?"none":failed.getCause().getClass().getSimpleName())+" workerAlive="+lane.isAlive());
            if(failed instanceof TimeoutException||failed instanceof InterruptedException)task.cancel(true);
            if(failed instanceof Exception)throw (Exception)failed;
            if(failed instanceof Error)throw (Error)failed;
            throw new AssertionError(failed);
        }
    }
}
