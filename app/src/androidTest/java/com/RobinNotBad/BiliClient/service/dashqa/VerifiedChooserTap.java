package com.RobinNotBad.BiliClient.service.dashqa;

/** Test-only sequencing. Never send UP or cleanup input to an unverified window. */
final class VerifiedChooserTap {
    static final int DOWN=0, UP=1, CANCEL=3; // Android MotionEvent constants.
    interface Owner { boolean matches(); }
    interface Input { boolean inject(int action); }
    private static void check(boolean condition,String message){
        if(!condition)throw new AssertionError(message);
    }
    static void tap(Owner owner,Input input){
        check(owner.matches(),"chooser owner changed before DOWN");
        boolean down=false,up=false;
        try{
            down=input.inject(DOWN);
            check(down,"chooser DOWN rejected");
            check(owner.matches(),"chooser owner changed before UP");
            up=input.inject(UP);
            check(up,"chooser UP rejected");
        }finally{
            if(down&&!up){
                // Best effort cancel only in the exact same verified window/target.
                // Do not suppress or replace the original failure.
                try{if(owner.matches())input.inject(CANCEL);}
                catch(RuntimeException|AssertionError ignored){}
            }
        }
    }
}
