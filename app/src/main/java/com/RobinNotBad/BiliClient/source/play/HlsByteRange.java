package com.RobinNotBad.BiliClient.source.play;

import java.util.regex.*;
/** Only one absolute, bounded/open-ended byte interval (the form IJK uses). */
final class HlsByteRange {
    static final class Interval { final long start,end,total; Interval(long a,long b,long t){start=a;end=b;total=t;} }
    private static final Pattern REQUEST=Pattern.compile("bytes=([0-9]{1,19})-([0-9]{0,19})",Pattern.CASE_INSENSITIVE);
    private static final Pattern RESPONSE=Pattern.compile("bytes ([0-9]{1,19})-([0-9]{1,19})/([0-9]{1,19})",Pattern.CASE_INSENSITIVE);
    static Interval request(String value) {
        if(value==null) return null;
        Matcher m=REQUEST.matcher(value.trim());
        if(!m.matches()) return null;
        try {
            long a=Long.parseLong(m.group(1)), b=m.group(2).isEmpty()?-1:Long.parseLong(m.group(2));
            return b>=0 && b<a?null:new Interval(a,b,-1);
        } catch(NumberFormatException e){return null;}
    }
    static Interval response(String value,Interval wanted,long length) {
        if(wanted==null || value==null) return null;
        Matcher m=RESPONSE.matcher(value.trim());
        if(!m.matches()) return null;
        try {
            long a=Long.parseLong(m.group(1)),b=Long.parseLong(m.group(2)),t=Long.parseLong(m.group(3));
            if(t<=0 || a!=wanted.start || b<a || b>=t || (wanted.end>=0 && b!=Math.min(wanted.end,t-1))
                    || (length>=0 && length!=b-a+1)) return null;
            return new Interval(a,b,t);
        } catch(NumberFormatException e){return null;}
    }
}
