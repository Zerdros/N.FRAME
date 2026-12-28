package studio.rinnco.frame;

import java.nio.ByteBuffer;

// Android exposes HEVC codec-specific data as Annex B VPS/SPS/PPS in csd-0.
// Parse bit depths from the SPS: a Main10 profile label alone can carry 8-bit data.
final class Hevc {
    private final byte[] rbsp;
    private int pos;
    private Hevc(byte[] data){rbsp=data;}
    private int bits(int count){
        int n=0;
        for(int i=0;i<count;i++){
            n=(n<<1)|((rbsp[pos/8]>>(7-pos%8))&1);
            pos++;
        }
        return n;
    }
    private int ue(){
        int zeros=0;
        while(bits(1)==0)if(++zeros>25)throw new IllegalArgumentException();
        return (1<<zeros)-1+bits(zeros);
    }
    private boolean valid(int width,int height){
        pos=4;
        int layers=bits(3);
        pos++; // temporal nesting
        pos+=3;
        int profile=bits(5);
        int compat=bits(32);
        if(profile!=2 && (compat&(1<<29))==0)return false;
        pos+=48+8;
        int skip=0;
        for(int i=0;i<layers;i++)skip+=bits(1)*88+bits(1)*8;
        if(layers>0)pos+=(8-layers)*2;
        pos+=skip;
        ue();
        if(ue()!=1)return false; // 4:2:0
        int w=ue(),h=ue();
        if(bits(1)!=0){w-=2*(ue()+ue());h-=2*(ue()+ue());}
        return w==width && h==height && ue()==2 && ue()==2;
    }
    static boolean main10Uhd(ByteBuffer input){return main10(input,3840,2160);}
    static boolean main10(ByteBuffer input,int width,int height){
        if(input==null)return false;
        ByteBuffer b=input.duplicate();
        try{
            for(int i=b.position();i+5<b.limit();i++){
                if(b.get(i)!=0||b.get(i+1)!=0||b.get(i+2)!=1||((b.get(i+3)>>1)&63)!=33)continue;
                ByteBuffer data=ByteBuffer.allocate(512);
                int zeros=0;
                for(int j=i+5;j<b.limit() && data.hasRemaining();j++){
                    byte v=b.get(j);
                    if(zeros>=2 && v==1)break;
                    if(zeros>=2 && v==3){zeros=0;continue;}
                    data.put(v);zeros=v==0?zeros+1:0;
                }
                return new Hevc(java.util.Arrays.copyOf(data.array(),data.position())).valid(width,height);
            }
        }catch(RuntimeException malformed){return false;}
        return false;
    }
}
