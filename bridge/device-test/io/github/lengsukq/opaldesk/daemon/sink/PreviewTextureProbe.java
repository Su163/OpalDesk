package io.github.lengsukq.opaldesk.daemon.sink;

import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Same GLES external-texture consumer as a phone TextureView; PRIVATE ImageReader negotiates different usage flags. */
final class PreviewTextureProbe implements AutoCloseable {
    final AtomicInteger frames = new AtomicInteger();
    Surface surface;
    private SurfaceTexture stream;
    private EGLDisplay display;
    private EGLContext context;
    private EGLSurface target;
    private final HandlerThread thread = new HandlerThread("PreviewTextureFixture");
    private Handler handler;

    static PreviewTextureProbe open(int w, int h) throws Exception {
        var probe = new PreviewTextureProbe();
        probe.thread.start();
        probe.handler = new Handler(probe.thread.getLooper());
        CountDownLatch ready = new CountDownLatch(1);
        var error = new AtomicReference<Throwable>();
        probe.handler.post(() -> {
            try { probe.initialize(w,h); }
            catch (Throwable e) { error.set(e); }
            finally { ready.countDown(); }
        });
        if (!ready.await(4,TimeUnit.SECONDS) || error.get()!=null) {
            probe.close(); throw new AssertionError("Could not create test GL consumer",error.get());
        }
        return probe;
    }

    private void initialize(int w,int h) {
        display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        if (!EGL14.eglInitialize(display,version,0,version,1)) throw new AssertionError("eglInitialize");
        int[] attrs={EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE,EGL14.EGL_PBUFFER_BIT,EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,
                EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_NONE};
        EGLConfig[] config=new EGLConfig[1]; int[] count=new int[1];
        if(!EGL14.eglChooseConfig(display,attrs,0,config,0,1,count,0)||count[0]==0)throw new AssertionError("config");
        context=EGL14.eglCreateContext(display,config[0],EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE},0);
        target=EGL14.eglCreatePbufferSurface(display,config[0],
                new int[]{EGL14.EGL_WIDTH,1,EGL14.EGL_HEIGHT,1,EGL14.EGL_NONE},0);
        if(!EGL14.eglMakeCurrent(display,target,target,context))throw new AssertionError("eglMakeCurrent");
        int[] ids=new int[1]; GLES20.glGenTextures(1,ids,0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,ids[0]);
        stream=new SurfaceTexture(ids[0]);
        stream.setDefaultBufferSize(w,h);
        stream.setOnFrameAvailableListener(t -> {
            t.updateTexImage(); if(t.getTimestamp()>0)frames.incrementAndGet();
        },handler);
        surface=new Surface(stream);
    }

    @Override public void close(){
        handler.post(() -> {
            if (surface!=null)surface.release();
            if (stream!=null)stream.release();
            if (display!=null) {
                EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
                if (target!=null)EGL14.eglDestroySurface(display,target);
                if (context!=null)EGL14.eglDestroyContext(display,context);
                EGL14.eglTerminate(display);
            }
            thread.quitSafely();
        });
    }
}
