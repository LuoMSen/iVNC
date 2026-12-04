package dev.ivnc.nativeclient;

import android.opengl.GLES20;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Experimental persistent GPU composition. Requires a current caller-owned EGL context.
 * External texture must already be latched by SurfaceTexture.updateTexImage().
 * Coordinates use top-origin stripe indices; texture transform comes from SurfaceTexture.
 */
final class GpuStripeComposer implements AutoCloseable {
    private final int width,height,stripeHeight,stripes;
    private final int[] texture=new int[1],fbo=new int[1];
    private final boolean[] seen;
    private final FloatBuffer vertices=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private int program;
    private static final String VS="attribute vec2 p; attribute vec2 uv; uniform mat4 transform; varying vec2 v; void main(){gl_Position=vec4(p,0.,1.);v=(transform*vec4(uv,0.,1.)).xy;}";
    private static final String FS="#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES image; varying vec2 v; void main(){gl_FragColor=texture2D(image,v);}";
    GpuStripeComposer(int width,int height,int stripeHeight,int stripes){
        if(width<1||height<1||width>4096||height>4096||stripeHeight<1||stripeHeight>4096||stripes<1||stripes>64||(long)(stripes-1)*stripeHeight>=height||(long)stripes*stripeHeight<height)throw new IllegalArgumentException("Invalid composition geometry");
        this.width=width;this.height=height;this.stripeHeight=stripeHeight;this.stripes=stripes;seen=new boolean[stripes];
        try{
            program=link();
            GLES20.glGenTextures(1,texture,0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture[0]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,width,height,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
            GLES20.glGenFramebuffers(1,fbo,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,texture[0],0);
            if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("GPU framebuffer incomplete");
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glClearColor(0,0,0,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);check();
        }catch(RuntimeException failure){close();throw failure;}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    void paint(int stripe,int externalTexture,float[] transform){
        if(program==0||stripe<0||stripe>=stripes||transform.length!=16)throw new IllegalArgumentException("Invalid stripe");
        int y=stripe*stripeHeight,h=Math.min(stripeHeight,height-y);
        float bottom=1f-(float)h/stripeHeight;
        vertices.clear();vertices.put(new float[]{-1,-1,0,bottom,1,-1,1,bottom,-1,1,0,1,1,1,1,1});vertices.flip();
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);
        try{
            GLES20.glViewport(0,height-y-h,width,h);GLES20.glDisable(GLES20.GL_BLEND);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
            GLES20.glUseProgram(program);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(0x8D65,externalTexture);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program,"image"),0);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program,"transform"),1,false,transform,0);
            int p=GLES20.glGetAttribLocation(program,"p"),uv=GLES20.glGetAttribLocation(program,"uv");
            vertices.position(0);GLES20.glVertexAttribPointer(p,2,GLES20.GL_FLOAT,false,16,vertices);GLES20.glEnableVertexAttribArray(p);
            vertices.position(2);GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,vertices);GLES20.glEnableVertexAttribArray(uv);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(p);GLES20.glDisableVertexAttribArray(uv);check();seen[stripe]=true;
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    boolean ready(){for(boolean value:seen)if(!value)return false;return true;}
    int texture(){return texture[0];}
    private static void check(){int error=GLES20.glGetError();if(error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("GL error "+error);}
    private static int shader(int type,String source){int s=GLES20.glCreateShader(type);GLES20.glShaderSource(s,source);GLES20.glCompileShader(s);int[] ok=new int[1];GLES20.glGetShaderiv(s,GLES20.GL_COMPILE_STATUS,ok,0);if(ok[0]==0){GLES20.glDeleteShader(s);throw new IllegalStateException("GPU shader compile failed");}return s;}
    private static int link(){int v=shader(GLES20.GL_VERTEX_SHADER,VS),f=0,p=0;try{f=shader(GLES20.GL_FRAGMENT_SHADER,FS);p=GLES20.glCreateProgram();GLES20.glAttachShader(p,v);GLES20.glAttachShader(p,f);GLES20.glLinkProgram(p);int[] ok=new int[1];GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException("GPU program link failed");return p;}catch(RuntimeException e){if(p!=0)GLES20.glDeleteProgram(p);throw e;}finally{GLES20.glDeleteShader(v);if(f!=0)GLES20.glDeleteShader(f);}}
    @Override public void close(){if(program!=0){GLES20.glDeleteProgram(program);program=0;}GLES20.glDeleteFramebuffers(1,fbo,0);GLES20.glDeleteTextures(1,texture,0);fbo[0]=texture[0]=0;}
}
