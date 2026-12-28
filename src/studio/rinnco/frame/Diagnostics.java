package studio.rinnco.frame;

import android.content.*;
import android.os.*;
import java.util.concurrent.*;

// One opt-in foreground session, held in memory across camera and orientation changes.
final class Diagnostics {
    static volatile Diagnostics active;
    private static Diagnostics last;
    private final long start=SystemClock.elapsedRealtime();
    private final SessionLog log=new SessionLog(0,android.os.Process.getElapsedCpuTime());
    private final Context app;
    private final ScheduledExecutorService sampler=Executors.newSingleThreadScheduledExecutor();
    volatile int frames,submitted;
    private Diagnostics(Context app){
        this.app=app;
        log.add(0,"N.FRAME 0.7 / "+Build.MANUFACTURER+" "+Build.MODEL+" API="+Build.VERSION.SDK_INT+
            " SoC="+Build.SOC_MODEL+" cores="+Runtime.getRuntime().availableProcessors());
        log.add(0,"CPU is app process time (100% = one core). thermal=Android status 0..6. Battery temperature is not CPU temperature.");
    }
    static synchronized void begin(Context c){
        if(last!=null)return;
        Diagnostics d=new Diagnostics(c.getApplicationContext());
        last=active=d;
        d.sampler.scheduleAtFixedRate(d::sample,2,2,TimeUnit.SECONDS);
        d.sampler.schedule(()->stop(d,"limit"),15,TimeUnit.MINUTES);
    }
    private long ms(){return SystemClock.elapsedRealtime()-start;}
    private void sample(){
        try{
            PowerManager power=app.getSystemService(PowerManager.class);
            Intent b=app.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            String battery="";
            if(b!=null){
                if(b.hasExtra(BatteryManager.EXTRA_TEMPERATURE))
                    battery+=" battery_C="+b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)/10.0;
                battery+=" charge="+b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)+"/"+b.getIntExtra(BatteryManager.EXTRA_SCALE,-1)
                    +" plugged="+b.getIntExtra(BatteryManager.EXTRA_PLUGGED,-1);
            }
            Runtime r=Runtime.getRuntime();
            String metrics="thermal="+power.getCurrentThermalStatus()+" power_save="+power.isPowerSaveMode()
                +" java_KiB="+(r.totalMemory()-r.freeMemory())/1024+" native_KiB="+Debug.getNativeHeapAllocatedSize()/1024+battery;
            synchronized(Diagnostics.class){
                if(active==this)log.sample(ms(),android.os.Process.getElapsedCpuTime(),frames,submitted,metrics);
            }
        }catch(RuntimeException e){event("sample_error="+e.getClass().getSimpleName());}
    }
    static synchronized void event(String s){
        if(active!=null)active.log.add(active.ms(),s);
    }
    static synchronized void stop(Diagnostics d,String why){
        if(d==null||active!=d)return;
        d.log.add(d.ms(),"end="+why+" frames="+d.frames+" submitted="+d.submitted);
        active=null;
        d.sampler.shutdownNow();
    }
    static synchronized boolean exists(){return last!=null;}
    static synchronized void clear(){stop(active,"delete");last=null;}
    static synchronized String report(){return last==null?null:last.log.report();}
}
