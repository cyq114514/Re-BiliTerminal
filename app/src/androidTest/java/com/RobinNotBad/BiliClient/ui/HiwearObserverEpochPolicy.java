package com.RobinNotBad.BiliClient.ui;

import java.util.Arrays;

/** Test observer configuration, never window ownership or input authorization. */
final class HiwearObserverEpochPolicy {
    static final class Config {
        final int flags,events,feedback,interactive,nonInteractive,capabilities;
        final long timeout;
        final String[] packages;
        Config(int flags,int events,int feedback,long timeout,int interactive,int nonInteractive,
               int capabilities,String[] packages){
            this.flags=flags;this.events=events;this.feedback=feedback;this.timeout=timeout;
            this.interactive=interactive;this.nonInteractive=nonInteractive;this.capabilities=capabilities;
            this.packages=packages==null?null:packages.clone();
        }
        Config flags(int value){return new Config(value,events,feedback,timeout,interactive,nonInteractive,capabilities,packages);}
        boolean same(Config b){
            return b!=null&&flags==b.flags&&events==b.events&&feedback==b.feedback&&timeout==b.timeout
                    &&interactive==b.interactive&&nonInteractive==b.nonInteractive
                    &&capabilities==b.capabilities&&Arrays.equals(packages,b.packages);
        }
    }
    interface Port {
        Config read();
        boolean valid();
        boolean staleSnapshot();
        boolean change(Config expected,Config desired);
    }
    private static void need(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}

    /** Exactly one configured observer epoch rotation, not a retry of an owner
     * or touch assertion. No mutation before exclusive ownership is proven. */
    static boolean rotate(Config off,Config on,int flag,Port port){
        if(off==null||on==null||Integer.bitCount(flag)!=1||(off.flags&flag)!=0
                ||!off.flags(off.flags|flag).same(on))return false;
        try{
            if(!port.valid()||!on.same(port.read())||!port.staleSnapshot()
                    ||!port.valid()||!on.same(port.read()))return false;
        }catch(RuntimeException|AssertionError unavailable){return false;}
        Throwable primary=null;
        boolean attempted=true;
        try{
            if(!port.change(on,off)){attempted=false;return false;}
            need(off.same(port.read())&&port.valid(),"return registry stop not verified");
            need(port.change(off,on)&&on.same(port.read())&&port.valid(),"return registry restore not verified");
            return true;
        }catch(RuntimeException|Error failure){primary=failure;throw failure;}
        finally{
            // Restore only this owned bit, never overwrite a changed unrelated
            // service configuration. A failed observation remains a test failure.
            try{
                if(attempted){
                    Config actual=port.read();
                    if(!on.same(actual)){
                        need(off.same(actual),"return registry configuration changed unexpectedly");
                        need(port.change(off,on)&&on.same(port.read()),"return registry cleanup not verified");
                    }
                }
            }catch(RuntimeException|Error cleanup){
                if(primary==null)throw cleanup;
                if(primary!=cleanup)primary.addSuppressed(cleanup);
            }
        }
    }
}
