package studio.rinnco.frame;

final class Crop {
    static final String[] names={"16:9","1:1","4:3","16:3"};
    final int w,h;
    final float x,y;
    Crop(int width,int mode){
        int height=width*9/16;
        w=mode==1?height:mode==2?height*4/3:width;
        h=mode==3?width*3/16:height;
        x=(float)w/width;
        y=(float)h/height;
    }
    // Output coordinates to camera coordinates, before the SurfaceTexture matrix.
    float[] uv(int degrees,boolean invertY){
        float[] p=new float[8];
        for(int i=0;i<4;i++){
            float a=(i%2)-.5f,b=(i/2)-.5f;
            if(invertY)b=-b;
            for(int j=0;j<degrees;j+=90){float t=a;a=-b;b=t;}
            p[2*i]=.5f+a*x;
            p[2*i+1]=.5f+b*y;
        }
        return p;
    }
}
