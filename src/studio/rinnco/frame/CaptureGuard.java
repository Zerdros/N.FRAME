package studio.rinnco.frame;

// Reserve space for outstanding codec buffers, the MP4 index and filesystem lag.
final class CaptureGuard {
    static final long MIB=1024L*1024;
    static boolean low(long bytes,int bitrate,boolean starting){
        long margin=64*MIB+(long)bitrate*(starting?8:4)/8;
        return bytes>=0 && bytes<margin;
    }
    static String audioWarning(boolean expected,boolean track,long videoUs,long audioUs){
        if(!expected)return "";
        if(!track)return " · нет аудиодорожки";
        if(videoUs<=0||audioUs<=0)return "";
        long delta=Math.abs(videoUs-audioUs);
        return delta>250000?" · разница дорожек "+delta/1000+" мс":"";
    }
    static boolean stalled(long now,long last){return now-last>=5000;}
    static int stripRows(int height){
        // Keep the staging bitmap and byte buffer under 2 MiB each at UHD.
        for(int rows=Math.min(128,height);rows>1;rows--)if(height%rows==0)return rows;
        return 1;
    }
}
