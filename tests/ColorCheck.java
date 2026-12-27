package studio.rinnco.frame;

import java.nio.*;
import java.util.*;

class ColorCheck {
    public static void main(String[] args) throws Exception {
        ByteBuffer table=Looks.atlas();
        assert table.remaining()==33*33*33*13*4;
        Set<Integer> distinct=new HashSet<>();
        for(int k=0;k<Looks.names.length;k++){
            int fingerprint=1;
            for(int r=0;r<33;r++)for(int g=0;g<33;g++)for(int b=0;b<33;b++){
                int pos=4*((k*33+g)*1089+b*33+r);
                int rgb=table.getInt(pos)>>>8;
                assert rgb==Looks.grade(k,r/32f,g/32f,b/32f);
                assert (table.get(pos+3)&255)==255;
                if(k==0)assert rgb==(Math.round(255*r/32f)<<16|Math.round(255*g/32f)<<8|Math.round(255*b/32f));
                if(k==8 || ((k==5||k==9)&&Math.max(r,Math.max(g,b))<=1))
                    assert rgb>>16==(rgb&255) && (rgb>>8&255)==(rgb&255);
                fingerprint=31*fingerprint+rgb;
            }
            assert distinct.add(fingerprint);
        }
        ByteBuffer patch=ByteBuffer.allocate(16);
        patch.putInt(0xff).putInt(0x808080ff).putInt(0xffffffff).putInt(0xff0000ff);
        int[] bins=Looks.histogram(patch);
        assert bins[0]==1 && bins[32]==1 && bins[63]==1 && bins[13]==1;
        assert Arrays.stream(bins).sum()==4;
        if(args.length>0){
            byte[] data=new byte[table.remaining()];
            table.get(data);
            java.nio.file.Files.write(java.nio.file.Paths.get(args[0]),data);
        }
        System.out.println("LUT atlas, neutral blacks and luma bins OK");
    }
}
