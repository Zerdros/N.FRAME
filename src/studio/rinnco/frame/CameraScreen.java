package studio.rinnco.frame;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import static android.Manifest.permission.*;

public class CameraScreen extends Activity implements SurfaceHolder.Callback {
    static final int RED=0xffff4137, WHITE=0xfff6f5f2, GREY=0xffa4a4ab;
    static final String[] looks={"Original","Flat","Signal","Phantom","Redshift","Night Vision"};
    HandlerThread thread=new HandlerThread("Capture");
    Handler worker;
    Engine engine;
    volatile int iso,shutter=48,look;
    volatile float zoom=1,focus=-1,amount=.7f;
    volatile boolean monitor,wb;
    int mode,width=1920,fps=24;
    boolean front,sound,grid=true,resumed,live,rec,busy,land;
    Uri last;
    SurfaceView view;
    FrameLayout stage;
    LinearLayout root,settings,manual,lenses,controls,header;
    TextView timer,message;
    View guide,take;
    long start;
    int dp(int d){return Math.round(d*getResources().getDisplayMetrics().density);}
    LinearLayout row(LinearLayout parent,int height){
        LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER);
        parent.addView(l,-1,dp(height));return l;
    }
    void add(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(0,-1,1));}
    TextView text(String s,int size,int color){
        TextView t=new TextView(this);t.setGravity(Gravity.CENTER);t.setText(s);t.setTextColor(color);
        t.setTextSize(size);t.setTypeface(Typeface.MONOSPACE);return t;
    }
    TextView key(LinearLayout l,String s,int color,Runnable r){
        TextView t=text(s,12,color);t.setOnClickListener(v->{if(!busy&&!rec)r.run();});add(l,t);return t;
    }
    View logo(){
        return new View(this){
            final int[][] letters={{17,25,25,21,19,19,17},{0,0,0,0,0,0,4},{31,16,16,30,16,16,16},
                {30,17,17,30,20,18,17},{14,17,17,31,17,17,17},{17,27,21,21,17,17,17},{31,16,16,30,16,16,31}};
            protected void onDraw(Canvas c){
                Paint p=new Paint(1);p.setColor(WHITE);
                float unit=Math.min(getWidth()/46f,dp(3));
                for(int i=0;i<7;i++)for(int y=0;y<7;y++)for(int x=0;x<5;x++)
                    if((letters[i][y]&(16>>x))!=0)c.drawCircle(dp(8)+(6*i+x)*unit,getHeight()/2f+(y-3)*unit,unit*.39f,p);
            }
        };
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        if(b!=null){
            mode=b.getInt("mode");width=b.getInt("width");fps=b.getInt("fps");
            front=b.getBoolean("front");sound=b.getBoolean("sound");look=b.getInt("look");
            amount=b.getFloat("amount");monitor=b.getBoolean("monitor");grid=b.getBoolean("grid");
            iso=b.getInt("iso");shutter=b.getInt("shutter");wb=b.getBoolean("wb");
            focus=b.getFloat("focus");zoom=b.getFloat("zoom");
            if(b.getString("last")!=null)last=Uri.parse(b.getString("last"));
        }
        thread.start();worker=new Handler(thread.getLooper());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        land=getResources().getConfiguration().orientation==2;
        root=new LinearLayout(this);root.setOrientation(1);root.setBackgroundColor(0xff09090a);
        root.setOnApplyWindowInsetsListener((v,i)->{
            Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(a.left+dp(4),a.top,a.right+dp(4),a.bottom);return i;});
        setContentView(root);
        LinearLayout panel=root;
        if(land){
            root.setOrientation(0);
            panel=new LinearLayout(this);panel.setOrientation(1);
        }
        header=row(panel,land?38:50);add(header,logo());timer=text("●  STANDBY",12,RED);add(header,timer);
        settings=row(panel,42);
        stage=new FrameLayout(this);
        if(land){add(root,stage);root.addView(panel,dp(320),-1);}
        else root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        view=new SurfaceView(this);view.getHolder().addCallback(this);
        stage.addView(view,new FrameLayout.LayoutParams(1,1,Gravity.CENTER));
        guide=new View(this){
            protected void onDraw(Canvas c){
                if(!grid)return;
                Paint p=new Paint();p.setColor(0x66ffffff);p.setStrokeWidth(1.5f);
                for(int i=1;i<=2;i++){
                    float x=getWidth()*i/3f,y=getHeight()*i/3f;
                    c.drawLine(x,0,x,getHeight(),p);c.drawLine(0,y,getWidth(),y,p);
                }
            }
        };
        stage.addView(guide,new FrameLayout.LayoutParams(1,1,Gravity.CENTER));
        stage.addOnLayoutChangeListener((v,a,d,c,e,f,g,h,i)->fit());
        stage.setOnClickListener(v->{grid=!grid;guide.invalidate();});
        message=text("Открываю камеру…",14,WHITE);
        message.setBackgroundColor(0xee19191c);message.setPadding(dp(12),dp(15),dp(12),dp(15));
        message.setOnClickListener(v->{
            if(rec||busy)return;
            if(!allowed(CAMERA))startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));
            else{width=1920;fps=24;front=false;reset();restart();}
        });
        stage.addView(message,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        lenses=row(panel,44);manual=row(panel,52);
        controls=row(panel,land?70:88);
        key(controls,"▶ ФАЙЛ",WHITE,this::play);
        key(controls,"ФОТО",WHITE,()->{if(live){lock();worker.post(engine::photo);}});
        take=new View(this){
            protected void onDraw(Canvas c){
                float x=getWidth()/2f,y=getHeight()/2f,r=Math.min(x,y)-dp(4);
                Paint p=new Paint(1);p.setColor(WHITE);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(2));
                c.drawCircle(x,y,r,p);p.setStyle(Paint.Style.FILL);p.setColor(RED);
                if(rec)c.drawRoundRect(x-r*.44f,y-r*.44f,x+r*.44f,y+r*.44f,dp(4),dp(4),p);
                else c.drawCircle(x,y,r-dp(5),p);
            }
        };
        take.setContentDescription("Запись видео");add(controls,take);
        take.setOnClickListener(v->{
            if(!live||busy)return;
            lock();Engine current=engine;
            if(rec)worker.post(current::stop);
            else worker.post(()->current.start(sound&&allowed(RECORD_AUDIO)));
        });
        key(controls,"ЦВЕТ",WHITE,this::color);
        key(controls,"⇄",WHITE,()->{front=!front;reset();restart();}).setTextSize(25);
        refresh();
        if(!allowed(CAMERA))requestPermissions(new String[]{CAMERA},1);
    }
    void reset(){zoom=1;iso=0;focus=-1;wb=false;}
    void fit(){
        Crop c=new Crop(width,mode);
        float ratio=land?(float)c.w/c.h:(float)c.h/c.w;
        int w=Math.min(stage.getWidth(),Math.round(stage.getHeight()*ratio)),h=Math.round(w/ratio);
        if(w<2||h<2)return;
        for(View v:new View[]{view,guide})if(v.getLayoutParams().width!=w||v.getLayoutParams().height!=h)
            v.setLayoutParams(new FrameLayout.LayoutParams(w,h,Gravity.CENTER));
    }
    void choose(String title,String[] names,int selected,java.util.function.IntConsumer done){
        new AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(names,selected,(d,n)->{
            d.dismiss();done.accept(n);
        }).show();
    }
    void update(){refresh();if(engine!=null)worker.post(engine::apply);}
    void refresh(){
        settings.removeAllViews();manual.removeAllViews();lenses.removeAllViews();
        key(settings,width==1920?"FHD":"4K",WHITE,()->{width=5760-width;restart();});
        key(settings,fps+" FPS",WHITE,()->{fps=54-fps;restart();});
        key(settings,Crop.names[mode],RED,()->choose("Формат кадра",Crop.names,mode,n->{mode=n;restart();}));
        key(settings,sound?"ЗВУК +":"БЕЗ ЗВ.",sound?WHITE:GREY,()->{
            if(!sound&&!allowed(RECORD_AUDIO))requestPermissions(new String[]{RECORD_AUDIO},2);
            else{sound=!sound;refresh();}
        });
        key(settings,"SDR",GREY,this::color);
        for(float z:front?new float[]{1,2}:new float[]{.6f,1,3}){
            TextView t=key(lenses,(z==.6f?"0.6":""+(int)z)+"×",zoom==z?0xff111111:WHITE,()->{zoom=z;update();});
            if(z==zoom){
                GradientDrawable g=new GradientDrawable();g.setColor(WHITE);g.setCornerRadius(dp(24));t.setBackground(g);
            }
        }
        key(lenses,looks[look]+(monitor?"\nVIEW":""),look==0?GREY:RED,this::color);
        key(manual,"ISO\n"+(iso==0?"AUTO":iso),WHITE,()->{
            int[] a={0,50,100,200,400,800,1600,3200};
            choose("ISO и выдержка",new String[]{"Авто","50","100","200","400","800","1600","3200"},-1,n->{iso=a[n];update();});
        });
        key(manual,"SHUTTER\n"+(iso==0?"AUTO":"1/"+shutter),WHITE,()->{
            int[] a={0,48,60,96,120,250,500,1000};
            choose("Выдержка",new String[]{"Авто","1/48","1/60","1/96","1/120","1/250","1/500","1/1000"},-1,n->{
                if(n==0)iso=0;else{if(iso==0)iso=100;shutter=a[n];}update();
            });
        });
        key(manual,"WB\n"+(wb?"LOCK":"AUTO"),WHITE,()->{wb=!wb;update();});
        key(manual,"FOCUS\n"+(front?"FIX":focus<0?"AF":focus+" D"),WHITE,()->{
            if(front)return;
            choose("Фокус",new String[]{"Авто","∞","2 м","1 м","50 см","25 см","12.5 см"},-1,n->{
                focus=new float[]{-1,0,.5f,1,2,4,8}[n];update();
            });
        });
        fit();
    }
    void color(){
        LinearLayout box=new LinearLayout(this);box.setOrientation(1);box.setPadding(dp(18),0,dp(18),dp(12));
        TextView name=text(looks[look]+"   /   SDR",16,WHITE);box.addView(name,-1,dp(42));
        for(int i=0;i<2;i++){
            LinearLayout l=row(box,48);
            for(int j=0;j<3;j++){
                int k=i*3+j;
                key(l,looks[k],WHITE,()->{look=k;name.setText(looks[k]+"   /   SDR");refresh();});
            }
        }
        TextView value=text("Сила "+Math.round(amount*100)+"%",14,GREY);box.addView(value);
        SeekBar slider=new SeekBar(this);slider.setMax(100);slider.setProgress(Math.round(amount*100));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int n,boolean user){amount=n/100f;value.setText("Сила "+n+"%");}
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });box.addView(slider,-1,dp(44));
        CheckBox preview=new CheckBox(this);preview.setText("Только предпросмотр");preview.setChecked(monitor);
        preview.setOnCheckedChangeListener((v,on)->{monitor=on;refresh();});box.addView(preview);
        AlertDialog d=new AlertDialog.Builder(this).setView(box).setPositiveButton("Готово",null).create();
        d.getWindow().setGravity(Gravity.BOTTOM);d.getWindow().setDimAmount(0);d.show();
    }
    void play(){
        try{
            if(last==null)throw new ActivityNotFoundException();
            startActivity(new Intent(Intent.ACTION_VIEW,last).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        }catch(Exception e){toast("Снимки и видео сохраняются в DCIM/N.FRAME");}
    }
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    void lock(){busy=true;setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);}
    void recording(){rec=true;busy=false;start=SystemClock.elapsedRealtime();take.invalidate();tick();}
    void tick(){
        if(!rec)return;
        long s=(SystemClock.elapsedRealtime()-start)/1000;
        timer.setText(String.format(Locale.US,"● %02d:%02d:%02d",s/3600,s/60%60,s%60));
        timer.postDelayed(this::tick,500);
    }
    void saved(Uri u){
        runOnUiThread(()->{
            if(isDestroyed())return;
            if(u!=null)last=u;
            rec=busy=false;take.invalidate();timer.setText("●  STANDBY");
            toast(u==null?"Сохранение не удалось. Попробуй FHD, 16:9":"Сохранено в DCIM/N.FRAME");
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        });
    }
    boolean allowed(String permission){return checkSelfPermission(permission)==0;}
    void ready(){live=true;message.setVisibility(View.GONE);}
    void error(){live=false;message.setVisibility(View.VISIBLE);message.setText("Камера недоступна\nПовторить в FHD");}
    void shutdown(){live=false;if(engine!=null){worker.post(engine::close);engine=null;}}
    void restart(){shutdown();refresh();open();}
    void open(){
        if(engine!=null||!resumed)return;
        message.setVisibility(View.VISIBLE);
        if(!allowed(CAMERA)){message.setText("Разрешить доступ к камере");return;}
        message.setText("Открываю камеру…");
        SurfaceHolder holder=view.getHolder();
        if(holder.getSurface().isValid()&&view.getWidth()>1)
            engine=new Engine(this,holder.getSurface(),view.getWidth(),view.getHeight());
    }
    public void surfaceCreated(SurfaceHolder holder){open();}
    public void surfaceChanged(SurfaceHolder holder,int f,int w,int h){
        open();if(engine!=null){engine.w=w;engine.h=h;}
    }
    public void surfaceDestroyed(SurfaceHolder holder){shutdown();}
    @Override protected void onResume(){super.onResume();resumed=true;open();}
    @Override protected void onPause(){resumed=false;shutdown();super.onPause();}
    @Override protected void onDestroy(){worker.postDelayed(thread::quitSafely,1500);super.onDestroy();}
    @Override public void onRequestPermissionsResult(int n,String[] p,int[] g){
        super.onRequestPermissionsResult(n,p,g);
        if(n==2)sound=allowed(RECORD_AUDIO);
        refresh();open();
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);
        b.putInt("mode",mode);b.putInt("width",width);b.putInt("fps",fps);b.putInt("look",look);
        b.putFloat("amount",amount);b.putBoolean("monitor",monitor);b.putBoolean("front",front);
        b.putBoolean("sound",sound);b.putBoolean("grid",grid);b.putBoolean("wb",wb);
        b.putInt("iso",iso);b.putInt("shutter",shutter);b.putFloat("zoom",zoom);b.putFloat("focus",focus);
        if(last!=null)b.putString("last",last.toString());
    }
}
