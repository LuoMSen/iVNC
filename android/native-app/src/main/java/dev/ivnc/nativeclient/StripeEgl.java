package dev.ivnc.nativeclient;

import android.opengl.*;
import android.graphics.SurfaceTexture;
import android.view.Surface;
import java.util.concurrent.atomic.AtomicBoolean;

/** Experimental EGL owner. Create, use and close on the same media worker. */
final class StripeEgl implements AutoCloseable {
    private EGLDisplay display=EGL14.EGL_NO_DISPLAY;
    private EGLContext context=EGL14.EGL_NO_CONTEXT;
    private EGLSurface window=EGL14.EGL_NO_SURFACE;
    private SurfaceTexture inputTexture;
    private Surface input;
    private android.os.HandlerThread callbacks;
    private final int[] oes=new int[1];
    private final AtomicBoolean available=new AtomicBoolean();
    private final Thread owner=Thread.currentThread();
    StripeEgl(Surface target,int stripeWidth,int stripeHeight){
        if(target==null||!target.isValid()||stripeWidth<1||stripeHeight<1)throw new IllegalArgumentException("Invalid EGL target");
        try{
            display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            require(display!=EGL14.EGL_NO_DISPLAY,"display");
            require(EGL14.eglInitialize(display,new int[2],0,new int[2],0),"initialize");
            int[] attrs={EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT,EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_ALPHA_SIZE,8,EGL14.EGL_NONE};
            EGLConfig[] configs=new EGLConfig[1];int[] count=new int[1];
            require(EGL14.eglChooseConfig(display,attrs,0,configs,0,1,count,0)&&count[0]>0,"config");
            context=EGL14.eglCreateContext(display,configs[0],EGL14.EGL_NO_CONTEXT,new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE},0);
            require(context!=EGL14.EGL_NO_CONTEXT,"context");
            window=EGL14.eglCreateWindowSurface(display,configs[0],target,new int[]{EGL14.EGL_NONE},0);
            require(window!=EGL14.EGL_NO_SURFACE,"window");
            require(EGL14.eglMakeCurrent(display,window,window,context),"current");
            GLES20.glGenTextures(1,oes,0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,oes[0]);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
            inputTexture=new SurfaceTexture(oes[0]);inputTexture.setDefaultBufferSize(stripeWidth,stripeHeight);
            callbacks=new android.os.HandlerThread("maclink-stripe-callback");callbacks.start();
            inputTexture.setOnFrameAvailableListener(t->available.set(true),new android.os.Handler(callbacks.getLooper()));
            input=new Surface(inputTexture);
        }catch(RuntimeException e){close();throw e;}
    }
    private static void require(boolean ok,String step){if(!ok)throw new IllegalStateException("EGL "+step+" failed: "+EGL14.eglGetError());}
    private void checkOwner(){if(Thread.currentThread()!=owner)throw new IllegalStateException("Wrong EGL thread");}
    Surface input(){checkOwner();return input;}
    int externalTexture(){checkOwner();return oes[0];}
    /** Caller must release only one codec output until this returns a timestamp. */
    long latch(float[] transform){checkOwner();if(!available.getAndSet(false))return -1;inputTexture.updateTexImage();inputTexture.getTransformMatrix(transform);return inputTexture.getTimestamp();}
    int width(){return dimension(EGL14.EGL_WIDTH);}
    int height(){return dimension(EGL14.EGL_HEIGHT);}
    private int dimension(int key){checkOwner();int[] result=new int[1];require(EGL14.eglQuerySurface(display,window,key,result,0),"query");return result[0];}
    void swap(){checkOwner();require(EGL14.eglSwapBuffers(display,window),"swap");}
    @Override public void close(){
        checkOwner();
        if(input!=null){input.release();input=null;}
        if(inputTexture!=null){inputTexture.setOnFrameAvailableListener(null);inputTexture.release();inputTexture=null;}
        if(callbacks!=null){callbacks.quitSafely();callbacks=null;}
        if(display!=EGL14.EGL_NO_DISPLAY){
            if(context!=EGL14.EGL_NO_CONTEXT&&window!=EGL14.EGL_NO_SURFACE&&EGL14.eglMakeCurrent(display,window,window,context)&&oes[0]!=0)GLES20.glDeleteTextures(1,oes,0);
            EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
            if(window!=EGL14.EGL_NO_SURFACE)EGL14.eglDestroySurface(display,window);
            if(context!=EGL14.EGL_NO_CONTEXT)EGL14.eglDestroyContext(display,context);
            EGL14.eglTerminate(display);EGL14.eglReleaseThread();
        }
        display=EGL14.EGL_NO_DISPLAY;context=EGL14.EGL_NO_CONTEXT;window=EGL14.EGL_NO_SURFACE;oes[0]=0;
    }
}
