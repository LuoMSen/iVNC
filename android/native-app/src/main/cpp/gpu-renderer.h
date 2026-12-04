#pragma once
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/native_window.h>

// All methods, including destruction, must run on the owning render thread.
class GpuRenderer {
public:
    GpuRenderer()=default;
    GpuRenderer(const GpuRenderer&)=delete;
    GpuRenderer& operator=(const GpuRenderer&)=delete;
    ~GpuRenderer(){close();}
    bool open(ANativeWindow* window){
        close();
        if(!window)return false;
        display_=eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if(display_==EGL_NO_DISPLAY)return false;
        if(!eglInitialize(display_,nullptr,nullptr)){display_=EGL_NO_DISPLAY;return false;}
        const EGLint attributes[]={EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT,EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE};
        EGLConfig config; EGLint count=0;
        if(!eglBindAPI(EGL_OPENGL_ES_API)||!eglChooseConfig(display_,attributes,&config,1,&count)||count!=1){close();return false;}
        const EGLint contextAttributes[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};
        context_=eglCreateContext(display_,config,EGL_NO_CONTEXT,contextAttributes);
        if(context_==EGL_NO_CONTEXT){close();return false;}
        surface_=eglCreateWindowSurface(display_,config,window,nullptr);
        if(surface_==EGL_NO_SURFACE||!eglMakeCurrent(display_,surface_,surface_,context_)){close();return false;}
        return true;
    }
    bool swap(){return surface_!=EGL_NO_SURFACE&&eglSwapBuffers(display_,surface_)==EGL_TRUE;}
    void close(){
        if(display_==EGL_NO_DISPLAY)return;
        eglMakeCurrent(display_,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        if(surface_!=EGL_NO_SURFACE)eglDestroySurface(display_,surface_);
        if(context_!=EGL_NO_CONTEXT)eglDestroyContext(display_,context_);
        eglTerminate(display_);
        surface_=EGL_NO_SURFACE;context_=EGL_NO_CONTEXT;display_=EGL_NO_DISPLAY;
    }
private:
    EGLDisplay display_=EGL_NO_DISPLAY;
    EGLContext context_=EGL_NO_CONTEXT;
    EGLSurface surface_=EGL_NO_SURFACE;
};
