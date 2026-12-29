package com.RobinNotBad.BiliClient.service.dash;

/**
 * Opt-in experiment only: IJK can clear a newer seek_req while the read thread finishes an
 * older, blocking seek. Keep at most one submitted seek and replace its unsubmitted successor.
 * The completion notification permits another command; it is not evidence of a rendered frame.
 */
public final class IndexedDashSeekQueue implements java.io.Closeable {
    public interface Target { void seek(long positionMs); }
    public interface Timer {
        void schedule(Runnable callback,long delayMs);
        void cancel(Runnable callback);
    }
    public interface Listener { void onEvent(String event,long positionMs); }

    private static final long ACK_LIMIT_MS=10_000L;
    private static final long NONE=-1;
    private final Target target;
    private final Timer timer;
    private final Listener diagnostics;
    private long active=NONE,pending=NONE,epoch;
    private Runnable alarm;
    private boolean closed,degraded;

    public IndexedDashSeekQueue(Target t,Timer clock,Listener trace) {
        if(t==null || clock==null)throw new IllegalArgumentException("seek target and timer required");
        target=t;timer=clock;diagnostics=trace;
    }
    public synchronized void request(long positionMs){
        if(closed)return;
        long destination=Math.max(0,positionMs);
        if(degraded){
            send(destination);
        }else if(active==NONE){
            start(destination);
        }else{
            pending=destination;event("queue_waiting_latest",destination);
        }
    }
    /** Never queue an automatic recovery behind a user seek and then start at zero. */
    public synchronized boolean submitRecovery(long positionMs, Runnable beforeSeek) {
        if (closed || isAwaitingNative()) return false;
        beforeSeek.run();
        request(positionMs);
        return true;
    }
    public synchronized boolean isAwaitingNative(){return !closed && !degraded && active!=NONE;}

    /** True only when a newer queued target was actually submitted. */
    public synchronized boolean onNativeComplete(){
        if(closed || degraded || active==NONE)return false;
        long previous=active, next=pending;active=NONE;pending=NONE;
        disarm();
        if(next==NONE || next==previous)return false;
        try{start(next);return true;}
        catch(RuntimeException gone){event("queue_seek_dispatch_failed",next);return false;}
    }
    private void start(long destination){
        final long token=++epoch;
        active=destination;
        alarm=() -> timeout(token);
        timer.schedule(alarm,ACK_LIMIT_MS);
        try{send(destination);}
        catch(RuntimeException | Error broken){active=NONE;pending=NONE;disarm();throw broken;}
    }
    private void send(long destination){event("queue_seek_sent",destination);target.seek(destination);}
    private synchronized void timeout(long token){
        if(token!=epoch || closed || degraded || active==NONE)return;
        long previous=active,next=pending;
        active=NONE;pending=NONE;degraded=true;disarm();
        event("queue_seek_timeout",next==NONE?previous:next);
        // No repeated retries, no assumption that a late callback belongs to a newer seek.
        // Keep controls responsive on a dead/stuck decoder by returning to its old behavior.
        if(next!=NONE && next!=previous)try{send(next);}
        catch(RuntimeException gone){event("queue_seek_dispatch_failed",next);}
    }
    private void event(String name,long position){
        if(diagnostics!=null)try{diagnostics.onEvent(name,position);}catch(RuntimeException ignored){}
    }
    private void disarm(){if(alarm!=null){timer.cancel(alarm);alarm=null;}}
    @Override public synchronized void close(){
        closed=true;++epoch;active=NONE;pending=NONE;disarm();
    }
}
