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
        return grade(k,r,g,b,false);
    }
    private static int grade(int k,float r,float g,float b,boolean ten){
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
        if(k!=0){
            // Preserve a neutral black and ease stylized tints out of specular whites.
            float tint=soft(l/.16f)*soft((1-l)/.22f);
            // Smooth the transition into bright skin and protect low-light colour.
            float skin=soft((r-g)*9)*soft((g-b)*12)*mid;
            if(k!=5&&k!=8&&k!=9&&k!=11&&k!=12){
                tint*=1-.72f*skin;
                s=mix(s,1,.48f*skin);
            }
            cr*=tint;cg*=tint;cb*=tint;
            y=mix(l,y,soft(l/.16f)*soft((1-l)/.19f));
            // Reduce chroma as a unit at gamut boundaries to preserve hue.
            float top=Math.max(r,Math.max(g,b))-l;
            float bottom=l-Math.min(r,Math.min(g,b));
            if(top>0)s=Math.min(s,(1-y-Math.max(cr,Math.max(cg,cb)))/top);
            if(bottom>0)s=Math.min(s,(y+Math.min(cr,Math.min(cg,cb)))/bottom);
            s=Math.max(0,s);
        }
        float red=y+(r-l)*s+cr,green=y+(g-l)*s+cg,blue=y+(b-l)*s+cb;
        if(ten)return Math.round(1023*clamp(red)) | Math.round(1023*clamp(green))<<10
            | Math.round(1023*clamp(blue))<<20 | 3<<30;
        return channel(red)<<16 | channel(green)<<8 | channel(blue);
    }

    private static class Cache {
        static final ByteBuffer table=generate(false).asReadOnlyBuffer();
    }
    static ByteBuffer atlas(){return Cache.table.duplicate();}
    private static class Cache10 {
        static final ByteBuffer table=generate(true).asReadOnlyBuffer();
    }
    static ByteBuffer atlas10(){return Cache10.table.duplicate().order(java.nio.ByteOrder.nativeOrder());}
    private static ByteBuffer generate(boolean ten){
        ByteBuffer data=ByteBuffer.allocateDirect(WIDTH*HEIGHT*4);
        for(int k=0;k<names.length;k++)for(int g=0;g<N;g++)for(int b=0;b<N;b++)for(int r=0;r<N;r++){
            if(ten){
                data.order(java.nio.ByteOrder.nativeOrder()).putInt(grade(k,r/32f,g/32f,b/32f,true));
                continue;
            }
            int rgb=grade(k,r/32f,g/32f,b/32f);
            data.put((byte)(rgb>>16)).put((byte)(rgb>>8)).put((byte)rgb).put((byte)255);
        }
        return data.flip();
    }
}
