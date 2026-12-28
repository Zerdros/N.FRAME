package studio.rinnco.frame;

import java.nio.ByteBuffer;

// Each 33x33 tile is an RG slice. Blue slices run across, presets down.
final class Looks {
    static final String[] names={"Original","Tokyo ’98","Industrial","Nostalgia","Dread",
        "Night Vision","Bleach","Midnight","Mono","Redshift","Lucid","Signal","Phantom"};
    static final int N=33, WIDTH=N*N, HEIGHT=N*names.length;
    static float clamp(float x){return Math.max(0,Math.min(1,x));}
    static float soft(float x){x=clamp(x);return x*x*(3-2*x);}
    static float mix(float a,float b,float t){return a+(b-a)*t;}
    static int channel(float x){return Math.round(255*clamp(x));}

    static int grade(int k,float r,float g,float b){
        float l=.2126f*r+.7152f*g+.0722f*b;
        float mid=4*l*(1-l), dark=(1-l)*(1-l), light=l*l;
        float y=l,s=1,cr=0,cg=0,cb=0;
        switch(k){
            case 1:
                y=.055f+.89f*l; s=.73f;
                cr=.038f*light-.026f*dark; cg=.028f*dark+.01f*mid; cb=-.055f*light; break;
            case 2:
                y=1.09f*l-.065f; s=.51f;
                cr=-.064f*mid; cg=.012f*mid; cb=.087f*mid+.018f*light; break;
            case 3:
                y=.082f+.92f*l-.09f*light; s=.68f;
                cr=.074f*mid+.05f*light; cg=.013f*mid; cb=-.075f*mid-.083f*light; break;
            case 4:
                y=.97f*l-.038f; s=.54f;
                cr=.016f*mid+.033f*light; cg=.078f*mid; cb=-.105f*mid-.123f*light; break;
            case 5:
            case 9:
                // Keep deep shadows neutral and make the tint stronger in brighter areas.
                float t=soft((l-.105f)/.535f);
                s=0;
                cr=t*l*(k==5?-.72f:.97f); cg=t*l*(k==5?.56f:-.55f);
                cb=t*l*(k==5?-.59f:-.83f); break;
            case 6:
                y=mix(l,soft(l),.68f)*1.08f-.035f; s=.35f; break;
            case 7:
                y=.9f*l-.02f; s=.86f;
                cr=-.073f*mid;cg=-.006f*mid;cb=.145f*mid+.08f*light;break;
            case 8:
                y=mix(l,soft(l),.54f);s=0;break;
            case 10:
                y=.105f+.82f*l;s=.57f;
                cr=.046f*mid+.038f*light;cg=-.009f*mid;cb=.045f*dark+.054f*mid;break;
            case 11:
                s=soft((Math.min(r,g)-b-.04f)*4)*soft(1.3f-Math.abs(r-g)*3);break;
            case 12:
                y=1.05f*l-.034f;s=.1f+.79f*soft((Math.max(r-Math.max(g,b),Math.min(g,b)-r)-.02f)*3.5f);
                cb=.029f*mid;break;
        }
        return channel(y+(r-l)*s+cr)<<16 | channel(y+(g-l)*s+cg)<<8 | channel(y+(b-l)*s+cb);
    }

    static ByteBuffer atlas(){
        ByteBuffer data=ByteBuffer.allocateDirect(WIDTH*HEIGHT*4);
        for(int k=0;k<names.length;k++)for(int g=0;g<N;g++)for(int b=0;b<N;b++)for(int r=0;r<N;r++){
            int rgb=grade(k,r/32f,g/32f,b/32f);
            data.put((byte)(rgb>>16)).put((byte)(rgb>>8)).put((byte)rgb).put((byte)255);
        }
        return data.flip();
    }

    static int[] histogram(ByteBuffer pixels){
        int[] bins=new int[64];
        for(int i=0;i<pixels.limit();i+=4){
            int y=54*(pixels.get(i)&255)+183*(pixels.get(i+1)&255)+19*(pixels.get(i+2)&255);
            bins[y>>10]++;
        }
        return bins;
    }
}
