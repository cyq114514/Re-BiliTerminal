package com.RobinNotBad.BiliClient.hiwear;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** UI-thread methods. A live owner accepts an HTTP login result before any durable write.
 * UI must detach on cancellation, owner replacement or destruction. All network I/O stays off UI. */
public final class HiwearForeground {
    public interface Result {
        void done(boolean success,String message,List<String> providers,File privateFile);
    }
    interface Attachments {void done(List<HiwearAttachmentCatalog.Attachment> items,String message);}
    interface History {void done(List<File> files);}
    public interface Progress {void update(long bytes,long total);}
    private final HiwearSessions sessions;
    private final HiwearAttachmentCatalog catalog;
    private final HiwearAccountClient api;
    private final HiwearAttachmentTransfer downloads;
    private final File privateDir;
    private final Executor io,main;
    private long generation;
    private Result observer;
    private HiwearSessions.Handle attempting;
    private HiwearAttachmentTransfer.Job transfer;
    private HiwearCallSlot request;
    private boolean waitingCode;
    private Attachments listing;
    private Progress progress;
    private History history;
    private long historyGeneration;

    HiwearForeground(HiwearSessions sessions,HiwearAccountClient api,HiwearAttachmentTransfer downloads,
                     File privateDir,Executor io,Executor main) {
        this(sessions,api,downloads,null,privateDir,io,main);
    }
    HiwearForeground(HiwearSessions sessions,HiwearAccountClient api,HiwearAttachmentTransfer downloads,
                     HiwearAttachmentCatalog catalog,File privateDir,Executor io,Executor main) {
        this.sessions=sessions;this.api=api;this.downloads=downloads;this.catalog=catalog;
        this.privateDir=privateDir;this.io=io;this.main=main;
    }

    public void detach() {
        avatar=null;generation++;observer=null;waitingCode=false;listing=null;progress=null;history=null;historyGeneration++;
        if(request!=null){request.cancel();request=null;}
        if(transfer!=null){transfer.cancel();transfer=null;}
        if(attempting!=null){attempting.revoke();attempting=null;}
    }
    HiwearSessions.Handle currentOwner() { return sessions.active(); }
    public boolean signedIn(){return sessions.active().signedIn();}
    public String displayName(){return sessions.active().displayName();}
    public void login(String name,String password,Result listener){login(name,password,false,false,listener);}
    public void login(String name,String password,boolean remember,boolean trustDevice,Result listener) {
        detach();
        try{attempting=sessions.begin(name,remember,trustDevice);}
        catch(IllegalArgumentException e){listener.done(false,"请输入 HiWear 登录名",null,null);return;}
        submit(password,null,null,listener);
    }
    public boolean verifyCode(String password,String provider,String code,Result listener) {
        if(!waitingCode || attempting==null || !attempting.permitsCode(provider,code))return false;
        waitingCode=false;submit(password,provider,code,listener);return true;
    }

    private void submit(String password,String provider,String code,Result listener) {
        final long token=++generation;
        final HiwearSessions.Handle h=attempting;
        final HiwearCallSlot slot=request=new HiwearCallSlot();
        observer=listener;
        enqueue(()->{
            HiwearAccountClient.Result result=null;
            try {
                // Retiring previous credentials is durable before actual login begins.
                sessions.flush();
                result=api.login(h,password,provider,code,slot);
            }catch(IOException | IllegalArgumentException ignored){h.abandon();}
            final HiwearAccountClient.Result ready=result;
            main.execute(()->{
                if(token!=generation || observer==null)return;
                request=null;
                if(ready!=null && ready.challenge && h.isCurrent()) {
                    Result cb=observer;observer=null;waitingCode=true;
                    cb.done(false,"需要两步验证",ready.providers,null);return;
                }
                if(ready==null || !ready.success || !h.acceptConfirmation()) {
                    h.abandon();attempting=null;
                    deliver(token,false,ready!=null&&ready.failureMessage!=null?ready.failureMessage:
                            "HiWear 登录未完成",null,null);return;
                }
                // This is the live UI receipt; cancellation before this point never persists
                // the new login. On subsequent screen exit this accepted login remains intentional.
                attempting=null;
                enqueue(()->{
                    boolean durable=true;
                    try{sessions.flush();}catch(IOException ignored){
                        durable=false;h.revoke();
                        try{sessions.flush();}catch(IOException cleanupIgnored){}
                    }
                    if(durable) finishAccount(token,h,true,true,"HiWear 登录成功");
                    else finish(token,false,"登录未确认：本机保存状态可能需要重新清理",null,null);
                },()->{
                    h.revoke();deliver(token,false,"登录未确认：本机保存未完成",null,null);
                });
            });
        },()->{h.abandon();attempting=null;request=null;deliver(token,false,"HiWear 正忙，请稍后重试",null,null);});
    }

    private byte[] avatar;
    byte[] avatar() { return avatar; }

    public void react(com.RobinNotBad.BiliClient.model.HiwearAnnouncement item, boolean like, Result listener) {
        HiwearAttachmentCatalog.Notice notice = HiwearAttachmentCatalog.Notice.from(item);
        interact(notice, like ? HiwearAccountClient.Action.LIKE : HiwearAccountClient.Action.UNLIKE,
                (ok, message, providers, file) -> {
                    if (ok) item.likes = reactionCount;
                    listener.done(ok, message, providers, file);
                });
    }

    private int reactionCount;
    void interact(HiwearAttachmentCatalog.Notice notice, HiwearAccountClient.Action action, Result listener) {
        detach();
        long token = ++generation;
        observer = listener;
        HiwearSessions.Handle owner = sessions.active();
        HiwearCallSlot slot = request = new HiwearCallSlot();
        enqueue(() -> {
            HiwearAccountClient.Receipt result = null;
            try {
                result = api.interact(owner, notice, action, slot);
            } catch (IOException | org.json.JSONException ignored) {
                // No raw server text or credential-bearing errors in the UI.
            }
            final HiwearAccountClient.Receipt ready = result;
            main.execute(() -> {
                if (token != generation || observer == null) return;
                request = null;
                boolean ok = owner.signedIn() && ready != null;
                if (ok && action == HiwearAccountClient.Action.PROFILE) avatar = ready.avatar;
                if (ok && action != HiwearAccountClient.Action.PROFILE) {
                    reactionCount = ready.count;
                    if (owner.reactions.size() >= 256) owner.reactions.remove(owner.reactions.keySet().iterator().next());
                    owner.reactions.put(notice.post, new HiwearSessions.Handle.Reaction(
                            action == HiwearAccountClient.Action.LIKE, ready.count));
                }
                deliver(token, ok, ok ? ready.message : "操作未确认，请检查账号与当前点赞状态", null, null);
            });
        }, () -> {
            request = null;
            deliver(token, false, "HiWear 正忙，请稍后重试", null, null);
        });
    }

    public void logout(Result listener) {
        // Capture the authenticated/staged exact cookie snapshot BEFORE detaching the old owner.
        final HiwearSessions.RetiredSession retired;
        final HiwearSessions.Handle anonymous;
        synchronized(sessions) {
            retired=sessions.logout();
            anonymous=sessions.active();
        }
        detach();long token=++generation;observer=listener;
        // Even when the network worker is full, local clearing runs on the coalesced store worker.
        enqueue(()->{
            boolean local=true,remote=false;
            try{sessions.flush();}catch(IOException ignored){local=false;}
            if(retired.hasSession())try{api.finishLogout(retired);remote=true;}catch(IOException ignored){}
            finishAccount(token,anonymous,false,local && remote,!local?"已结束当前会话；本机持久状态清理未确认":
                    remote?"已退出 HiWear":"已退出本机；服务端退出未确认");
        },()->deliver(token,false,"已结束当前会话；本机与服务端清理尚未确认",null,null));
    }

    /** Explicit authenticated/anonymous catalog query; never called by normal announcements. */
    void listAttachments(HiwearAttachmentCatalog.Notice notice,Attachments listener) {
        detach();long token=++generation;listing=listener;
        HiwearSessions.Handle h=sessions.active();
        HiwearCallSlot slot=request=new HiwearCallSlot();
        enqueue(()->{
            List<HiwearAttachmentCatalog.Attachment> result=null;
            try{if(catalog!=null)result=catalog.read(notice,h,slot);}catch(IOException ignored){}
            final List<HiwearAttachmentCatalog.Attachment> ready=result;
            main.execute(()->completeList(token,h,ready));
        },()->completeList(token,h,null));
    }
    private void completeList(long token,HiwearSessions.Handle h,List<HiwearAttachmentCatalog.Attachment> items) {
        if(token!=generation || listing==null)return;
        Attachments cb=listing;listing=null;request=null;
        if(!h.isCurrent())cb.done(null,"HiWear 登录状态已变更");
        else cb.done(items,items==null?"附件查询失败，请手动重试":items.isEmpty()?"该公告没有可安全下载的附件":"请选择要保存的附件");
    }

    /** Existing isolated fixture entry. Production accepts only a verified descriptor from the
     * exact current catalog/owner, not an arbitrary deep-link or textual URL. */
    void save(long id,String href,String displayName,long expectedBytes,Result listener) {
        saveInternal(sessions.active(),id,href,displayName,expectedBytes,"",null,null,listener);
    }
    void save(HiwearAttachmentCatalog.Attachment attachment,Progress sink,Result listener) {
        HiwearSessions.Handle owner=sessions.active();
        if(attachment==null || !attachment.belongsTo(owner)){
            listener.done(false,"附件查询已失效，请重新查询",null,null);return;
        }
        saveInternal(owner,attachment.id,attachment.href(),attachment.name,attachment.bytes,attachment.mime,attachment,sink,listener);
    }
    public void savePublic(com.RobinNotBad.BiliClient.model.HiwearAnnouncement item, String url,
                           Progress sink, Result listener) {
        if (!item.files.contains(url) || HiwearPublicFiles.validate(url, false) == null) {
            listener.done(false, "无效下载地址", null, null);
            return;
        }
        saveInternal(sessions.active(), 0, url, "", 0, "", null, sink, listener, true);
    }
    private void saveInternal(HiwearSessions.Handle h,long id,String href,String displayName,long expectedBytes,String mime,
                              HiwearAttachmentCatalog.Attachment descriptor,Progress sink,Result listener) {
        saveInternal(h,id,href,displayName,expectedBytes,mime,descriptor,sink,listener,false);
    }
    private void saveInternal(HiwearSessions.Handle h,long id,String href,String displayName,long expectedBytes,String mime,
                              HiwearAttachmentCatalog.Attachment descriptor,Progress sink,Result listener,boolean external) {
        detach();long token=++generation;observer=listener;progress=sink;
        final HiwearAttachmentTransfer.Job job=transfer=new HiwearAttachmentTransfer.Job();
        enqueue(()->{
            File file=null;
            try{
                if(descriptor!=null && !descriptor.belongsTo(h))throw new IOException("附件查询已失效");
                HiwearAttachmentTransfer.ProgressSink updates = (bytes,total)->
                    main.execute(()->{
                        if(generation==token && transfer==job && progress!=null && h.isCurrent())progress.update(bytes,total);
                    });
                file = external ? downloads.savePublic(job,h,href,privateDir,updates)
                        : downloads.save(job,h,id,href,displayName,expectedBytes,mime,privateDir,updates);
            } catch(IOException ignored){}
            final File complete=file;
            main.execute(()->{
                if(token!=generation || observer==null)return;
                if(!h.isCurrent())deliver(token,false,"HiWear 登录状态已变更，请检查已保存附件",null,null);
                else deliver(token,complete!=null,complete!=null?"已保存到应用专用目录":"附件保存失败",complete,null);
            });
        },()->{job.cancel();deliver(token,false,"HiWear 正忙，请稍后重试",null,null);});
    }

    void history(History listener) {
        final long token=++historyGeneration;history=listener;
        enqueue(()->{
            List<File> list;
            try{list=HiwearDownloadFiles.history(privateDir);}catch(IOException ignored){list=null;}
            final List<File> ready=list;
            main.execute(()->{if(token==historyGeneration && history!=null){History cb=history;history=null;cb.done(ready);}});
        },()->{History cb=history;history=null;if(cb!=null)cb.done(null);});
    }
    boolean completedFile(File file)throws IOException {return HiwearDownloadFiles.completed(privateDir,file);}
    boolean exportCompleted(File file,HiwearDownloadFiles.Destination target,HiwearDownloadFiles.Stop stop) {
        return HiwearDownloadFiles.export(privateDir,file,target,stop);
    }
    private void enqueue(Runnable work,Runnable rejected) {
        try{io.execute(work);}catch(RejectedExecutionException saturated){rejected.run();}
    }
    /** Recheck the shared owner and intended signed-in state on the actual live main receipt.
     * A separate screen may log in/out after the worker's final durable result was queued. */
    private void finishAccount(long token,HiwearSessions.Handle owner,boolean signedIn,boolean ok,String msg) {
        main.execute(()->{
            if(token!=generation || observer==null)return;
            boolean matches=owner.isCurrent() && owner.signedIn()==signedIn;
            deliver(token,matches && ok,matches?msg:"HiWear 登录状态已变更",null,null);
        });
    }
    private void finish(long token,boolean ok,String msg,File file,HiwearSessions.Handle owner) {
        main.execute(()->deliver(token,ok,msg,file,owner));
    }
    private void deliver(long token,boolean ok,String msg,File file,HiwearSessions.Handle owner) {
        if(token!=generation || observer==null || (owner!=null && !owner.isCurrent()))return;
        Result cb=observer;observer=null;transfer=null;progress=null;
        cb.done(ok,msg,null,file);
    }
}
