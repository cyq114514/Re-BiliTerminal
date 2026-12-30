package com.RobinNotBad.BiliClient.service.dash;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;

/** Optional, session-local, bounded startup/seek prefetch. A flight is readable incrementally:
 * consumers wait only for the next byte on an already running upstream GET, not for its whole body.
 * All transport checks (TLS, redirect, identity, byte extent) belong to IndexedTransport.
 */
final class ParallelPrefetch implements Closeable {
    static final int BLOCK = 16 * 1024;
    private final IndexedTransport transport;
    private final Lane v,a;
    private final ExecutorService cancels=Executors.newSingleThreadExecutor();
    private boolean closed;
    private long generation;
    static final class Flight {
        final long generation,first,last;
        final IndexedTransport.Scope scope=new IndexedTransport.Scope();
        boolean running,finished,obsolete,retiring;
        int valid,readers;
        String strong;
        long total;
        Flight(long g,long first,long last){generation=g;this.first=first;this.last=last;}
    }
    /** Slab belongs to the lane, not individual flights. Readers and writers copy under the lane
     * lock and never retain a slab pointer across generations. Rapid dragging cannot grow memory. */
    final class Lane {
        final boolean video;
        final IndexedTransport.Track track;
        final int budget;
        final Semaphore permit=new Semaphore(1,true);
        final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<Runnable>(1),new ThreadPoolExecutor.DiscardOldestPolicy());
        byte[] slab;
        Flight current,replacement;
        // Track the normalized hint independently of the flight: demand may take
        // over a queued range, but another hint in that range must not fetch it again.
        long plannedFirst=-1,plannedLast=-1;
        boolean foregroundOnly;
        int demands;
        Lane(IndexedTransport.Track t,int budget){track=t;video=t.video;this.budget=budget;}
        synchronized void invalidate() { invalidate(false); }
        // Called under the lane lock. Only the background acceptor may cancel inline on teardown.
        private void invalidate(boolean onListenerExit) {
            Flight f=current;
            if(f!=null) {
                f.obsolete=true;current=null;
                Call c=f.scope.invalidate();
                // close()/seekTarget() can run on the main thread. No socket/response operation there.
                if(c!=null) {
                    if(onListenerExit) f.scope.cancelIfBound(c);
                    else cancels.execute(() -> f.scope.cancelIfBound(c));
                }
                event("prefetch_cancel",f,f.first,f.last,f.valid);
            }
            notifyAll();
        }
        synchronized void stop(boolean onListenerExit) {
            try { invalidate(onListenerExit); }
            finally { notifyAll(); worker.shutdownNow(); }
        }
        synchronized void suppress() {
            plannedFirst=plannedLast=-1;
            replacement=null;
            if(current!=null && current.readers!=0){current.retiring=true;return;}
            invalidate();
            if(foregroundOnly)slab=null;
        }
        synchronized void retireForInteractiveSeek(){
            foregroundOnly=true;suppress();
        }
        void plan(DashIndex.Sidx s,long targetMs,long gen) {
            int n=partAt(s,targetMs);
            if(n<0){suppress();return;}
            DashIndex.Part part=s.segments.get(n);
            long first=part.range.first,last=part.range.last;
            // Read the first ~2 s of a long reference; never assume a byte offset is a keyframe.
            // FFmpeg still consumes the entire indexed resource: any remainder is fetched on demand.
            long size=part.range.length();
            long goal=Math.max(BLOCK,(long)Math.ceil(size*Math.min(1d,2d*s.timescale/part.duration)));
            long take=Math.min(size,Math.min((long)budget,goal));
            long end=first+take-1;
            // For short contiguous segments, reuse a single real GET, like the baseline tail cache.
            long ticks=part.duration;
            for(int i=n+1;end==last && i<s.segments.size() && i<=n+3 && ticks<s.timescale*2;i++) {
                DashIndex.Part next=s.segments.get(i);
                if(next.range.first!=end+1 || next.range.last-first>=budget)break;
                if((ticks+next.duration)>3*s.timescale)break;
                end=last=next.range.last;ticks+=next.duration;
            }
            synchronized(this) {
                if(foregroundOnly || (plannedFirst==first && plannedLast==end))return;
                plannedFirst=first;plannedLast=end;
                Flight old=current;
                Flight f=new Flight(gen,first,end);
                event("prefetch_plan",f,first,end,targetMs);
                if(old!=null && old.readers!=0){
                    // IJK can still be inside av_read_frame when seekTo is queued. A real
                    // client already consuming a virtual file must never be truncated by a
                    // newer seek hint. Keep one latest replacement; it has no byte allocation.
                    old.retiring=true;replacement=f;return;
                }
                replacement=null;
                invalidate();current=f;scheduleIfIdle(f);
            }
        }
        // Called while holding lane lock. Foreground demand always gets first use of the permit.
        private void scheduleIfIdle(Flight f){
            if(f!=null && demands==0 && !f.running && !f.finished && !f.obsolete)
                worker.execute(() -> fill(f));
        }
        void fill(Flight f) {
            synchronized(this){
                if(current!=f || f.obsolete)return;
                if(demands!=0 || !permit.tryAcquire()){f.finished=true;notifyAll();return;}
                f.running=true;
            }
            long at=System.nanoTime();
            event("prefetch_start",f,f.first,f.last,0);
            try(IndexedTransport.Reply r=transport.open(track,f.first,f.last,f.scope)) {
                if(r.first!=f.first || r.last!=f.last)throw new IOException("incomplete prefetch extent");
                synchronized(this){
                    if(f.obsolete)return;
                    f.strong=IndexedTransport.strong(r.response.header("ETag"));f.total=r.total;
                }
                event("prefetch_origin",f,r.id,r.first,r.last);
                InputStream in=r.response.body().byteStream();
                byte[] tmp=new byte[BLOCK];
                while(true) {
                    int remain;
                    synchronized(this) {
                        if(current!=f || f.obsolete)return;
                        remain=(int)(f.last-f.first+1-f.valid);
                    }
                    if(remain==0)break;
                    int count=in.read(tmp,0,Math.min(tmp.length,remain));
                    if(count<=0)throw new IOException("short prefetch");
                    synchronized(this) {
                        if(current!=f || f.obsolete)return;
                        if(slab==null)slab=new byte[budget];
                        System.arraycopy(tmp,0,slab,f.valid,count);
                        f.valid+=count;notifyAll();
                    }
                }
            } catch(IOException failure) {
                // Verified bytes already published remain usable. Demand may reopen the exact tail.
            } finally {
                synchronized(this) {
                    f.finished=true;f.running=false;
                    Call ended=f.scope.invalidate();if(ended!=null)f.scope.clear(ended);
                    permit.release();notifyAll();
                }
                event("prefetch_finish",f,f.first,f.valid,IndexedTransport.ms(at));
            }
        }
        synchronized Flight match(long first,long last) {
            Flight f=current;
            if(f==null || f.retiring || first<f.first || first>f.last || last<first)return null;
            if(!f.running && (f.valid==0 || first>=f.first+f.valid)){
                // Demand can start immediately. Withdraw a matching queued task under
                // this lock so it cannot open a redundant GET before enterDemand().
                if(!f.finished)invalidate();
                return null;
            }
            // A new demand for an as-yet unread successor must not queue behind an idle speculative
            // tail. No bytes of this new slice are available. The caller cancels the old GET and
            // reuses the lane for demand; completed/published bytes still take the normal hit path.
            if(first>f.first && first>=f.first+f.valid && f.readers==0){
                event("prefetch_takeover",f,first,last,f.valid);
                invalidate();return null;
            }
            f.readers++;return f;
        }
        // A failed splice must not feed the same prefix to the next decoder request.
        // Existing readers own their bytes until release, including across a new plan.
        synchronized void discardFailed(Flight f) {
            if (current!=f) return;
            if (f.readers!=0) f.retiring=true;
            else invalidate();
        }
        synchronized void releaseReader(Flight f){
            f.readers--;
            if(current!=f || f.readers!=0)return;
            if(f.retiring){
                Flight next=replacement;replacement=null;
                invalidate();current=next;
                if(foregroundOnly)slab=null;
                else scheduleIfIdle(next);
            }else if(demands>0 && !f.finished)invalidate();
        }
        // -1 means normal fallback at the exact first unread byte. Session close still interrupts.
        synchronized int copy(Flight f,long pos,byte[] dst,int max) throws IOException {
            while(true){
                if(current!=f || f.obsolete)throw new IOException("superseded playback target");
                int i=(int)(pos-f.first);
                if(i>=0 && i<f.valid) {
                    int n=Math.min(max,f.valid-i);System.arraycopy(slab,i,dst,0,n);return n;
                }
                if(f.finished || !f.running)return -1;
                try { wait(); } catch(InterruptedException ie){Thread.currentThread().interrupt();throw new IOException("interrupted");}
            }
        }
        synchronized boolean containsPlannedBytes(DashIndex.Range r){
            return current!=null && !current.obsolete && current.first<=r.last && current.last>=r.first;
        }
        void enterDemand() throws IOException {
            synchronized(this){demands++;if(current!=null && current.readers==0 && !current.finished)invalidate();}
            try {permit.acquire();}
            catch(InterruptedException ie){synchronized(this){demands--;}Thread.currentThread().interrupt();throw new IOException("closed");}
        }
        synchronized void leaveDemand(){
            permit.release();demands--;
            scheduleIfIdle(current);
        }
        void event(String name,Flight f,long x,long y,long z){
            // Negative ids are scheduler generations, strictly separate from transport request ids.
            transport.event(name,video,-f.generation,x,y,z);
        }
    }
    ParallelPrefetch(IndexedTransport t,IndexedTransport.Track video,IndexedTransport.Track audio,long heap) {
        transport=t;boolean small=heap<=64L*1024*1024;
        v=new Lane(video,small?512*1024:2*1024*1024);
        a=new Lane(audio,small?128*1024:512*1024);
    }
    static int partAt(DashIndex.Sidx s,long positionMs) {
        if(s==null || positionMs<0)return -1;
        // Compare V/A in presentation time, never by assuming equal audio/video segment ordinals.
        double target=positionMs*(double)s.timescale/1000d;
        long stamp=s.earliest;
        for(int n=0;n<s.segments.size();n++){
            stamp+=s.segments.get(n).duration;
            if(target<stamp)return n;
        }
        return -1;
    }
    synchronized void plan(DashIndex.Sidx video,DashIndex.Sidx audio,long ms){
        if(closed)return;long g=++generation;v.plan(video,ms,g);a.plan(audio,ms,g);
    }
    synchronized void retireForInteractiveSeek(long position){
        if(closed)return;
        long g=++generation;v.retireForInteractiveSeek();a.retireForInteractiveSeek();
        transport.event("prefetch_interactive_fallback",false,-g,position,0,0);
    }
    Lane lane(boolean video){return video?v:a;}
    synchronized void cancelAsync(Call c){if(c!=null && !closed)cancels.execute(c::cancel);}
    @Override public void close(){ close(false); }
    // A canceled transport call can remain scope-bound until its reader unwinds. Do not start
    // another executor thread on the already-background listener to cancel that call again.
    void closeOnListenerExit(){ close(true); }
    private synchronized void close(boolean onListenerExit){
        if(closed)return;closed=true;
        try { v.stop(onListenerExit); }
        finally {
            try { a.stop(onListenerExit); }
            finally { cancels.shutdown(); }
        }
    }
}
