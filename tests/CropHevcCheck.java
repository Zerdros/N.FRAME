package studio.rinnco.frame;

import java.nio.*;
import java.nio.file.*;

public class CropHevcCheck {
    public static void main(String[] args)throws Exception{
        for(int width:new int[]{1920,3840})for(int mode=0;mode<4;mode++){
            Crop c=new Crop(width,mode);
            String size=c.w+"x"+c.h;
            ByteBuffer data=ByteBuffer.wrap(Files.readAllBytes(Paths.get("build/"+size+"-yuv420p10le.h265")));
            assert Hevc.main10(data,c.w,c.h):size;
            assert !Hevc.main10(data,c.w+2,c.h);
            System.out.println(size+" Main10 OK");
        }
    }
}
