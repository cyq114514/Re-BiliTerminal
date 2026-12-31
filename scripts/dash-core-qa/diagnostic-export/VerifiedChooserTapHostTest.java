package com.RobinNotBad.BiliClient.service.dashqa;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
public final class VerifiedChooserTapHostTest {
    private static int passed;
    static void equal(Object actual,Object wanted){if(!actual.equals(wanted))throw new AssertionError(actual+" != "+wanted);}
    static void reject(Runnable run,String expected){
        try{run.run();}catch(AssertionError|SecurityException failure){
            if(failure.getMessage()!=null&&failure.getMessage().contains(expected)){passed++;return;}throw failure;
        }
        throw new AssertionError("accepted "+expected);
    }
    public static void main(String[] args){
        List<Integer> sent=new ArrayList<>();
        VerifiedChooserTap.tap(()->true,a->{sent.add(a);return true;});
        equal(sent,Arrays.asList(0,1));passed++;
        sent.clear();reject(()->VerifiedChooserTap.tap(()->false,a->{sent.add(a);return true;}),"before DOWN");equal(sent,Collections.emptyList());
        sent.clear();reject(()->VerifiedChooserTap.tap(()->true,a->{sent.add(a);return false;}),"DOWN rejected");equal(sent,Arrays.asList(0));
        sent.clear();AtomicInteger reads=new AtomicInteger();
        reject(()->VerifiedChooserTap.tap(()->reads.getAndIncrement()==0,a->{sent.add(a);return true;}),"before UP");equal(sent,Arrays.asList(0));
        sent.clear();reject(()->VerifiedChooserTap.tap(()->true,a->{sent.add(a);return a!=1;}),"UP rejected");equal(sent,Arrays.asList(0,1,3));
        reads.set(0);sent.clear();
        reject(()->VerifiedChooserTap.tap(()->reads.getAndIncrement()<2,a->{sent.add(a);return a!=1;}),"UP rejected");equal(sent,Arrays.asList(0,1));
        sent.clear();reject(()->VerifiedChooserTap.tap(()->true,a->{sent.add(a);if(a==1)throw new SecurityException("denied");return true;}),"denied");equal(sent,Arrays.asList(0,1,3));
        System.out.println("PASS chooser touch host sequencing controls="+passed);
    }
}
