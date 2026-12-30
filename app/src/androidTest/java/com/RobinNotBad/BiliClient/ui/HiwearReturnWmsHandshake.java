package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.os.IBinder;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import android.view.View;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileDescriptor;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Synthetic, one-use, post-failure host diagnostic handshake. No shell here. */
@androidx.annotation.RequiresApi(30)
final class HiwearReturnWmsHandshake implements HiwearReturnProbe.HostExchange {
    private static final String TAG="HiwearWmsDiag";
    private static final AtomicBoolean attempted=new AtomicBoolean();
    private final File active,ack,temp;
    private final String nonce;
    private volatile boolean sent,revoked;

    private HiwearReturnWmsHandshake(File dir,String nonce){
        this.nonce=nonce;
        active=new File(dir,".hiwear-wms-"+nonce+".active");
        ack=new File(dir,".hiwear-wms-"+nonce+".ack");
        temp=new File(dir,".hiwear-wms-"+nonce+".ack.tmp");
    }
    private static boolean allowed(String value){
        return "OLD_TITLE_NOT_LISTED".equals(value)||"OLD_TITLE_NO_SURFACE".equals(value)
                ||"OLD_TITLE_SURFACE_NOT_SHOWN".equals(value)||"OLD_TITLE_SURFACE_SHOWN_ABOVE".equals(value)
                ||"OLD_TITLE_SURFACE_SHOWN_BELOW".equals(value);
    }
    static void read(Instrumentation runner,UiAutomation ui,Activity host,View decor,IBinder token,
                     int current,int outgoing,Activity retired){
        String nonce=InstrumentationRegistry.getArguments().getString("hiwearReturnWmsNonce");
        if(nonce==null||!nonce.matches("[a-f0-9]{32}")||!attempted.compareAndSet(false,true))return;
        HiwearReturnWmsHandshake handshake=new HiwearReturnWmsHandshake(runner.getTargetContext().getFilesDir(),nonce);
        String result="UNKNOWN";
        try{
            String got=HiwearReturnProbe.readHost(ui,host,decor,token,current,outgoing,retired,handshake);
            if(allowed(got))result=got;
        }finally{
            // Revoke lease before the original test's ordinary failure capture
            // and teardown. Neither missing nor late ACK can accept the test.
            handshake.revoked=true;
            handshake.active.delete();
            handshake.ack.delete();
            handshake.temp.delete();
            if(handshake.sent)Log.i(TAG,"END "+nonce+" "+result);
        }
    }
    @Override public String observe(long deadline)throws Exception{
        if(revoked||SystemClock.uptimeMillis()>=deadline||Thread.currentThread().isInterrupted()
                ||ack.exists()||temp.exists()||!active.createNewFile())return "UNKNOWN";
        try{
            if(revoked||SystemClock.uptimeMillis()>=deadline||Thread.currentThread().isInterrupted())return "UNKNOWN";
            sent=true;
            Log.i(TAG,"BEGIN "+nonce);
            while(!revoked&&SystemClock.uptimeMillis()<deadline&&!Thread.currentThread().isInterrupted()){
                if(ack.exists()){
                    String data=readAck();
                    String prefix=nonce+" ";
                    if(!data.startsWith(prefix)||!data.endsWith("\n"))return "UNKNOWN";
                    String value=data.substring(prefix.length(),data.length()-1);
                    return allowed(value)?value:"UNKNOWN";
                }
                Thread.sleep(25);
            }
            return "UNKNOWN";
        }finally{active.delete();}
    }
    private String readAck()throws Exception{
        FileDescriptor fd=Os.open(ack.getAbsolutePath(),OsConstants.O_RDONLY|OsConstants.O_NONBLOCK
                |OsConstants.O_NOFOLLOW|OsConstants.O_CLOEXEC,0);
        try{
            android.system.StructStat st=Os.fstat(fd);
            if(!OsConstants.S_ISREG(st.st_mode)||st.st_size<=0||st.st_size>128)return "";
            byte[] data=new byte[129];int length=0;
            while(length<data.length){
                int n=Os.read(fd,data,length,data.length-length);
                if(n<=0)break;
                length+=n;
            }
            return length==st.st_size?new String(data,0,length,StandardCharsets.US_ASCII):"";
        }finally{Os.close(fd);}
    }
}
