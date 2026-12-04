#pragma once
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <cstdint>
#include <cstddef>
#include "gpu-stripe-mailbox.h"
#include "video-timing.h"
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <cstring>
#include <android/native_window.h>

// Drawing uses the thread with the current context. Callers serialize detach and cleanup.
class GpuRenderer {
public:
    explicit GpuRenderer(VideoTiming* timing = nullptr) : timing_(timing) {}
    GpuRenderer(const GpuRenderer&)=delete;
    GpuRenderer& operator=(const GpuRenderer&)=delete;
    ~GpuRenderer(){close();}
    int surfaceWidth() const { return surfaceW_; }
    int surfaceHeight() const { return surfaceH_; }
    bool contextFailure() const { return lastError_==EGL_CONTEXT_LOST||lastError_==EGL_BAD_SURFACE||lastError_==EGL_BAD_NATIVE_WINDOW; }
    static bool supports(const AVFrame& frame) {
        if(frame.format!=AV_PIX_FMT_YUV420P&&frame.format!=AV_PIX_FMT_YUVJ420P)return false;
        if(frame.colorspace!=AVCOL_SPC_BT709&&frame.colorspace!=AVCOL_SPC_BT470BG&&
            frame.colorspace!=AVCOL_SPC_SMPTE170M&&frame.colorspace!=AVCOL_SPC_UNSPECIFIED)return false;
        if(frame.chroma_location!=AVCHROMA_LOC_UNSPECIFIED&&frame.chroma_location!=AVCHROMA_LOC_LEFT&&
            frame.chroma_location!=AVCHROMA_LOC_CENTER)return false;
        for(int plane=0;plane<3;++plane) {
            int width=plane==0?frame.width:(frame.width+1)/2;
            if(!frame.data[plane]||frame.linesize[plane]<width)return false;
        }
        return true;
    }
    bool open(ANativeWindow* window){
        close();lastError_=EGL_SUCCESS;
        if(!window)return false;
        display_=eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if(display_==EGL_NO_DISPLAY)return failEgl();
        if(!eglInitialize(display_,nullptr,nullptr)){display_=EGL_NO_DISPLAY;return failEgl();}
        const EGLint attributes[]={EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT,EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE};
        EGLConfig config; EGLint count=0;
        if(!eglBindAPI(EGL_OPENGL_ES_API)||!eglChooseConfig(display_,attributes,&config,1,&count)||count!=1){failEgl();close();return false;}
        const EGLint contextAttributes[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};
        context_=eglCreateContext(display_,config,EGL_NO_CONTEXT,contextAttributes);
        if(context_==EGL_NO_CONTEXT){failEgl();close();return false;}
        surface_=eglCreateWindowSurface(display_,config,window,nullptr);
        if(surface_==EGL_NO_SURFACE||!eglMakeCurrent(display_,surface_,surface_,context_)){failEgl();close();return false;}
        initGpuTiming();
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
            int w=i==0?width:(width+1)/2;
            if(!planes[i]||strides[i]<w)return false;
        }
        const bool newTextures=!textures_[0];
        if(newTextures)glGenTextures(3,textures_);
        glPixelStorei(GL_UNPACK_ALIGNMENT,1);
        for(int i=0;i<3;i++){
            int w=i==0?width:(width+1)/2,h=i==0?height:(height+1)/2;
            glBindTexture(GL_TEXTURE_2D,textures_[i]);
            if(newTextures){
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,i==0?GL_NEAREST:GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,i==0?GL_NEAREST:GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
            }
            glPixelStorei(GL_UNPACK_ROW_LENGTH,strides[i]);
            if(w!=planeW_[i]||h!=planeH_[i])glTexImage2D(GL_TEXTURE_2D,0,GL_R8,w,h,0,GL_RED,GL_UNSIGNED_BYTE,planes[i]);
            else glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RED,GL_UNSIGNED_BYTE,planes[i]);
            planeW_[i]=w;planeH_[i]=h;
        }
        glPixelStorei(GL_UNPACK_ROW_LENGTH,0);
        glPixelStorei(GL_UNPACK_ALIGNMENT,4);
        glBindTexture(GL_TEXTURE_2D,0);
        if(glGetError()!=GL_NO_ERROR){width_=height_=0;return false;}
        width_=width;height_=height;return true;
    }
    // Draw uploaded planes into the currently bound framebuffer.
    bool draw420(int x,int y,int w,int h,bool bt709,bool fullRange,bool chromaLeft){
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
uniform vec3 chromaTransform;
void main(){
 float y=(texture(planeY,uv).r-rangeParams.x)*rangeParams.y;
 vec2 cuv=uv*chromaTransform.xy+vec2(chromaTransform.z,0.0);
 float u=(texture(planeU,cuv).r-rangeParams.z)*rangeParams.w;
 float v=(texture(planeV,cuv).r-rangeParams.z)*rangeParams.w;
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
            glUseProgram(program_);
            glUniform1i(glGetUniformLocation(program_,"planeY"),0);
            glUniform1i(glGetUniformLocation(program_,"planeU"),1);
            glUniform1i(glGetUniformLocation(program_,"planeV"),2);
            rangeUniform_=glGetUniformLocation(program_,"rangeParams");
            coefficientUniform_=glGetUniformLocation(program_,"coeff");
            chromaUniform_=glGetUniformLocation(program_,"chromaTransform");
        }
        glViewport(x,y,w,h);glUseProgram(program_);glBindVertexArray(vao_);
        for(int i=0;i<3;i++){
            glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_2D,textures_[i]);
        }
        glUniform3f(chromaUniform_,float(width_)/(2*planeW_[1]),float(height_)/(2*planeH_[1]),
            chromaLeft ? 0.25f/planeW_[1] : 0.f);
        glUniform4f(rangeUniform_,fullRange?0.f:16.f/255.f,fullRange?1.f:255.f/219.f,128.f/255.f,fullRange?1.f:255.f/224.f);
        if(bt709)glUniform4f(coefficientUniform_,1.5748f,0.187324f,0.468124f,1.8556f);
        else glUniform4f(coefficientUniform_,1.402f,0.344136f,0.714136f,1.772f);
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
    bool composeStripe(int top,int rows,bool bt709,bool fullRange,bool chromaLeft){
        if (!timing_) return drawStripe(top,rows,bt709,fullRange,chromaLeft);
        VideoTiming::Scope timer(*timing_, VideoTiming::GpuCompose);
        return drawStripe(top,rows,bt709,fullRange,chromaLeft);
    }
    bool drawStripe(int top,int rows,bool bt709,bool fullRange,bool chromaLeft){
        if(!fbo_||top<0||rows<1||top>=desktopH_||width_!=desktopW_||rows!=height_)return false;
        // Clip a padded bottom stripe without rescaling its visible rows.
        int bottom=desktopH_-top-rows;
        glBindFramebuffer(GL_FRAMEBUFFER,fbo_);
        glDisable(GL_BLEND);glEnable(GL_SCISSOR_TEST);
        glScissor(0,bottom<0?0:bottom,desktopW_,bottom<0?rows+bottom:rows);
        bool ok=draw420(0,bottom,desktopW_,rows,bt709,fullRange,chromaLeft);
        glDisable(GL_SCISSOR_TEST);glBindFramebuffer(GL_FRAMEBUFFER,0);
        return ok&&glGetError()==GL_NO_ERROR;
    }
    // Request compositor-paced swaps on the owning render thread.
    bool setVsync(bool enabled){
        return context_!=EGL_NO_CONTEXT&&eglGetCurrentContext()==context_&&eglSwapInterval(display_,enabled?1:0)==EGL_TRUE;
    }
    // Consume a detached batch on the EGL owner thread, without holding the decoder lock.
    // The decoder retains the latest frame for each stripe for a redraw or CPU fallback.
    bool consume(GpuStripeMailbox::Batch& batch,int stripeCount){
        const int query=beginGpuTiming();
        const bool ok=drawStripes(batch,stripeCount);
        if(query>=0){
            endQuery_(GL_TIME_ELAPSED_EXT);
            queryPending_[query]=true;
            if(glGetError()!=GL_NO_ERROR)timingAvailable_=false;
        }
        return ok;
    }
    bool drawStripes(GpuStripeMailbox::Batch& batch,int stripeCount){
        if(!fbo_||stripeCount<1||stripeCount>64||eglGetCurrentContext()!=context_)return false;
        for(int i=0;i<stripeCount;i++){
            auto& frame=batch[i];
            if(!frame)continue;
            if(!supports(*frame)||frame->width!=desktopW_||frame->height<1||frame->height>desktopH_+64)return false;
            const int top=i*frame->height;
            if(top>=desktopH_)return false;
            const uint8_t* planes[]={frame->data[0],frame->data[1],frame->data[2]};
            const int strides[]={frame->linesize[0],frame->linesize[1],frame->linesize[2]};
            if(!upload420(frame->width,frame->height,planes,strides)||
               !composeStripe(top,frame->height,frame->colorspace==AVCOL_SPC_BT709,
                    frame->color_range==AVCOL_RANGE_JPEG||frame->format==AV_PIX_FMT_YUVJ420P,
                    frame->chroma_location!=AVCHROMA_LOC_CENTER))return false;
            frame.reset();
        }
        return true;
    }
    bool presentDesktop(){
        if(!fbo_||eglGetCurrentContext()!=context_)return false;
        EGLint w=0,h=0;
        if(!eglQuerySurface(display_,surface_,EGL_WIDTH,&w)||!eglQuerySurface(display_,surface_,EGL_HEIGHT,&h))return failEgl();
        if(w<1||h<1)return false;
        surfaceW_=w;surfaceH_=h;
        int targetW=w,targetH=h;
        if(int64_t(w)*desktopH_>int64_t(h)*desktopW_)targetW=std::max(1,int(int64_t(h)*desktopW_/desktopH_));
        else if(int64_t(w)*desktopH_<int64_t(h)*desktopW_)targetH=std::max(1,int(int64_t(w)*desktopH_/desktopW_));
        const int x=(w-targetW)/2,y=(h-targetH)/2;
        glBindFramebuffer(GL_READ_FRAMEBUFFER,fbo_);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,0);
        if(targetW!=w||targetH!=h){glClearColor(0,0,0,1);glClear(GL_COLOR_BUFFER_BIT);}
        glBlitFramebuffer(0,0,desktopW_,desktopH_,x,y,x+targetW,y+targetH,GL_COLOR_BUFFER_BIT,
            (targetW==desktopW_&&targetH==desktopH_)?GL_NEAREST:GL_LINEAR);
        glBindFramebuffer(GL_FRAMEBUFFER,0);
        return glGetError()==GL_NO_ERROR&&swap();
    }
    // Release thread ownership before returning to Java. The context and surface
    // remain available for the next render call, or cleanup on another thread.
    bool detach(){return display_!=EGL_NO_DISPLAY&&(eglMakeCurrent(display_,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)==EGL_TRUE||failEgl());}
    bool attach(){return display_!=EGL_NO_DISPLAY&&context_!=EGL_NO_CONTEXT&&surface_!=EGL_NO_SURFACE&&(eglMakeCurrent(display_,surface_,surface_,context_)==EGL_TRUE||failEgl());}
    bool swap(){
        if (surface_==EGL_NO_SURFACE) return false;
        if (!timing_) return eglSwapBuffers(display_,surface_)==EGL_TRUE||failEgl();
        VideoTiming::Scope timer(*timing_, VideoTiming::EglSwap);
        return eglSwapBuffers(display_,surface_)==EGL_TRUE||failEgl();
    }
    void close(){
        if(display_==EGL_NO_DISPLAY)return;
        if(context_!=EGL_NO_CONTEXT&&(eglGetCurrentContext()==context_||attach())){glDeleteTextures(3,textures_);if(fbo_)glDeleteFramebuffers(1,&fbo_);if(desktop_)glDeleteTextures(1,&desktop_);if(program_)glDeleteProgram(program_);if(vao_)glDeleteVertexArrays(1,&vao_);if(deleteQueries_)deleteQueries_(4,queries_); }
        timingAvailable_=false;deleteQueries_=nullptr;
        for(int i=0;i<4;++i){queries_[i]=0;queryPending_[i]=false;}
        program_=vao_=0;desktop_=fbo_=0;desktopW_=desktopH_=0;
        for(auto& texture:textures_)texture=0;
        width_=height_=surfaceW_=surfaceH_=0;
        for(int i=0;i<3;++i)planeW_[i]=planeH_[i]=0;
        if(eglGetCurrentContext()==context_&&context_!=EGL_NO_CONTEXT)
            eglMakeCurrent(display_,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        if(surface_!=EGL_NO_SURFACE)eglDestroySurface(display_,surface_);
        if(context_!=EGL_NO_CONTEXT)eglDestroyContext(display_,context_);
        eglTerminate(display_);
        surface_=EGL_NO_SURFACE;context_=EGL_NO_CONTEXT;display_=EGL_NO_DISPLAY;
    }
private:
    void initGpuTiming(){
        if(!timing_)return;
        GLint count=0;
        glGetIntegerv(GL_NUM_EXTENSIONS,&count);
        bool supported=false;
        for(GLint i=0;i<count;++i){
            const auto* name=reinterpret_cast<const char*>(glGetStringi(GL_EXTENSIONS,i));
            if(name&&strcmp(name,"GL_EXT_disjoint_timer_query")==0){supported=true;break;}
        }
        if(!supported)return;
        auto gen=reinterpret_cast<PFNGLGENQUERIESEXTPROC>(eglGetProcAddress("glGenQueriesEXT"));
        auto del=reinterpret_cast<PFNGLDELETEQUERIESEXTPROC>(eglGetProcAddress("glDeleteQueriesEXT"));
        beginQuery_=reinterpret_cast<PFNGLBEGINQUERYEXTPROC>(eglGetProcAddress("glBeginQueryEXT"));
        endQuery_=reinterpret_cast<PFNGLENDQUERYEXTPROC>(eglGetProcAddress("glEndQueryEXT"));
        availableQuery_=reinterpret_cast<PFNGLGETQUERYOBJECTUIVEXTPROC>(eglGetProcAddress("glGetQueryObjectuivEXT"));
        resultQuery_=reinterpret_cast<PFNGLGETQUERYOBJECTUI64VEXTPROC>(eglGetProcAddress("glGetQueryObjectui64vEXT"));
        if(!gen||!del||!beginQuery_||!endQuery_||!availableQuery_||!resultQuery_)return;
        gen(4,queries_);
        deleteQueries_=del;
        timingAvailable_=glGetError()==GL_NO_ERROR;
    }

    int beginGpuTiming(){
        if(!timingAvailable_)return -1;
        GLint disjoint=0;
        glGetIntegerv(GL_GPU_DISJOINT_EXT,&disjoint);
        if(disjoint){
            for(bool& pending:queryPending_)pending=false;
            return -1;
        }
        int freeSlot=-1;
        for(int i=0;i<4;++i){
            if(queryPending_[i]){
                GLuint ready=0;
                availableQuery_(queries_[i],GL_QUERY_RESULT_AVAILABLE_EXT,&ready);
                if(ready){
                    GLuint64 elapsed=0;
                    resultQuery_(queries_[i],GL_QUERY_RESULT_EXT,&elapsed);
                    if(elapsed<=INT64_MAX)timing_->recordGpuExecution(static_cast<int64_t>(elapsed));
                    queryPending_[i]=false;
                }
            }
            if(!queryPending_[i]&&freeSlot<0)freeSlot=i;
        }
        if(freeSlot<0)return -1;
        beginQuery_(GL_TIME_ELAPSED_EXT,queries_[freeSlot]);
        if(glGetError()!=GL_NO_ERROR){timingAvailable_=false;return -1;}
        return freeSlot;
    }

    VideoTiming* timing_;
    bool timingAvailable_=false,queryPending_[4]={};
    GLuint queries_[4]={};
    PFNGLDELETEQUERIESEXTPROC deleteQueries_=nullptr;
    PFNGLBEGINQUERYEXTPROC beginQuery_=nullptr;
    PFNGLENDQUERYEXTPROC endQuery_=nullptr;
    PFNGLGETQUERYOBJECTUIVEXTPROC availableQuery_=nullptr;
    PFNGLGETQUERYOBJECTUI64VEXTPROC resultQuery_=nullptr;
    GLuint desktop_=0,fbo_=0;
    int desktopW_=0,desktopH_=0;
    static GLuint compile(GLenum type,const char* source){GLuint shader=glCreateShader(type);if(!shader)return 0;glShaderSource(shader,1,&source,nullptr);glCompileShader(shader);GLint ok=0;glGetShaderiv(shader,GL_COMPILE_STATUS,&ok);if(!ok){glDeleteShader(shader);return 0;}return shader;}
    GLuint program_=0,vao_=0;
    GLuint textures_[3]={};
    GLint rangeUniform_=-1,coefficientUniform_=-1,chromaUniform_=-1;
    int planeW_[3]={},planeH_[3]={};
    int width_=0,height_=0,surfaceW_=0,surfaceH_=0;
    EGLint lastError_=EGL_SUCCESS;
    bool failEgl(){lastError_=eglGetError();return false;}
    EGLDisplay display_=EGL_NO_DISPLAY;
    EGLContext context_=EGL_NO_CONTEXT;
    EGLSurface surface_=EGL_NO_SURFACE;
};
