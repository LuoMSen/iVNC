package dev.ivnc.nativeclient;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/** Conservative Annex-B parameter extraction for the experimental hardware path.
 * Does not infer stripe geometry from desktop dimensions.
 */
final class HevcParameters {
    record Geometry(int codedWidth,int codedHeight,int width,int height){}
    private byte[] vps,sps,pps;
    private Geometry geometry;
    boolean ready(){return vps!=null&&sps!=null&&pps!=null&&geometry!=null;}
    Geometry geometry(){return geometry;}
    byte[] csd(){
        if(!ready())throw new IllegalStateException("Incomplete HEVC parameters");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(byte[] nal:new byte[][]{vps,sps,pps}){out.write(0);out.write(0);out.write(0);out.write(1);out.write(nal,0,nal.length);}
        return out.toByteArray();
    }
    boolean accept(byte[] data){
        if(data.length>4194304)throw new IllegalArgumentException("HEVC access unit too large");
        boolean changed=false;
        int start=find(data,0);
        while(start>=0){
            int at=start+(data[start+2]==1?3:4),next=find(data,at),end=next<0?data.length:next;
            if(end-at>=2){
                int type=(data[at]>>1)&63;
                if(type>=32&&type<=34){
                    if(end-at>65536)throw new IllegalArgumentException("HEVC parameter too large");
                    byte[] nal=Arrays.copyOfRange(data,at,end);
                    if(type==32&&!Arrays.equals(vps,nal)){vps=nal;changed=true;}
                    if(type==33&&!Arrays.equals(sps,nal)){Geometry parsed=parseSps(nal);sps=nal;geometry=parsed;changed=true;}
                    if(type==34&&!Arrays.equals(pps,nal)){pps=nal;changed=true;}
                }
            }
            start=next;
        }
        return changed;
    }
    private static int find(byte[] data,int from){
        for(int i=from;i+2<data.length;i++)if(data[i]==0&&data[i+1]==0&&(data[i+2]==1||(i+3<data.length&&data[i+2]==0&&data[i+3]==1)))return i;
        return -1;
    }
    static Geometry parseSps(byte[] nal){
        if(nal.length<3||((nal[0]>>1)&63)!=33)throw new IllegalArgumentException("Not SPS");
        ByteArrayOutputStream rbsp=new ByteArrayOutputStream();int zeros=0;
        for(int i=2;i<nal.length;i++){int b=nal[i]&255;if(zeros>=2&&b==3){zeros=0;continue;}rbsp.write(b);zeros=b==0?zeros+1:0;}
        Bits b=new Bits(rbsp.toByteArray());b.skip(4);int layers=b.read(3);if(layers>6)throw new IllegalArgumentException("HEVC sublayers");b.skip(1);
        b.skip(96);boolean[] profile=new boolean[layers],level=new boolean[layers];
        for(int i=0;i<layers;i++){profile[i]=b.read(1)!=0;level[i]=b.read(1)!=0;}
        if(layers>0)b.skip((8-layers)*2);
        for(int i=0;i<layers;i++){if(profile[i])b.skip(88);if(level[i])b.skip(8);}
        b.ue();int chroma=b.ue();if(chroma>3)throw new IllegalArgumentException("HEVC chroma");
        boolean separate=chroma==3&&b.read(1)!=0;
        int w=b.ue(),h=b.ue();long cropW=0,cropH=0;
        if(b.read(1)!=0){int x=(!separate&&(chroma==1||chroma==2))?2:1,y=(!separate&&chroma==1)?2:1;
            cropW=(long)x*(b.ue()+(long)b.ue());cropH=(long)y*(b.ue()+(long)b.ue());}
        if(w<1||h<1||w>4096||h>4096||(long)w*h>8388608||cropW>=w||cropH>=h)throw new IllegalArgumentException("HEVC geometry");
        return new Geometry(w,h,(int)(w-cropW),(int)(h-cropH));
    }
    private static final class Bits{
        final byte[] data;int pos;
        Bits(byte[] data){this.data=data;}
        int read(int n){if(n<0||n>31||pos+n>data.length*8)throw new IllegalArgumentException("Truncated SPS");int v=0;while(n-->0){v=(v<<1)|((data[pos/8]>>(7-pos%8))&1);pos++;}return v;}
        void skip(int n){if(n<0||pos+n>data.length*8)throw new IllegalArgumentException("Truncated SPS");pos+=n;}
        int ue(){int z=0;while(read(1)==0){if(++z>30)throw new IllegalArgumentException("SPS value overflow");}return (1<<z)-1+read(z);}
    }
}
