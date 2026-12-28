package studio.rinnco.frame;

import java.util.Locale;

final class SessionLog {
    private final StringBuilder rows=new StringBuilder();
    private long time,cpu;
    private int frames,submitted;
    SessionLog(long time,long cpu){
        this.time=time;
        this.cpu=cpu;
    }
    void add(long ms,String line){
        if(rows.length()<240000)rows.append(ms).append(" ms  ").append(line).append('\n');
        else if(rows.length()<240020)rows.append("REPORT TRUNCATED AT SIZE LIMIT\n");
    }
    void sample(long ms,long elapsedCpu,int total,int encoded,String metrics){
        long dt=ms-time;
        if(dt<=0)return;
        add(ms,String.format(Locale.ROOT,"cpu_pct_1core=%.1f input_fps=%.2f submitted_fps=%.2f interval_ms=%d ",
            100.0*(elapsedCpu-cpu)/dt,1000.0*(total-frames)/dt,1000.0*(encoded-submitted)/dt,dt)+metrics);
        time=ms;cpu=elapsedCpu;frames=total;submitted=encoded;
    }
    String report(){return rows.toString();}
}
