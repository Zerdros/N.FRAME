package studio.rinnco.frame;

public class GuardCheck {
    public static void main(String[] args){
        for(int fps:VideoMode.rates){
            int rate=VideoMode.bitrate(fps);
            long stop=64*CaptureGuard.MIB+rate/2;
            assert CaptureGuard.low(stop-1,rate,false);
            assert !CaptureGuard.low(stop,rate,false);
            assert CaptureGuard.low(stop,rate,true);
            assert !CaptureGuard.low(-1,rate,true);
            assert !CaptureGuard.low(256*CaptureGuard.MIB,rate,true);
        }
        assert CaptureGuard.audioWarning(false,false,1000000,0).isEmpty();
        assert !CaptureGuard.audioWarning(true,false,1000000,0).isEmpty();
        assert CaptureGuard.audioWarning(true,true,1000000,950000).isEmpty();
        assert CaptureGuard.audioWarning(true,true,1000000,1400000).contains("400");
        assert !CaptureGuard.stalled(10000,5001);
        assert CaptureGuard.stalled(10000,5000);
        for(int width:new int[]{1920,3840})for(int mode=0;mode<4;mode++){
            Crop c=new Crop(width,mode);
            for(boolean portrait:new boolean[]{false,true}){
                int w=portrait?c.h:c.w,h=portrait?c.w:c.h;
                int rows=CaptureGuard.stripRows(h);
                assert h%rows==0 && rows*w*4<=2*CaptureGuard.MIB;
                assert h/rows<=40;
            }
        }
        System.out.println("Storage limits, stall timer and JPEG strips OK");
    }
}
