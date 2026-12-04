#pragma once
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <cstdint>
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
    // Upload planar 8-bit YUV420; caller owns the decoded planes until return.
    bool upload420(int width,int height,const uint8_t* const planes[3],const int strides[3]){
        if(context_==EGL_NO_CONTEXT||width<1||height<1||width>4096||height>4096||!planes||!strides)return false;
        for(int i=0;i<3;i++){
            int w=i==0?width:(width+1)/2,h=i==0?height:(height+1)/2;
            if(!planes[i]||strides[i]<w)return false;
        }
        if(!textures_[0])glGenTextures(3,textures_);
        glPixelStorei(GL_UNPACK_ALIGNMENT,1);
        for(int i=0;i<3;i++){
            int w=i==0?width:(width+1)/2,h=i==0?height:(height+1)/2;
            glBindTexture(GL_TEXTURE_2D,textures_[i]);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
            glPixelStorei(GL_UNPACK_ROW_LENGTH,strides[i]);
            if(width!=width_||height!=height_)glTexImage2D(GL_TEXTURE_2D,0,GL_R8,w,h,0,GL_RED,GL_UNSIGNED_BYTE,planes[i]);
            else glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RED,GL_UNSIGNED_BYTE,planes[i]);
        }
        glPixelStorei(GL_UNPACK_ROW_LENGTH,0);
        glPixelStorei(GL_UNPACK_ALIGNMENT,4);
        glBindTexture(GL_TEXTURE_2D,0);
        if(glGetError()!=GL_NO_ERROR){width_=height_=0;return false;}
        width_=width;height_=height;return true;
    }
    bool swap(){return surface_!=EGL_NO_SURFACE&&eglSwapBuffers(display_,surface_)==EGL_TRUE;}
    void close(){
        if(display_==EGL_NO_DISPLAY)return;
        if(context_!=EGL_NO_CONTEXT&&eglGetCurrentContext()==context_)glDeleteTextures(3,textures_);
        for(auto& texture:textures_)texture=0;
        width_=height_=0;
        eglMakeCurrent(display_,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        if(surface_!=EGL_NO_SURFACE)eglDestroySurface(display_,surface_);
        if(context_!=EGL_NO_CONTEXT)eglDestroyContext(display_,context_);
        eglTerminate(display_);
        surface_=EGL_NO_SURFACE;context_=EGL_NO_CONTEXT;display_=EGL_NO_DISPLAY;
    }
private:
    GLuint textures_[3]={};
    int width_=0,height_=0;
    EGLDisplay display_=EGL_NO_DISPLAY;
    EGLContext context_=EGL_NO_CONTEXT;
    EGLSurface surface_=EGL_NO_SURFACE;
};
