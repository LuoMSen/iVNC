package dev.ivnc.nativeclient;

import android.opengl.GLES20;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Experimental worker-owned bridge. No production caller yet. */
final class HardwareDesktop implements AutoCloseable {
    private StripeEgl egl;
    private GpuStripeComposer composer;
    private HardwareStripeDecoder decoder;
    private int program;
    private int pendingStripe=-1;
    private long pendingPts, releasedAt;
    private boolean dirty;
    private int decoded;
    int takeDecoded(){int count=decoded;decoded=0;return count;}
    private final float[] transform=new float[16];
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    HardwareDesktop(Surface target,int width,int height,int stripes,HevcParameters parameters)throws Exception{
        HevcParameters.Geometry g=parameters.geometry();
        if(!parameters.ready()||g.width()!=width)throw new IllegalArgumentException("Unsupported stripe geometry");
        try{
            egl=new StripeEgl(target,g.width(),g.height());
            composer=new GpuStripeComposer(width,height,g.height(),stripes);
            program=link();
            quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).flip();
            decoder=new HardwareStripeDecoder(g.codedWidth(),g.codedHeight(),parameters.csd(),egl.input());
        }catch(Exception|LinkageError e){try{close();}catch(RuntimeException|LinkageError cleanup){e.addSuppressed(cleanup);}throw e;}
    }
    boolean submit(HpVideo.Picture picture){return decoder.submit(picture.data(),picture.stripe());}
    /** Poll frequently on the media worker. Never release another output before latching the previous one. */
    boolean pump(){
        if(pendingStripe>=0){
            long timestamp=egl.latch(transform);
            if(timestamp<0){
                if(System.nanoTime()-releasedAt>500000000L)throw new IllegalStateException("Hardware output timeout");
                return false;
            }
            if(timestamp!=pendingPts*1000L)throw new IllegalStateException("Hardware output timestamp mismatch");
            composer.paint(pendingStripe,egl.externalTexture(),transform);
            pendingStripe=-1;dirty=true;decoded++;
        }
        decoder.drainOne((stripe,pts)->{pendingStripe=stripe;pendingPts=pts;releasedAt=System.nanoTime();});
        return dirty&&composer.ready();
    }
    boolean present(){
        if(!dirty||!composer.ready())return false;
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        GLES20.glViewport(0,0,egl.width(),egl.height());
        GLES20.glDisable(GLES20.GL_BLEND);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
        GLES20.glUseProgram(program);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,composer.texture());
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program,"image"),0);
        int p=GLES20.glGetAttribLocation(program,"p"),uv=GLES20.glGetAttribLocation(program,"uv");
        quad.position(0);GLES20.glVertexAttribPointer(p,2,GLES20.GL_FLOAT,false,16,quad);GLES20.glEnableVertexAttribArray(p);
        quad.position(2);GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,quad);GLES20.glEnableVertexAttribArray(uv);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);
        GLES20.glDisableVertexAttribArray(p);GLES20.glDisableVertexAttribArray(uv);
        if(GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Desktop draw failed");
        egl.swap();dirty=false;return true;
    }
    private static int shader(int type,String source){
        int s=GLES20.glCreateShader(type);GLES20.glShaderSource(s,source);GLES20.glCompileShader(s);
        int[] ok=new int[1];GLES20.glGetShaderiv(s,GLES20.GL_COMPILE_STATUS,ok,0);
        if(ok[0]==0){GLES20.glDeleteShader(s);throw new IllegalStateException("Desktop shader failed");}return s;
    }
    private static int link(){
        int v=shader(GLES20.GL_VERTEX_SHADER,"attribute vec2 p;attribute vec2 uv;varying vec2 t;void main(){gl_Position=vec4(p,0.,1.);t=uv;}"),f=0,p=0;
        try{f=shader(GLES20.GL_FRAGMENT_SHADER,"precision mediump float;varying vec2 t;uniform sampler2D image;void main(){gl_FragColor=texture2D(image,t);}");
            p=GLES20.glCreateProgram();GLES20.glAttachShader(p,v);GLES20.glAttachShader(p,f);GLES20.glLinkProgram(p);
            int[] ok=new int[1];GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException("Desktop link failed");return p;
        }catch(RuntimeException e){if(p!=0)GLES20.glDeleteProgram(p);throw e;}finally{GLES20.glDeleteShader(v);if(f!=0)GLES20.glDeleteShader(f);}
    }
    @Override public void close(){
        try{if(decoder!=null)decoder.close();}finally{decoder=null;
            try{if(program!=0){GLES20.glDeleteProgram(program);program=0;}if(composer!=null)composer.close();}
            finally{composer=null;if(egl!=null){egl.close();egl=null;}}}
    }
}
