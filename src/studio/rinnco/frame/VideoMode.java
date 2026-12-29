package studio.rinnco.frame;

final class VideoMode {
    static final int[] rates={24,30,60};
    static int nextRate(int current,boolean ten,String[] errors){
        int count=ten?3:2;
        int start=current==24?0:current==30?1:2;
        for(int step=1;step<=count;step++){
            int i=(start+step)%count;
            if(!ten||errors==null||errors[i]==null)return rates[i];
        }
        return current;
    }
    // A fixed AE range wins. For 60 only, accept the tightest advertised
    // range ending at 60. A lower actual recording rate is reported separately.
    static boolean betterRange(int target,int lower,int upper,int best){
        return upper==target && lower>best && lower<=upper && (lower==upper||target==60);
    }
    static int retryRate(int failed,String[] problems){
        if(failed==60 && (problems==null||problems[1]==null))return 30;
        if(failed!=24 && (problems==null||problems[0]==null))return 24;
        return 0;
    }
    static int outputRate(int width,int fps,boolean high){
        if(!high||fps>60)return bitrate(fps);
        if(width==3840)return fps==60?160000000:fps==30?120000000:100000000;
        return fps==60?100000000:fps==30?60000000:50000000;
    }
    static int bitrate(int fps){return fps==60?80000000:fps==30?50000000:40000000;}
    static boolean fastEnough(long ns,int fps){
        return ns==0 || ns*fps<=1002000000L;
    }
    static int quadrant(int previous,int degrees){
        int next=((degrees+45)/90*90)%360;
        return Math.abs((degrees-next+540)%360-180)<=32?next:previous;
    }
    static int mediaAngle(int preview,int tilt,boolean front){
        return (preview+(front?-tilt:tilt)+360)%360;
    }
    static int orientation(int sensor,int display,boolean front,boolean landscape,int correction){
        int angle=(sensor+(front?display:-display)+360)%360;
        // A sideways sensor frame needs opposite aspect in a portrait window.
        if((angle%180==0)!=landscape)angle=(angle+(front?270:90))%360;
        int offset=correction==1?270:correction==2?90:correction==3?180:0;
        return (angle+offset)%360;
    }
}
