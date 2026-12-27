package com.RobinNotBad.BiliClient.hiwear;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

/** Only constructed with a vetted private no_backup directory. Small, atomic, bounded, install-local.
 * UI mutations invalidate the in-memory generation immediately; filesystem work uses the app's I/O pool.
 * Successful explicit login/logout also calls flush from its worker before reporting completion.
 */
final class HiwearCredentialFile implements HiwearSessions.Store {
    private static final int LIMIT=128*1024;
    private final File dir, file;
    private final Object ioLock=new Object();
    private final Executor io;
    private String state;
    private boolean scheduled;
    private long version, durable;
    HiwearCredentialFile(File privateRoot,Executor io) {
        this.dir=privateRoot==null?null:new File(privateRoot,"hiwear");
        this.file=dir==null?null:new File(dir,"session-v1");
        this.io=io;
    }

    @Override public String read() {
        synchronized(this) { if(state!=null)return state; }
        synchronized(ioLock) {
            synchronized(this){if(state!=null)return state;}
            String loaded="";
            if(dir!=null) {
                File stale=new File(dir,".pending");if(stale.exists())stale.delete();
                if(file.isFile() && file.length()>LIMIT)file.delete();
            }
            if(file!=null && file.isFile() && file.length()<=LIMIT) {
                try(FileInputStream in=new FileInputStream(file);ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
                    byte[] block=new byte[4096];int n;
                    while((n=in.read(block))!=-1){if(bytes.size()+n>LIMIT)throw new IOException();bytes.write(block,0,n);}
                    loaded=new String(bytes.toByteArray(), StandardCharsets.UTF_8);
                } catch(IOException bad){loaded="";}
            }
            synchronized(this){if(state==null)state=loaded;return state;}
        }
    }

    @Override public void write(String next) {
        boolean post=false;
        synchronized(this){
            if(next.equals(state))return;
            state=next;version++;
            if(!scheduled){scheduled=true;post=true;}
        }
        if(post)io.execute(this::drain);
    }

    private void drain() {
        while(true) {
            final long before; synchronized(this){before=version;}
            boolean failed=false;
            try { flush(); } catch(IOException ignored){failed=true;}
            // Don't lose a newer write arriving between flush and clearing the queued-worker flag.
            synchronized(this) {
                if(durable==version || (failed && before==version)){scheduled=false;return;}
            }
        }
    }

    @Override public void flush() throws IOException {
        synchronized(ioLock){
            while(true) {
                final String next;final long v;
                synchronized(this){if(version==durable)return;next=state;v=version;}
                if(file==null) {
                    if(!next.isEmpty())throw new IOException("设备不支持保存登录状态");
                } else if(next.isEmpty()) {
                    File tmp=new File(dir,".pending");
                    if((file.exists() && !file.delete()) || (tmp.exists() && !tmp.delete()))throw new IOException("无法清除保存的登录状态");
                } else {
                    byte[] encoded=next.getBytes(StandardCharsets.UTF_8);
                    if(encoded.length>LIMIT || (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()))throw new IOException("无法保存登录状态");
                    File temp=new File(dir,".pending");
                    try {
                        try(FileOutputStream out=new FileOutputStream(temp)) {out.write(encoded);out.getFD().sync();}
                        synchronized(this){
                            if(version!=v)continue;
                            if(!temp.renameTo(file))throw new IOException("无法保存登录状态");
                        }
                    } finally {temp.delete();}
                }
                synchronized(this){durable=v;}
            }
        }
    }
}
