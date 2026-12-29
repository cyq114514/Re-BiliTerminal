package com.RobinNotBad.BiliClient.service.dash;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class IndexedDashSeekQueueTest {
    private static final class FakeTimer implements IndexedDashSeekQueue.Timer {
        final List<Runnable> scheduled=new ArrayList<>();
        int cancelled;
        @Override public void schedule(Runnable job,long ms){assertEquals(10_000L,ms);scheduled.add(job);}
        @Override public void cancel(Runnable job){cancelled++;}
    }
    @Test public void firstIsImmediateAndOnlyLatestPendingIsSubmittedAfterAck(){
        FakeTimer t=new FakeTimer();List<Long> out=new ArrayList<>();
        IndexedDashSeekQueue q=new IndexedDashSeekQueue(out::add,t,null);
        for(long p:new long[]{9000,1000,7500,1600,6000})q.request(p);
        assertEquals(Collections.singletonList(9000L),out);
        assertTrue(q.onNativeComplete());assertEquals(Arrays.asList(9000L,6000L),out);
        assertFalse(q.onNativeComplete());assertEquals(2,t.cancelled);
        q.close();
    }
    @Test public void lastRequestCanReturnToAlreadySubmittedTarget(){
        FakeTimer t=new FakeTimer();List<Long> out=new ArrayList<>();
        try(IndexedDashSeekQueue q=new IndexedDashSeekQueue(out::add,t,null)){
            q.request(400);q.request(900);q.request(400);
            assertFalse(q.onNativeComplete());
            assertEquals(Collections.singletonList(400L),out);
        }
    }
    @Test public void previousWatchdogCannotFlushNewGeneration(){
        FakeTimer t=new FakeTimer();List<Long> out=new ArrayList<>();
        try(IndexedDashSeekQueue q=new IndexedDashSeekQueue(out::add,t,null)){
            q.request(200);q.request(400);q.onNativeComplete();q.request(900);
            t.scheduled.get(0).run();
            assertEquals(Arrays.asList(200L,400L),out);
            assertTrue(q.onNativeComplete());assertEquals(Arrays.asList(200L,400L,900L),out);
        }
    }
    @Test public void lostAckTimesOutOnceAndLateAcksCannotDispatch(){
        FakeTimer t=new FakeTimer();List<Long> out=new ArrayList<>();List<String> notes=new ArrayList<>();
        try(IndexedDashSeekQueue q=new IndexedDashSeekQueue(out::add,t,(name,pos)->notes.add(name))){
            q.request(100);q.request(400);q.request(600);t.scheduled.get(0).run();
            assertEquals(Arrays.asList(100L,600L),out);
            q.request(800);t.scheduled.get(0).run();assertFalse(q.onNativeComplete());
            assertEquals(Arrays.asList(100L,600L,800L),out);
            assertEquals(1,Collections.frequency(notes,"queue_seek_timeout"));
            assertEquals(1,t.scheduled.size());
        }
    }
    @Test public void closingDropsTheLatestAndSilencesStaleCallbacks(){
        FakeTimer t=new FakeTimer();List<Long> out=new ArrayList<>();
        IndexedDashSeekQueue q=new IndexedDashSeekQueue(out::add,t,null);
        q.request(100);q.request(600);q.close();
        t.scheduled.get(0).run();assertFalse(q.onNativeComplete());q.request(700);
        assertEquals(Collections.singletonList(100L),out);assertEquals(1,t.cancelled);
    }
    @Test public void lateDispatchFailureDoesNotCrashHandlerOrBlockFurtherInput(){
        FakeTimer t=new FakeTimer();List<Long> sent=new ArrayList<>();List<String> notes=new ArrayList<>();
        try(IndexedDashSeekQueue q=new IndexedDashSeekQueue(ms->{if(ms==400)throw new IllegalStateException();sent.add(ms);},
                t,(name,pos)->notes.add(name))){
            q.request(200);q.request(400);assertFalse(q.onNativeComplete());q.request(700);
            assertEquals(Arrays.asList(200L,700L),sent);
            assertTrue(notes.contains("queue_seek_dispatch_failed"));
        }
    }
    @Test public void recoveryCannotStartUntilSeekIsActuallySentAndNeverReplacesPendingUserInput() {
        List<String> events=new ArrayList<>();
        FakeTimer t=new FakeTimer();
        IndexedDashSeekQueue q=new IndexedDashSeekQueue(p->events.add("seek"+p),t,null);
        Runnable resume=()->{
            if(q.submitRecovery(7750,()->events.add("reset"))) events.add("start");
        };
        q.request(10);q.request(20);
        resume.run();
        assertEquals(Collections.singletonList("seek10"),events);
        assertTrue(q.onNativeComplete());
        resume.run();
        assertEquals(Arrays.asList("seek10","seek20"),events);
        assertFalse(q.onNativeComplete());
        resume.run();
        assertEquals(Arrays.asList("seek10","seek20","reset","seek7750","start"),events);
        q.close();
        resume.run();
        assertEquals(5,events.size());
    }
    @Test public void rejectedRecoveryStaysPausedAndDoesNotBecomeAUserSeek() {
        DashReadFailure state=new DashReadFailure();
        state.missing(state.generation(),true,105);
        assertTrue(state.stopIfInterrupted(7750,12000,12000));
        try(IndexedDashSeekQueue q=new IndexedDashSeekQueue(ms->{throw new IllegalStateException();},
                new FakeTimer(),null)){
            int target=state.resumeTarget(0,12000,12000,-1,-1);
            try {
                q.submitRecovery(target,state::reset);
                fail("rejected seek returned");
            } catch(IllegalStateException rejected) {
                state.seekRejected(target);
            }
            assertFalse(q.isAwaitingNative());
            assertEquals(7750,state.resumeTarget(0,12000,12000,-1,-1));
            assertEquals(-1,state.resumeTarget(0,12000,12000,0,-1));
        }
    }
}
