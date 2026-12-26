package com.RobinNotBad.BiliClient.hiwear;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Local completed-file history only; never lists credentials, staging files or arbitrary paths. */
final class HiwearDownloadFiles {
    static List<File> history(File directory)throws IOException {
        File root=directory.getCanonicalFile();
        File[] items=root.listFiles();
        if(items==null)return Collections.emptyList();
        List<File> out=new ArrayList<>();
        for(File f:items)if(completed(root,f))out.add(f);
        Collections.sort(out,(a,b)->{int time=Long.compare(b.lastModified(),a.lastModified());return time==0?a.getName().compareTo(b.getName()):time;});
        return out.size()>100?new ArrayList<>(out.subList(0,100)):out;
    }
    static boolean completed(File directory,File file)throws IOException {
        if(file==null)return false;
        File root=directory.getCanonicalFile(), target=file.getCanonicalFile();
        String name=file.getName();
        return root.equals(target.getParentFile()) && target.equals(new File(root,name)) &&
                !name.startsWith(".") && !name.endsWith(".part") &&
                target.isFile() && target.length()>0 && target.length()<=HiwearAttachmentTransfer.MAX_BYTES;
    }
    // URI authority alone does not identify an app. The Android caller supplies a fresh
    // resolution; reject ambiguous encoding and authorities belonging to our package/UID.
    static boolean unqualified(String encoded,String decoded){
        return encoded!=null && encoded.equals(decoded) && encoded.length()<=320 &&
                encoded.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*");
    }
    static boolean externalOwner(String authority,String declared,String owner,String ownerApp,int ownerUid,String self,int selfUid){
        return ownerUid>=0 && selfUid>=0 && self!=null && !self.isEmpty() && owner!=null && !owner.isEmpty() &&
                owner.equals(ownerApp) && !owner.equals(self) && ownerUid!=selfUid && declared!=null &&
                java.util.Arrays.asList(declared.split(";")).contains(authority);
    }
    interface Stop {boolean cancelled();}
    interface Destination {OutputStream open()throws IOException;}
    /** A provider may acknowledge writes/flush yet fail on close/commit. Only successful
     * closure and a still-live owner are a confirmed export; never delete the chosen target
     * or source on an unconfirmed write (the destination may contain partial bytes). */
    static boolean export(File directory,File file,Destination target,Stop stop) {
        try {
            if(stop.cancelled() || !completed(directory,file))return false;
            try(OutputStream out=target.open()) {
                if(out==null)return false;
                copy(directory,file,out,stop);
            }
            return !stop.cancelled();
        }catch(IOException | RuntimeException failed){return false;}
    }
    static void copy(File directory,File file,OutputStream dest,Stop stop)throws IOException {
        if(stop.cancelled() || !completed(directory,file))throw new IOException("本地附件不可用");
        long size=file.length(),seen=0;
        try(FileInputStream in=new FileInputStream(file)){
            byte[] buf=new byte[8192];int read;
            while((read=in.read(buf))!=-1) {
                if(stop.cancelled() || (seen+=read)>size)throw new IOException("另存为已停止");
                dest.write(buf,0,read);
            }
            if(stop.cancelled() || seen!=size)throw new IOException("另存为未完成");
            dest.flush();
        }
    }
}
