package studio.rinnco.frame;

// Eight-bit fallback: independent log transfer function, applied to each linear RGB channel.
final class Grade {
    static final int STANDARD=0, FLAT=1, LOG=2;
    static final String[] names={"Standard","Flat","N-Log N.F"};
    static boolean logFile(int technical,int look,float amount,boolean monitor){
        return monitor||technical==0&&fileLook(look,amount,false)==0;
    }
    static int fileLook(int look,float strength,boolean previewOnly){
        return previewOnly || strength<=0 ? 0 : look;
    }
    static double encode(double linear){
        return .08+.82*Math.log1p(15*linear)/Math.log(16);
    }
    static double decode(double code){
        return Math.max(0,Math.min(1,Math.expm1((code-.08)*Math.log(16)/.82)/15));
    }
    static double to709(double code){
        double x=decode(code);
        return x<.018 ? 4.5*x : 1.099*Math.pow(x,.45)-.099;
    }
    static float[] points(int max){
        int n=Math.min(128,max);
        float[] p=new float[n*2];
        for(int i=0;i<n;i++){
            double t=(double)i/(n-1);
            p[i*2]=(float)(t*t);
            p[i*2+1]=(float)encode(t*t);
        }
        return p;
    }
    static boolean matches(float[] p){
        if(p.length<4||p[0]!=0||p[p.length-2]!=1)return false;
        int j=2;
        for(int k=0;k<=32;k++){
            double x=k/32.;
            while(j+2<p.length && p[j]<x)j+=2;
            if(p[j]<=p[j-2])return false;
            double y=p[j-1]+(p[j+1]-p[j-1])*(x-p[j-2])/(p[j]-p[j-2]);
            if(!Double.isFinite(y)||Math.abs(y-encode(x))>.025)return false;
        }
        return true;
    }
}
