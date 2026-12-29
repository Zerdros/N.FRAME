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
        ByteBuffer ten=Looks.atlas10();
        assert ten.remaining()==table.remaining();
        for(int i=0;i<33;i++){
            int pos=4*(i*1089+i*33+i);
            int packed=ten.getInt(pos);
            for(int shift=0;shift<=20;shift+=10)
                assert ((packed>>>shift)&1023)==Math.round(1023*i/32f);
        }
        ByteBuffer other=Looks.atlas();
        assert table.isReadOnly() && other.isReadOnly();
        other.position(10);
        assert table.position()==0;
        if(args.length>0){
            byte[] data=new byte[table.remaining()];
            table.get(data);
            java.nio.file.Files.write(java.nio.file.Paths.get(args[0]),data);
        }
        System.out.println("LUT atlas, neutral blacks and cache OK");
    }
}
