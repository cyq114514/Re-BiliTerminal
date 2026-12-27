package com.RobinNotBad.BiliClient.service.dashqa;

import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;

import java.io.Closeable;
import java.nio.*;
import java.util.concurrent.*;

/** Offscreen video-output observation, not a claim about ScreenFlinger presentation or physical light. */
public final class PixelProbe implements Closeable {
    private final HandlerThread thread=new HandlerThread("dash-test-pixel");
    private Handler handler;
    private final CountDownLatch initialized=new CountDownLatch(1);
    public final CountDownLatch red=new CountDownLatch(1),green=new CountDownLatch(1);
    final java.util.concurrent.atomic.AtomicInteger frames=new java.util.concurrent.atomic.AtomicInteger();
    volatile boolean sustained;
    volatile int marker;
    public volatile long redMs=-1,greenMs=-1; public volatile boolean afterSeek;
    private volatile Throwable error; public Surface surface;
    private SurfaceTexture texture; private EGLDisplay display; private EGLContext context; private EGLSurface buffer;
    private FloatBuffer vertices; private int program; private final ByteBuffer rgba=ByteBuffer.allocateDirect(4);
    public PixelProbe() throws Exception {
        thread.start();handler=new Handler(thread.getLooper());
        handler.post(()->{try{setup();}catch(Throwable e){error=e;}finally{initialized.countDown();}});
        if(!initialized.await(8,TimeUnit.SECONDS)||error!=null||surface==null) {
            close();throw new IllegalStateException("EGL initialization failed",error);
        }
    }
    private static int shader(int t,String src) {
        int s=GLES20.glCreateShader(t);GLES20.glShaderSource(s,src);GLES20.glCompileShader(s);int[] ok={0};
        GLES20.glGetShaderiv(s,GLES20.GL_COMPILE_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException("shader");return s;
    }
    private void setup() {
        display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);int[] version=new int[2],count={0};
        if(!EGL14.eglInitialize(display,version,0,version,1))throw new IllegalStateException("eglInitialize");
        int[] attr={EGL14.EGL_SURFACE_TYPE,EGL14.EGL_PBUFFER_BIT,EGL14.EGL_RENDERABLE_TYPE,4,EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_NONE};
        EGLConfig[] cfg=new EGLConfig[1];
        if(!EGL14.eglChooseConfig(display,attr,0,cfg,0,1,count,0)||count[0]==0)throw new IllegalStateException("eglChooseConfig");
        context=EGL14.eglCreateContext(display,cfg[0],EGL14.EGL_NO_CONTEXT,new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE},0);
        buffer=EGL14.eglCreatePbufferSurface(display,cfg[0],new int[]{EGL14.EGL_WIDTH,4,EGL14.EGL_HEIGHT,4,EGL14.EGL_NONE},0);
        if(!EGL14.eglMakeCurrent(display,buffer,buffer,context))throw new IllegalStateException("eglMakeCurrent");
        int[] names=new int[1];GLES20.glGenTextures(1,names,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,names[0]);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
        program=GLES20.glCreateProgram();
        GLES20.glAttachShader(program,shader(GLES20.GL_VERTEX_SHADER,"attribute vec2 v; void main(){gl_Position=vec4(v,0.,1.);}"));
        GLES20.glAttachShader(program,shader(GLES20.GL_FRAGMENT_SHADER,"#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES t; void main(){gl_FragColor=texture2D(t,vec2(.5,.5));}"));
        GLES20.glLinkProgram(program);int[] linked={0};GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,linked,0);
        if(linked[0]==0)throw new IllegalStateException("link");GLES20.glUseProgram(program);
        int loc=GLES20.glGetAttribLocation(program,"v");vertices=ByteBuffer.allocateDirect(24).order(ByteOrder.nativeOrder()).asFloatBuffer();vertices.put(new float[]{-1,-1,-1,3,3,-1});((Buffer)vertices).position(0);
        GLES20.glEnableVertexAttribArray(loc);GLES20.glVertexAttribPointer(loc,2,GLES20.GL_FLOAT,false,0,vertices);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program,"t"),0);GLES20.glViewport(0,0,4,4);
        texture=new SurfaceTexture(names[0]);texture.setDefaultBufferSize(320,180);
        texture.setOnFrameAvailableListener(frame->{try{
            frame.updateTexImage();frames.incrementAndGet();
            boolean sample=sustained && afterSeek && greenMs>=0;
            if(!sample && ((!afterSeek && redMs>=0)||(afterSeek && greenMs>=0)))return;
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,3);((Buffer)rgba).position(0);GLES20.glReadPixels(2,2,1,1,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,rgba);
            if(GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("read pixel");
            int r=rgba.get(0)&255,g=rgba.get(1)&255,b=rgba.get(2)&255;long clock=SystemClock.elapsedRealtime();
            if(sample){
                marker=b>155&&r<100&&g<100?1:r>155&&g<100&&b<100?2:g>155&&r<100&&b<100?3:0;
                return;
            }
            if(!afterSeek && r>155 && g<100 && b<100 && redMs<0){redMs=clock;red.countDown();}
            // Red may be stale or the permitted first 2.2s rapid-seek frame. Blue [3,6)
            // includes the coalesced 3.2s target; yellow [7.5,12) would mean an overshoot.
            if(afterSeek && greenMs<0 && ((b>155 && r<100 && g<100)||(r>155&&g>155&&b<100)))throw new AssertionError("wrong post-seek marker");
            if(afterSeek && g>155 && r<100 && b<100 && greenMs<0){greenMs=clock;green.countDown();}
        }catch(Throwable t){error=t;red.countDown();green.countDown();}});
        surface=new Surface(texture);
    }
    public void check(){if(error!=null)throw new IllegalStateException("frame sampling",error);}
    public void close(){
        if(handler==null)return;
        handler.post(()->{try{
            if(texture!=null)texture.setOnFrameAvailableListener(null);
            if(surface!=null)surface.release();if(texture!=null)texture.release();
            if(display!=null){EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);if(buffer!=null)EGL14.eglDestroySurface(display,buffer);if(context!=null)EGL14.eglDestroyContext(display,context);EGL14.eglTerminate(display);}
        }finally{thread.quitSafely();}});
        try {thread.join(3000);}catch(InterruptedException e){Thread.currentThread().interrupt();}
    }
}
