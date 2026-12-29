package studio.rinnco.frame;

import java.io.*;
import java.util.Locale;

class GradeCheck {
    public static void main(String[] args)throws Exception{
        assert Grade.logFile(1,1,1,true);
        assert Grade.logFile(0,0,1,false);
        assert !Grade.logFile(1,0,0,false);
        assert !Grade.logFile(0,13,1,false);
        assert Grade.logFile(0,13,0,false);
        for(int max:new int[]{16,32,64,128,256}){
            float[] p=Grade.points(max);
            assert p.length==Math.min(128,max)*2;
            assert Grade.matches(p);
            for(int i=2;i<p.length;i+=2)assert p[i]>p[i-2] && p[i+1]>p[i-1];
        }
        assert !Grade.matches(new float[]{0,0,1,1});
        for(int i=0;i<4096;i++){
            double x=i/4095.;
            assert Math.abs(Grade.decode(Grade.encode(x))-x)<1e-10;
        }
        for(int k=0;k<Looks.names.length;k++){
            assert Grade.fileLook(k,1,true)==0;
            assert Grade.fileLook(k,.5f,false)==k;
            assert Grade.fileLook(k,0,false)==0;
        }
        if(args.length>0)try(PrintWriter out=new PrintWriter(args[0],"UTF-8")){
            out.println("TITLE \"N.FRAME N-Log v1 to BT.709 transfer only\"");
            out.println("LUT_1D_SIZE 4096");
            for(int i=0;i<4096;i++){
                double v=Grade.to709(i/4095.);
                out.printf(Locale.ROOT,"%.8f %.8f %.8f%n",v,v,v);
            }
        }
        System.out.println("Curve verification, inverse and LUT routing OK");
    }
}
