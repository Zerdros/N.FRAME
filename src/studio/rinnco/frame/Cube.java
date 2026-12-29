package studio.rinnco.frame;

import java.io.*;
import java.nio.*;


// Red changes fastest in a .cube. Resample once, off the rendering thread.
final class Cube {
    final int size;
    final ByteBuffer packed,bytes;
    Cube(InputStream input)throws IOException{
        int n=0,count=0;
        float[] data=null;
        try(BufferedReader in=new BufferedReader(new InputStreamReader(input,"UTF-8"))){
            String line;
            while((line=in.readLine())!=null){
                int comment=line.indexOf('#');
                if(comment>=0)line=line.substring(0,comment);
                line=line.trim();
                if(line.isEmpty()||line.startsWith("TITLE"))continue;
                String[] parts=line.split("\\s+");
                if(parts[0].equals("LUT_3D_SIZE")&&data==null){
                    n=Integer.parseInt(parts[1]);
                    if(n<2||n>65)throw new IOException("size");
                    data=new float[n*n*n*3];continue;
                }
                if(parts[0].equals("DOMAIN_MIN")||parts[0].equals("DOMAIN_MAX")){
                    float expected=parts[0].endsWith("MAX")?1:0;
                    for(int i=1;i<=3;i++)if(Float.parseFloat(parts[i])!=expected)throw new IOException("domain");
                    continue;
                }
                if(data==null||parts.length!=3||count>=data.length)throw new IOException("rows");
                for(String part:parts){
                    float value=Float.parseFloat(part);
                    if(!Float.isFinite(value))throw new IOException("number");
                    data[count++]=value;
                }
            }
        }
        if(data==null||count!=data.length)throw new IOException("truncated");
        size=n;
        packed=ByteBuffer.allocateDirect(33*33*33*4).order(ByteOrder.nativeOrder());
        bytes=ByteBuffer.allocateDirect(packed.capacity());
        for(int g=0;g<33;g++)for(int b=0;b<33;b++)for(int r=0;r<33;r++){
            float x=r*(n-1)/32f,y=g*(n-1)/32f,z=b*(n-1)/32f;
            int word=3<<30;
            for(int c=0;c<3;c++){
                float value=0;
                for(int k=0;k<8;k++){
                    int i=k&1,j=(k>>1)&1,h=k>>2;
                    int index=Math.min(n-1,(int)x+i)+n*(Math.min(n-1,(int)y+j)+n*Math.min(n-1,(int)z+h));
                    value+=data[index*3+c]*weight(x,i)*weight(y,j)*weight(z,h);
                }
                word|=Math.round(1023*Looks.clamp(value))<<(10*c);
                bytes.put((byte)Looks.channel(value));
            }
            bytes.put((byte)255);packed.putInt(word);
        }
        bytes.flip();packed.flip();
    }
    private static float weight(float x,int high){return high==1?x-(int)x:1-(x-(int)x);}
}
