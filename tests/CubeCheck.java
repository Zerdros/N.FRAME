package studio.rinnco.frame;

import java.io.*;
import java.util.zip.*;

class CubeCheck {
    public static void main(String[] args)throws Exception{
        String identity="LUT_3D_SIZE 2\n0 0 0\n1 0 0\n0 1 0\n1 1 0\n0 0 1\n1 0 1\n0 1 1\n1 1 1\n";
        Cube cube=new Cube(new ByteArrayInputStream(identity.getBytes()));
        for(int i=0;i<cube.packed.capacity();i+=4)
            assert cube.packed.getInt(i)==Looks.atlas10().getInt(i);
        try{
            new Cube(new ByteArrayInputStream(identity.replace("1 1 1","1 NaN 1").getBytes()));
            throw new AssertionError("invalid input");
        }catch(IOException expected){}
        for(String file:args)try(ZipFile zip=new ZipFile(file)){
            for(ZipEntry entry:java.util.Collections.list(zip.entries())){
                Cube c=new Cube(zip.getInputStream(entry));
                assert c.size==33;
            }
        }
        System.out.println("Cube import, resampling, RGB order and malformed data OK");
    }
}
