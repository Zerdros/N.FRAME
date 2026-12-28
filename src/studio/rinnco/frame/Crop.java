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
    // Recover the producer crop in sensor axes. Camera2 can attach a quarter
    // turn to SurfaceTexture. Our UV mapping and MP4 hint already rotate it.
    static void sensorAxes(float[] m){
        if(Math.abs(m[4])<=Math.abs(m[0]))return;
        m[12]+=Math.min(0f,m[4]);
        m[13]+=Math.max(0f,m[1]);
        m[0]=Math.abs(m[4]);m[5]=-Math.abs(m[1]);
        m[1]=m[4]=0;
    }
    static void adjust(float[] m,int correction){
        int turns=correction==1?3:correction==2?1:2;
        for(int i=0;i<turns;i++){
            for(int j=0;j<2;j++){
                float x=m[j];m[12+j]+=x;m[j]=m[4+j];m[4+j]=-x;
            }
        }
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
