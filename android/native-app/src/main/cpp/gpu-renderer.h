#pragma once
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <cstdint>
#include <cstddef>
#include "gpu-stripe-mailbox.h"
#include "video-timing.h"
#include <GLES3/gl3.h>
#include <android/native_window.h>

// Drawing uses the thread with the current context. Callers serialize detach and cleanup.
class GpuRenderer {
public:
    explicit GpuRenderer(VideoTiming* timing = nullptr) : timing_(timing) {}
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
        if (!timing_) return uploadPlanes(width,height,planes,strides);
        VideoTiming::Scope timer(*timing_, VideoTiming::GpuUpload);
        return uploadPlanes(width,height,planes,strides);
    }
    bool uploadPlanes(int width,int height,const uint8_t* const planes[3],const int strides[3]){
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
    // Draw uploaded planes into the currently bound framebuffer.
    bool draw420(int x,int y,int w,int h,bool bt709,bool fullRange){
        if(!width_||!height_||w<1||h<1||eglGetCurrentContext()!=context_)return false;
        if(!program_){
            const char* vs=R"(#version 300 es
out vec2 uv;
void main(){
 vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));
 uv=vec2(p.x,1.0-p.y);
 gl_Position=vec4(p*2.0-1.0,0.0,1.0);
})";
            const char* fs=R"(#version 300 es
precision highp float;
in vec2 uv;
out vec4 color;
uniform sampler2D planeY,planeU,planeV;
uniform vec4 rangeParams;
uniform vec4 coeff;
void main(){
 float y=(texture(planeY,uv).r-rangeParams.x)*rangeParams.y;
 float u=(texture(planeU,uv).r-rangeParams.z)*rangeParams.w;
 float v=(texture(planeV,uv).r-rangeParams.z)*rangeParams.w;
 color=vec4(clamp(vec3(y+coeff.x*v,y-coeff.y*u-coeff.z*v,y+coeff.w*u),0.0,1.0),1.0);
})";
            GLuint v=compile(GL_VERTEX_SHADER,vs),f=compile(GL_FRAGMENT_SHADER,fs);
            if(!v||!f){if(v)glDeleteShader(v);if(f)glDeleteShader(f);return false;}
            GLuint p=glCreateProgram();
            glAttachShader(p,v);glAttachShader(p,f);glLinkProgram(p);
            glDeleteShader(v);glDeleteShader(f);
            GLint ok=0;glGetProgramiv(p,GL_LINK_STATUS,&ok);
            if(!ok){glDeleteProgram(p);return false;}
            program_=p;glGenVertexArrays(1,&vao_);
        }
        glViewport(x,y,w,h);glUseProgram(program_);glBindVertexArray(vao_);
        const char* names[]={"planeY","planeU","planeV"};
        for(int i=0;i<3;i++){glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_2D,textures_[i]);glUniform1i(glGetUniformLocation(program_,names[i]),i);}
        glUniform4f(glGetUniformLocation(program_,"rangeParams"),fullRange?0.f:16.f/255.f,fullRange?1.f:255.f/219.f,128.f/255.f,fullRange?1.f:255.f/224.f);
        if(bt709)glUniform4f(glGetUniformLocation(program_,"coeff"),1.5748f,0.187324f,0.468124f,1.8556f);
        else glUniform4f(glGetUniformLocation(program_,"coeff"),1.402f,0.344136f,0.714136f,1.772f);
        glDrawArrays(GL_TRIANGLES,0,3);
        glBindVertexArray(0);glUseProgram(0);glActiveTexture(GL_TEXTURE0);
        return glGetError()==GL_NO_ERROR;
    }
    // Persistent desktop texture. Coordinates passed to composeStripe are top-left based.
    bool allocateDesktop(int w,int h){
        if(eglGetCurrentContext()!=context_||context_==EGL_NO_CONTEXT||w<1||h<1||w>4096||h>4096||int64_t(w)*h>8388608)return false;
        if(desktop_&&desktopW_==w&&desktopH_==h)return true;
        if(fbo_)glDeleteFramebuffers(1,&fbo_);
        if(desktop_)glDeleteTextures(1,&desktop_);
        fbo_=desktop_=0;desktopW_=desktopH_=0;
        glGenTextures(1,&desktop_);glBindTexture(GL_TEXTURE_2D,desktop_);
        glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,w,h);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glGenFramebuffers(1,&fbo_);glBindFramebuffer(GL_FRAMEBUFFER,fbo_);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,desktop_,0);
        bool ok=glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE;
        if(ok){glDisable(GL_SCISSOR_TEST);glClearColor(0,0,0,1);glClear(GL_COLOR_BUFFER_BIT);}
        glBindFramebuffer(GL_FRAMEBUFFER,0);glBindTexture(GL_TEXTURE_2D,0);
        if(!ok||glGetError()!=GL_NO_ERROR){glDeleteFramebuffers(1,&fbo_);glDeleteTextures(1,&desktop_);fbo_=desktop_=0;return false;}
        desktopW_=w;desktopH_=h;return true;
    }
    // Rebuild the persistent texture from the CPU mosaic after a Surface change.
    bool seedDesktop(const uint8_t* rgba,int w,int h){
        if (!timing_) return uploadDesktop(rgba,w,h);
        VideoTiming::Scope timer(*timing_, VideoTiming::GpuUpload);
        return uploadDesktop(rgba,w,h);
    }
    bool uploadDesktop(const uint8_t* rgba,int w,int h){
        if(!rgba||!allocateDesktop(w,h))return false;
        glBindTexture(GL_TEXTURE_2D,desktop_);
        glPixelStorei(GL_UNPACK_ALIGNMENT,1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH,0);
        // CPU rows are top-down; the FBO uses bottom-up coordinates.
        for(int row=0;row<h;row++)
            glTexSubImage2D(GL_TEXTURE_2D,0,0,h-1-row,w,1,GL_RGBA,GL_UNSIGNED_BYTE,rgba+size_t(row)*w*4);
        glPixelStorei(GL_UNPACK_ALIGNMENT,4);
        glBindTexture(GL_TEXTURE_2D,0);
        return glGetError()==GL_NO_ERROR;
    }
    bool composeStripe(int top,int rows,bool bt709,bool fullRange){
        if (!timing_) return drawStripe(top,rows,bt709,fullRange);
        VideoTiming::Scope timer(*timing_, VideoTiming::GpuCompose);
        return drawStripe(top,rows,bt709,fullRange);
    }
    bool drawStripe(int top,int rows,bool bt709,bool fullRange){
        if(!fbo_||top<0||rows<1||top>=desktopH_||width_!=desktopW_||rows!=height_)return false;
        // Clip a padded bottom stripe without rescaling its visible rows.
        int bottom=desktopH_-top-rows;
        glBindFramebuffer(GL_FRAMEBUFFER,fbo_);
        glDisable(GL_BLEND);glEnable(GL_SCISSOR_TEST);
        glScissor(0,bottom<0?0:bottom,desktopW_,bottom<0?rows+bottom:rows);
        bool ok=draw420(0,bottom,desktopW_,rows,bt709,fullRange);
        glDisable(GL_SCISSOR_TEST);glBindFramebuffer(GL_FRAMEBUFFER,0);
        return ok&&glGetError()==GL_NO_ERROR;
    }
    // Request compositor-paced swaps on the owning render thread.
    bool setVsync(bool enabled){
        return context_!=EGL_NO_CONTEXT&&eglGetCurrentContext()==context_&&eglSwapInterval(display_,enabled?1:0)==EGL_TRUE;
    }
    // Consume a detached batch on the EGL owner thread, without holding the decoder lock.
    // Any failure invalidates the batch; caller must reseed or fall back to CPU.
    bool consume(GpuStripeMailbox::Batch& batch,int stripeCount){
        if(!fbo_||stripeCount<1||stripeCount>64||eglGetCurrentContext()!=context_)return false;
        for(int i=0;i<stripeCount;i++){
            auto& frame=batch[i];
            if(!frame)continue;
            if(frame->format!=AV_PIX_FMT_YUV420P||frame->width!=desktopW_||frame->height<1||frame->height>desktopH_+64)return false;
            const int top=i*frame->height;
            if(top>=desktopH_)return false;
            const uint8_t* planes[]={frame->data[0],frame->data[1],frame->data[2]};
            const int strides[]={frame->linesize[0],frame->linesize[1],frame->linesize[2]};
            if(!upload420(frame->width,frame->height,planes,strides)||
               !composeStripe(top,frame->height,frame->colorspace==AVCOL_SPC_BT709,frame->color_range==AVCOL_RANGE_JPEG))return false;
            frame.reset();
        }
        return true;
    }
    bool presentDesktop(){
        if(!fbo_||eglGetCurrentContext()!=context_)return false;
        EGLint w=0,h=0;
        if(!eglQuerySurface(display_,surface_,EGL_WIDTH,&w)||!eglQuerySurface(display_,surface_,EGL_HEIGHT,&h)||w<1||h<1)return false;
        glBindFramebuffer(GL_READ_FRAMEBUFFER,fbo_);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,0);
        glBlitFramebuffer(0,0,desktopW_,desktopH_,0,0,w,h,GL_COLOR_BUFFER_BIT,(w==desktopW_&&h==desktopH_)?GL_NEAREST:GL_LINEAR);
        glBindFramebuffer(GL_FRAMEBUFFER,0);
        return glGetError()==GL_NO_ERROR&&swap();
    }
    // Release thread ownership before returning to Java. The context and surface
    // remain available for the next render call, or cleanup on another thread.
    bool detach(){return display_!=EGL_NO_DISPLAY&&eglMakeCurrent(display_,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)==EGL_TRUE;}
    bool attach(){return display_!=EGL_NO_DISPLAY&&context_!=EGL_NO_CONTEXT&&surface_!=EGL_NO_SURFACE&&eglMakeCurrent(display_,surface_,surface_,context_)==EGL_TRUE;}
    bool swap(){
        if (surface_==EGL_NO_SURFACE) return false;
        if (!timing_) return eglSwapBuffers(display_,surface_)==EGL_TRUE;
        VideoTiming::Scope timer(*timing_, VideoTiming::EglSwap);
        return eglSwapBuffers(display_,surface_)==EGL_TRUE;
    }
    void close(){
        if(display_==EGL_NO_DISPLAY)return;
        if(context_!=EGL_NO_CONTEXT&&(eglGetCurrentContext()==context_||attach())){glDeleteTextures(3,textures_);if(fbo_)glDeleteFramebuffers(1,&fbo_);if(desktop_)glDeleteTextures(1,&desktop_);if(program_)glDeleteProgram(program_);if(vao_)glDeleteVertexArrays(1,&vao_);}
        program_=vao_=0;desktop_=fbo_=0;desktopW_=desktopH_=0;
        for(auto& texture:textures_)texture=0;
        width_=height_=0;
        if(eglGetCurrentContext()==context_&&context_!=EGL_NO_CONTEXT)
            eglMakeCurrent(display_,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        if(surface_!=EGL_NO_SURFACE)eglDestroySurface(display_,surface_);
        if(context_!=EGL_NO_CONTEXT)eglDestroyContext(display_,context_);
        eglTerminate(display_);
        surface_=EGL_NO_SURFACE;context_=EGL_NO_CONTEXT;display_=EGL_NO_DISPLAY;
    }
private:
    VideoTiming* timing_;
    GLuint desktop_=0,fbo_=0;
    int desktopW_=0,desktopH_=0;
    static GLuint compile(GLenum type,const char* source){GLuint shader=glCreateShader(type);if(!shader)return 0;glShaderSource(shader,1,&source,nullptr);glCompileShader(shader);GLint ok=0;glGetShaderiv(shader,GL_COMPILE_STATUS,&ok);if(!ok){glDeleteShader(shader);return 0;}return shader;}
    GLuint program_=0,vao_=0;
    GLuint textures_[3]={};
    int width_=0,height_=0;
    EGLDisplay display_=EGL_NO_DISPLAY;
    EGLContext context_=EGL_NO_CONTEXT;
    EGLSurface surface_=EGL_NO_SURFACE;
};
