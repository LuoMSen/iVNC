package dev.ivnc.nativeclient;
import java.io.ByteArrayOutputStream;
final class HevcParametersTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError("HEVC parameter regression");}
    private static void ue(StringBuilder b,int v){String s=Integer.toBinaryString(v+1);b.append("0".repeat(s.length()-1)).append(s);}
    private static byte[] sps(int w,int h,int crop){
        StringBuilder b=new StringBuilder("00000001");b.append("0".repeat(96));ue(b,0);ue(b,1);ue(b,w);ue(b,h);b.append('1');ue(b,0);ue(b,crop);ue(b,0);ue(b,0);b.append('1');while(b.length()%8!=0)b.append('0');
        ByteArrayOutputStream out=new ByteArrayOutputStream();out.write(66);out.write(1);int zeros=0;
        for(int i=0;i<b.length();i+=8){int v=Integer.parseInt(b.substring(i,i+8),2);if(zeros>=2&&v<=3){out.write(3);zeros=0;}out.write(v);zeros=v==0?zeros+1:0;}return out.toByteArray();
    }
    public static void main(String[] args){
        byte[] s=sps(1920,272,0);check(HevcParameters.parseSps(s).equals(new HevcParameters.Geometry(1920,272,1920,272)));
        check(HevcParameters.parseSps(sps(1920,272,4)).width()==1912);
        for(byte[] bad:new byte[][]{{66,1,0},sps(8192,272,0),sps(640,480,320)}){boolean rejected=false;try{HevcParameters.parseSps(bad);}catch(IllegalArgumentException e){rejected=true;}check(rejected);}
        ByteArrayOutputStream stream=new ByteArrayOutputStream();for(byte[] nal:new byte[][]{{64,1,7},s,{68,1,7}}){stream.writeBytes(new byte[]{0,0,0,1});stream.writeBytes(nal);}
        HevcParameters p=new HevcParameters();check(!p.ready());check(p.accept(stream.toByteArray()));check(p.ready());check(!p.accept(stream.toByteArray()));check(java.util.Arrays.equals(p.csd(),stream.toByteArray()));
        System.out.println("HEVC parameter tests passed");
    }
}
