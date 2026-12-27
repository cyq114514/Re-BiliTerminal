package com.RobinNotBad.BiliClient.hiwear;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;

/** One active call per operation; cancellation never closes TLS on the UI thread. */
final class HiwearCallSlot {
    // This explicit feature has one production I/O worker, so cancellations are bounded.
    static final Executor CANCEL_IO=new ThreadPoolExecutor(0,1,20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4));
    private final Executor cancelIo;
    private Call call;
    private boolean cancelled;
    HiwearCallSlot(){this(CANCEL_IO);}
    HiwearCallSlot(Executor cancelIo){this.cancelIo=cancelIo;}
    synchronized boolean cancelled(){return cancelled;}
    synchronized void attach(Call next)throws IOException {
        if(cancelled || call!=null)throw new IOException("HiWear 请求已取消");
        call=next;
    }
    synchronized void done(Call finished){if(call==finished)call=null;}
    void cancel(){
        final Call running;
        synchronized(this){if(cancelled)return;cancelled=true;running=call;}
        // Never CallerRunsPolicy. If unavailable, the cancellation flag and deadline still apply.
        if(running!=null)try{cancelIo.execute(running::cancel);}catch(RejectedExecutionException ignored){}
    }
}
