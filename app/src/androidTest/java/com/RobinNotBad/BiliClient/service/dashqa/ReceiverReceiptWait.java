package com.RobinNotBad.BiliClient.service.dashqa;

/** Pure receipt validation and deadline control. No URI or report access. */
final class ReceiverReceiptWait {
    static final int MAX_LOG=4096;
    static final long WAIT_MS=8000;
    interface Source { String read(long timeoutMs)throws Exception; }
    interface Clock { long now(); }
    interface Sleeper { void sleep(long ms); }
    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    private static String line(String text){
        check(text!=null&&text.length()<=MAX_LOG,"receiver log missing/oversize");
        String result=null;
        for(String item:text.split("\\r?\\n",-1)){
            if(item.isEmpty()||item.matches("--------- beginning of (main|system|crash|events|radio|kernel)"))continue;
            check(result==null,"ambiguous receiver receipt");
            result=item;
        }
        return result;
    }
    static void requireEmpty(String raw){
        check(line(raw)==null,"stale receiver receipt before chooser input");
    }
    static boolean matches(String raw,int size,String sha){
        check(size>0&&size<=256*1024&&sha!=null&&sha.matches("[0-9a-f]{64}"),"invalid expected receiver receipt");
        String result=line(raw);
        if(result==null)return false;
        if(result.matches("FAIL stage=(fixture-hardware|fixture-uid|intent-action-type|intent-stream|intent-scheme-authority|intent-snapshot-path|intent-clip|intent-read-flag|intent-forbidden-flags|intent-read-permission|intent-write-permission|read-open|read-bounds|read-utf8|read-header|read-hash|worker)"))
            throw new AssertionError("receiver failed at "+result.substring("FAIL stage=".length()));
        check(result.equals("PASS bytes="+size+" sha256="+sha+" readonly=true distinctUid=true"),
                "unexpected/mismatched receiver receipt");
        return true;
    }
    static void await(Source source,Clock clock,Sleeper sleeper,int size,String sha)throws Exception{
        long deadline=clock.now()+WAIT_MS;
        for(;;){
            long remaining=deadline-clock.now();
            check(remaining>0,"receiver receipt deadline");
            String raw=source.read(Math.min(remaining,1500));
            check(clock.now()<deadline,"receiver receipt deadline");
            if(matches(raw,size,sha))return;
            remaining=deadline-clock.now();
            check(remaining>0,"receiver receipt deadline");
            sleeper.sleep(Math.min(remaining,100));
        }
    }
}
