package dev.ivnc.nativeclient;

/** Pure Java regression for MacLink pointer tuning and screen fill. */
public final class MacLinkInputTest {
    static void near(float a,float b){if(Math.abs(a-b)>.03f)throw new AssertionError(a+" != "+b);}
    public static void main(String[] args){
        float[] movement={0,0};
        NativeTrackpad pad=new NativeTrackpad(1,new NativeTrackpad.Output(){
            public void move(float x,float y){movement[0]=x;movement[1]=y;}
            public void click(int button){}
            public void wheel(int mask){}
        });
        pad.setPointerSpeed(100,false);pad.down(1,0,0,0);
        pad.moveContacts(new int[]{1},new float[]{20},new float[]{10},20);near(movement[0],20);near(movement[1],10);pad.cancel();
        pad.setPointerSpeed(50,false);pad.down(1,0,0,0);
        pad.moveContacts(new int[]{1},new float[]{20},new float[]{10},20);near(movement[0],10);near(movement[1],5);pad.cancel();
        pad.setPointerSpeed(100,true);pad.down(1,0,0,0);
        pad.moveContacts(new int[]{1},new float[]{20},new float[]{0},100);float slow=movement[0];pad.cancel();
        pad.down(1,0,0,0);pad.moveContacts(new int[]{1},new float[]{20},new float[]{0},5);
        if(movement[0]<=slow||movement[0]>50)throw new AssertionError("Acceleration bounds");pad.cancel();
        DesktopViewport v=new DesktopViewport();v.resize(800,600,1920,1080);v.fill();
        near(v.imageHeight(),600);near(v.imageWidth(),1066.6667f);near(v.remoteX(v.x(960)),960);
        v.resize(600,800,1920,1080);near(v.imageHeight(),800);
        v.reset();near(v.imageWidth(),600);near(v.zoom(),1);
        System.out.println("PASS: MacLink pointer gain, acceleration, fill, resize and coordinate mapping");
    }
}
