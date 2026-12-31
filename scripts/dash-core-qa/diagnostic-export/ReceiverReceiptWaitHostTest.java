package com.RobinNotBad.BiliClient.service.dashqa;
import java.util.concurrent.atomic.AtomicInteger;
public final class ReceiverReceiptWaitHostTest {
    static final String A="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    static final String PASS="PASS bytes=123 sha256="+A+" readonly=true distinctUid=true\n";
    static final String HEADER="--------- beginning of main\n";
    static int passed;
    interface Step {void run()throws Exception;}
    static void reject(Step action,String expected)throws Exception{
        try{action.run();}catch(AssertionError failure){
            if(failure.getMessage()!=null&&failure.getMessage().contains(expected)){passed++;return;}throw failure;
        }
        throw new AssertionError("accepted "+expected);
    }
    static void require(boolean ok){if(!ok)throw new AssertionError("control failed");passed++;}
    public static void main(String[] args)throws Exception{
        ReceiverReceiptWait.requireEmpty(HEADER+"\n");passed++;
        reject(()->ReceiverReceiptWait.requireEmpty(PASS),"stale");
        require(ReceiverReceiptWait.matches(HEADER+PASS,123,A));
        require(!ReceiverReceiptWait.matches(HEADER,123,A));
        reject(()->ReceiverReceiptWait.matches(PASS+PASS,123,A),"ambiguous");
        reject(()->ReceiverReceiptWait.matches(PASS.replace("bytes=123","bytes=124"),123,A),"unexpected");
        reject(()->ReceiverReceiptWait.matches(PASS.replace("readonly=true","readonly=false"),123,A),"unexpected");
        reject(()->ReceiverReceiptWait.matches(PASS.replace("distinctUid=true","distinctUid=false"),123,A),"unexpected");
        reject(()->ReceiverReceiptWait.matches("FAIL stage=intent-read-permission\n",123,A),"intent-read-permission");
        reject(()->ReceiverReceiptWait.matches("FAIL stage=unknown private data\n",123,A),"unexpected");
        reject(()->ReceiverReceiptWait.matches(new String(new char[4097]),123,A),"oversize");
        reject(()->ReceiverReceiptWait.matches(PASS,123,"bad"),"invalid expected");
        long[] t={0};AtomicInteger calls=new AtomicInteger();
        ReceiverReceiptWait.await(ms->{if(ms>1500||ms<=0)throw new AssertionError("read budget");return calls.getAndIncrement()==0?HEADER:PASS;},
            ()->t[0],ms->t[0]+=ms,123,A);
        require(calls.get()==2&&t[0]==100);
        t[0]=0;calls.set(0);
        reject(()->ReceiverReceiptWait.await(ms->{calls.incrementAndGet();return HEADER;},()->t[0],ms->t[0]+=ms,123,A),"deadline");
        require(t[0]==8000&&calls.get()==80);
        t[0]=7900;
        reject(()->ReceiverReceiptWait.await(ms->{t[0]+=8000;return PASS;},()->t[0],ms->t[0]+=ms,123,A),"deadline");
        t[0]=0;calls.set(0);
        reject(()->ReceiverReceiptWait.await(ms->{calls.incrementAndGet();return "FAIL stage=intent-clip\n";},
                ()->t[0],ms->t[0]+=ms,123,A),"intent-clip");
        require(calls.get()==1&&t[0]==0);
        System.out.println("PASS receiver receipt wait host controls="+passed);
    }
}
