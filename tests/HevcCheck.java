package studio.rinnco.frame;

import java.nio.*;
import java.nio.file.*;

final class HevcCheck {
    public static void main(String[] args)throws Exception{
        if(args.length!=3)throw new IllegalArgumentException("Expected 4K Main10, 4K Main and FHD Main10 Annex B files");
        for(int i=0;i<args.length;i++){
            byte[] data=Files.readAllBytes(Paths.get(args[i]));
            boolean verified=Hevc.main10Uhd(ByteBuffer.wrap(data));
            System.out.println(args[i]+" UHD Main10 = "+verified);
            if(verified!=(i==0))throw new AssertionError();
            for(int j=0;j<Math.min(32,data.length);j++)
                if(Hevc.main10Uhd(ByteBuffer.wrap(data,0,j)))throw new AssertionError();
        }
    }
}
