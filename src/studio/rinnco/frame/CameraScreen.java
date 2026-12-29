package studio.rinnco.frame;

import android.app.*;
import android.content.*;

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
    static final String[] looks=Looks.names;
    static final String[] grids={"Выкл.","3×3","4×4","Фи"};
    static final int[] levels={0,70,80,90,95,100};
    volatile boolean economy;
    volatile int profile;
    boolean ten,preferTen=true;
    OrientationEventListener orientation;
    volatile int tilt;
    int captureTilt;
    Runnable previewCards,showOutput;
    String logSource="…";
    volatile int zebra;
    int grid=1,frameGuide;
    final Runnable tickTask=this::tick;
    ImageView gallery;
    TextView indicators;
    HandlerThread thread=new HandlerThread("Capture");
    Handler worker;
    final HandlerThread controlsThread=new HandlerThread("Camera2");
    Handler camera;
    final java.util.concurrent.ExecutorService files=java.util.concurrent.Executors.newSingleThreadExecutor(
        r->new Thread(r,"Media files"));
    volatile Engine engine;
    final SwitchPlan changes=new SwitchPlan();
    final SwitchPlan.Gate gate=new SwitchPlan.Gate();
    final Handler main=new Handler(Looper.getMainLooper());
    final Map<String,String[]> capabilities=new java.util.concurrent.ConcurrentHashMap<>();
    static String configKey(boolean front,int width,int mode){return front+"/"+width+"/"+mode;}
    boolean retry,sized;
    final Map<LinearLayout,Integer> positions=new IdentityHashMap<>();
    volatile int iso,shutter=48,look;
    volatile float zoom=1,focus=-1,amount=.7f;
    volatile boolean monitor=true,wb;
    int correction;
    int mode,width=1920,fps=24;
    boolean front,sound,resumed,live,rec,busy,land;
    Uri last;
    String lastResult;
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
        int pos=positions.getOrDefault(l,l.getChildCount());
        TextView t;
        if(pos<l.getChildCount()){
            t=(TextView)l.getChildAt(pos);t.setText(s);t.setTextColor(color);
            if(l==lenses)t.setBackground(null);
        }else{t=text(s,12,color);add(l,t);}
        if(positions.containsKey(l))positions.put(l,pos+1);
        t.setOnClickListener(v->{if(!busy&&!rec)r.run();else toast(rec?"Сначала останови запись":"Дождись сохранения");});return t;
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
            preferTen=b.getBoolean("preferTen",true);lastResult=b.getString("lastResult");correction=b.getInt("correction");mode=b.getInt("mode");width=b.getInt("width");fps=b.getInt("fps");
            front=b.getBoolean("front");sound=b.getBoolean("sound");look=b.getInt("look");if(look>=looks.length)look=0;
            tech=b.getInt("tech");minimal=b.getBoolean("minimal",true);angle=b.getBoolean("angle");
            kelvin=b.getInt("kelvin");
            amount=b.getFloat("amount");monitor=b.getBoolean("monitor");grid=b.getInt("grid",1);
            zebra=b.getInt("zebra");economy=b.getBoolean("economy");profile=b.getInt("profile");ten=b.getBoolean("ten");
            iso=b.getInt("iso");shutter=b.getInt("shutter");wb=b.getBoolean("wb");
            focus=b.getFloat("focus");zoom=b.getFloat("zoom");
            if(b.getString("last")!=null)last=Uri.parse(b.getString("last"));
        }
        ten=profile==Grade.LOG;
        if(!ten)profile=Grade.STANDARD;
        orientation=new OrientationEventListener(this){
            public void onOrientationChanged(int degrees){
                if(degrees>=0)tilt=VideoMode.quadrant(tilt,degrees);
            }
        };
        controlsThread.start();camera=new Handler(controlsThread.getLooper());
        thread.start();worker=new Handler(thread.getLooper());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        land=getResources().getConfiguration().orientation==2;
        root=new LinearLayout(this);root.setOrientation(1);root.setBackgroundColor(0xff09090a);
        root.setOnApplyWindowInsetsListener((v,i)->{
            Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(a.left,a.top,a.right,a.bottom);return i;});
        setContentView(root);
        LinearLayout panel=root;
        if(land){
            root.setOrientation(0);
            panel=new LinearLayout(this);panel.setOrientation(1);
        }
        header=row(panel,land?42:46);header.setPadding(dp(6),0,dp(4),0);add(header,logo());timer=text("● 00:00:00",15,RED);add(header,timer);
        TextView tools=text("⚙",25,WHITE);tools.setContentDescription("Сетка, зебра и предпросмотр");
        tools.setOnClickListener(v->tools());header.addView(tools,dp(46),-1);
        if(land){rule(panel,1);settings=row(panel,50);}
        else panel.removeView(header);
        stage=new FrameLayout(this);
        if(land){add(root,stage);root.addView(panel,dp(320),-1);}
        else root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        view=new SurfaceView(this);view.getHolder().addCallback(this);
        stage.addView(view,new FrameLayout.LayoutParams(1,1,Gravity.CENTER));
        guide=new View(this){
            final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            protected void onDraw(Canvas c){
                int w=getWidth(),h=getHeight();
                paint.setColor(0x74ffffff);paint.setStrokeWidth(1.5f);
                if(assist==3&&wave!=null){
                    c.save();float scale=Math.min(w*.44f/128,h*.25f/64);
                    c.translate(w*.04f,h*.52f);c.scale(scale,scale);
                    paint.setColor(0xbb09090a);c.drawRect(0,0,128,65,paint);
                    paint.setColor(0x55ffffff);
                    for(int i=0;i<=64;i+=16)c.drawLine(0,i,128,i,paint);
                    paint.setColor(0x607dffbc);c.drawPoints(wave,paint);
                    c.restore();paint.setColor(0x74ffffff);
                }
                if(frameGuide!=0){
                    float ratio=frameGuide==1?1f:frameGuide==2?4f/3:2.39f;
                    if(w<h)ratio=1/ratio;
                    float fw=Math.min(w,h*ratio),fh=fw/ratio;
                    paint.setStyle(Paint.Style.STROKE);
                    c.drawRect((w-fw)/2,(h-fh)/2,(w+fw)/2,(h+fh)/2,paint);
                    paint.setStyle(Paint.Style.FILL);
                }
                int n=grid==2?4:3;
                if(grid!=0)for(int i=1;i<n;i++){
                    float f=grid==3?(i==1?.382f:.618f):(float)i/n;
                    c.drawLine(w*f,0,w*f,h,paint);c.drawLine(0,h*f,w,h*f,paint);
                }
                float r=Math.min(dp(30),Math.min(w,h)*.17f);
                paint.setColor(0xcaffffff);paint.setStrokeWidth(dp(1));
                for(int x:new int[]{-1,1})for(int y:new int[]{-1,1}){
                    float a=w*.5f+x*r,b=h*.5f+y*r*.7f;
                    c.drawLine(a,b,a-x*r*.28f,b,paint);c.drawLine(a,b,a,b-y*r*.28f,paint);
                }
            }
        };
        stage.addView(guide,new FrameLayout.LayoutParams(1,1,Gravity.CENTER));
        stage.addOnLayoutChangeListener((v,a,d,c,e,f,g,h,i)->fit());
        stage.setOnClickListener(v->{grid=grid==0?1:0;guide.invalidate();});
        lenses=new LinearLayout(this);lenses.setGravity(Gravity.CENTER);
        lenses.setBackground(pill(0xb5121213,24));lenses.setPadding(dp(3),dp(3),dp(3),dp(3));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(140),dp(46),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin=dp(land?9:162);stage.addView(lenses,lp);
        indicators=text("",10,WHITE);indicators.setBackground(pill(0x95000000,6));
        indicators.setOnClickListener(v->tools());
        FrameLayout.LayoutParams tag=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.RIGHT);
        tag.topMargin=dp(land?8:108);tag.rightMargin=dp(6);stage.addView(indicators,tag);
        message=text("Открываю камеру…",14,WHITE);
        message.setBackgroundColor(0xee19191c);message.setPadding(dp(12),dp(15),dp(12),dp(15));
        message.setOnClickListener(v->{
            if(rec||busy||!retry)return;
            if(!allowed(CAMERA))startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));
            else if(ten&&retryRate()!=0){fps=retryRate();restart();}
            else{width=1920;fps=24;mode=0;correction=0;front=false;ten=false;profile=Grade.STANDARD;reset();restart();}
        });
        stage.addView(message,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        if(land){rule(panel,1);manual=row(panel,55);}
        else{
            dock(header,true,48);
            settings=floatingBar(true,48,50);
            manual=floatingBar(false,60,88);
        }
        if(land){rule(panel,1);controls=row(panel,70);}
        else{controls=new LinearLayout(this);dock(controls,false,82);}
        gallery=new ImageView(this);gallery.setScaleType(ImageView.ScaleType.CENTER_CROP);
        gallery.setImageResource(android.R.drawable.ic_menu_gallery);
        gallery.setContentDescription("Последний файл");gallery.setBackground(pill(0xff242426,10));gallery.setClipToOutline(true);
        gallery.setOnClickListener(v->{if(!busy&&!rec)play();});
        FrameLayout tile=new FrameLayout(this);
        tile.addView(gallery,new FrameLayout.LayoutParams(dp(44),dp(44),Gravity.CENTER));add(controls,tile);
        if(last!=null)thumbnail(last);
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
        key(controls,"⟳",WHITE,()->{front=!front;correction=0;reset();restart();}).setTextSize(31);
        refresh();
        if(!allowed(CAMERA))requestPermissions(new String[]{CAMERA},1);
    }
    private void dock(LinearLayout bar,boolean top,int height){
        bar.setGravity(Gravity.CENTER);
        bar.setBackground(new GradientDrawable(top?GradientDrawable.Orientation.TOP_BOTTOM:
            GradientDrawable.Orientation.BOTTOM_TOP,new int[]{0xfa09090a,0xd809090a,0x7709090a}));
        stage.addView(bar,new FrameLayout.LayoutParams(-1,dp(height),top?Gravity.TOP:Gravity.BOTTOM));
    }
    private LinearLayout floatingBar(boolean top,int height,int distance){
        LinearLayout bar=new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        GradientDrawable surface=pill(0xc0101012,top?24:19);
        surface.setStroke(dp(1),0x38ffffff);
        bar.setBackground(surface);
        bar.setPadding(dp(4),0,dp(4),0);
        FrameLayout.LayoutParams pos=new FrameLayout.LayoutParams(-1,dp(height),top?Gravity.TOP:Gravity.BOTTOM);
        pos.leftMargin=pos.rightMargin=dp(10);
        if(top)pos.topMargin=dp(distance);else pos.bottomMargin=dp(distance);
        stage.addView(bar,pos);
        return bar;
    }
    void reset(){zoom=1;iso=0;focus=-1;wb=false;kelvin=0;angle=false;}
    void fit(){
        Crop c=new Crop(width,mode);
        boolean swap=correction==1||correction==2;
        boolean horizontal=land!=swap;
        int available=stage.getHeight();
        if(available<2||stage.getWidth()<2)return;
        int w=c.previewWidth(horizontal,stage.getWidth(),available,!land);
        int h=Math.min(available,c.previewHeight(horizontal,w));
        if(w<2||h<2)return;
        for(View v:new View[]{view,guide}){
            FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)v.getLayoutParams();
            int offset=land?0:Math.min(dp(17),(available-h)/2);
            if(lp.width!=w||lp.height!=h||lp.bottomMargin!=offset){
                lp.width=w;lp.height=h;lp.bottomMargin=offset;v.setLayoutParams(lp);
            }
        }
    }
    String rateLabel(){
        Engine e=engine;
        if(!live||e==null||iso>0)return ""+fps;
        if(e.requested==null)return fps+"*";
        return (e.requested.getLower()<fps?"≤":"")+fps;
    }
    void nextFps(){
        if(fps==24&&live&&engine!=null&&engine.info!=null&&TenBit.target(engine.info,25)!=null
            &&(!ten||TenBit.problem(engine.info,25,width,new Crop(width,mode))==null)){
            format(width,25,mode);return;
        }
        if(fps==25){format(width,30,mode);return;}
        String[] errors=ten?capabilities.get(configKey(front,width,mode)):null;
        int next=VideoMode.nextRate(fps,ten,errors);
        if(next==fps){toast("Доступно только "+fps+" FPS");return;}
        format(width,next,mode);
    }
    void format(int nextWidth,int nextFps,int nextMode){
        if(width==nextWidth&&fps==nextFps&&mode==nextMode&&live)return;
        width=nextWidth;mode=nextMode;fps=ten?nextFps:Math.min(30,nextFps);
        if(ten&&fps!=25){
            int valid=SwitchPlan.supported(fps,capabilities.get(configKey(front,width,mode)));
            if(valid>0)fps=valid;
        }
        restart();
    }
    void update(){refresh();if(engine!=null)camera.post(engine::apply);}
    void refresh(){
        positions.put(settings,0);positions.put(manual,0);positions.put(lenses,0);
        key(settings,width==1920?"FHD":"4K",WHITE,()->format(width==1920?3840:1920,fps,mode));
        key(settings,rateLabel()+" FPS",WHITE,this::nextFps);
        key(settings,Crop.names[mode],RED,()->format(width,fps,(mode+1)%Crop.names.length));
        key(settings,sound?"ЗВУК +":"БЕЗ ЗВ.",sound?WHITE:GREY,()->{
            if(!sound&&!allowed(RECORD_AUDIO))requestPermissions(new String[]{RECORD_AUDIO},2);
            else{sound=!sound;refresh();}
        });
        key(settings,profile==Grade.LOG?"N-Log N.F":profile==Grade.FLAT?"FLAT":"STD",profile==Grade.LOG?RED:WHITE,this::color);
        if(!land&&!sized){
            sized=true;
            for(int i=0;i<settings.getChildCount();i++){
                TextView t=(TextView)settings.getChildAt(i);
                t.setSingleLine(true);t.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            }
        }
        String marks=(profile==Grade.LOG?"N-Log N.F "+logSource+"  ":"")+
            (look==0||amount==0?"":lookName()+(monitor?" · VIEW":" · REC"))+(zebra>0?"  Z"+zebra+"%":"");
        if(showOutput!=null)showOutput.run();
        indicators.setText(" "+marks+" ");indicators.setVisibility(marks.isEmpty()?View.GONE:View.VISIBLE);
        for(float z:front?new float[]{1,2}:new float[]{.6f,1,3}){
            TextView t=key(lenses,(z==.6f?"0.6":""+(int)z)+"×",zoom==z?0xff111111:WHITE,()->{zoom=z;update();});
            if(z==zoom){
                GradientDrawable g=new GradientDrawable();g.setColor(WHITE);g.setCornerRadius(dp(24));t.setBackground(g);
            }
        }

        while(lenses.getChildCount()>positions.get(lenses))lenses.removeViewAt(lenses.getChildCount()-1);
        key(manual,"ISO\n"+(iso==0?"AUTO":iso),WHITE,()->{
            if(engine==null||engine.info==null)return;
            android.util.Range<Integer> range=engine.info.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
            if(range==null){toast("ISO недоступно");return;}
            TreeSet<Integer> set=new TreeSet<>();set.add(0);set.add(range.getLower());set.add(range.getUpper());
            for(int n:new int[]{50,100,200,400,800,1600,3200,6400})if(range.contains(n))set.add(n);
            ArrayList<Integer> values=new ArrayList<>(set);
            String[] options=new String[values.size()];options[0]="Авто";
            for(int i=1;i<options.length;i++)options[i]=values.get(i).toString();
            manualSheet("ISO",options,values.indexOf(iso),n->{iso=values.get(n);if(iso==0)angle=false;update();});
        });
        key(manual,"SHUTTER\n"+(iso==0?"AUTO":"1/"+(angle?2*fps:SwitchPlan.effective(shutter,fps))),WHITE,()->{
            int[] a=fps==60?new int[]{0,60,96,120,250,500,1000}:new int[]{0,48,50,60,96,120,250,500,1000};
            String[] options=new String[a.length];
            options[0]="Авто";
            for(int j=1;j<a.length;j++)options[j]="1/"+a[j];
            manualSheet("Выдержка",options,iso==0?0:java.util.Arrays.binarySearch(a,SwitchPlan.effective(shutter,fps)),n->{
                angle=false;if(n==0)iso=0;else{if(iso==0)iso=100;shutter=Math.max(fps,a[n]);}update();
            });
        });
        key(manual,"WB\n"+(kelvin>0?kelvin+"K":wb?"LOCK":"AUTO"),WHITE,this::whiteBalance);
        String distance=focus<0?"AF":focus==0?"∞":Math.round(100/focus)+" см";
        key(manual,"FOCUS\n"+distance,WHITE,this::focusSheet);
        for(int i=0;i<manual.getChildCount();i++){
            TextView t=(TextView)manual.getChildAt(i);
            android.text.SpannableString label=new android.text.SpannableString(t.getText());
            int split=label.toString().indexOf('\n');
            label.setSpan(new android.text.style.ForegroundColorSpan(GREY),0,split,33);
            label.setSpan(new android.text.style.RelativeSizeSpan(1.4f),split+1,label.length(),33);
            t.setText(label);t.setLineSpacing(dp(3),1f);
        }
        fit();
    }
    void thumbnail(Uri uri){
        if(files.isShutdown())return;
        files.execute(()->{
            try{
                Bitmap bitmap=getContentResolver().loadThumbnail(uri,new android.util.Size(150,150),null);
                runOnUiThread(()->{if(uri.equals(last))gallery.setImageBitmap(bitmap);});
            }catch(Exception ignored){}
        });
    }
    GradientDrawable pill(int color,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;
    }
    void rule(LinearLayout parent,int height){
        View line=new View(this);line.setBackgroundColor(0xff282829);parent.addView(line,-1,dp(height));
    }
    LinearLayout sheet(String title){
        Dialog dialog=new Dialog(this,android.R.style.Theme_Material_Dialog_NoActionBar);
        LinearLayout box=new LinearLayout(this);box.setOrientation(1);box.setPadding(dp(14),dp(10),dp(14),dp(16));
        box.setBackground(pill(0xff19191b,22));
        View grip=new View(this);grip.setBackground(pill(0xff68686b,3));
        LinearLayout.LayoutParams g=new LinearLayout.LayoutParams(dp(44),dp(4));g.gravity=Gravity.CENTER;box.addView(grip,g);
        LinearLayout top=row(box,52);
        TextView heading=text(title,21,WHITE);heading.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        heading.setTypeface(Typeface.DEFAULT_BOLD);add(top,heading);
        TextView done=text("✓",23,WHITE);done.setContentDescription("Готово");done.setOnClickListener(v->dialog.dismiss());top.addView(done,dp(50),-1);
        ScrollView scroll=new ScrollView(this);scroll.addView(box);dialog.setContentView(scroll);
        Window window=dialog.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(.04f);window.setGravity(Gravity.BOTTOM|(land?Gravity.RIGHT:Gravity.CENTER_HORIZONTAL));
        dialog.setCanceledOnTouchOutside(true);dialog.show();window.setLayout(land?dp(360):-1,-2);
        box.setTag(dialog);return box;
    }
    void segments(LinearLayout box,String[] options,int initial,java.util.function.IntConsumer choose){
        buttons(box,options,initial,choose,options.length,null);
    }
    void manualSheet(String title,String[] options,int initial,java.util.function.IntConsumer change){
        LinearLayout box=sheet(title);
        TextView value=caption(box,"");
        value.setGravity(Gravity.CENTER);value.setTextColor(RED);value.setTextSize(20);
        buttons(box,options,initial,change,4,value);
    }
    void buttons(LinearLayout box,String[] options,int initial,java.util.function.IntConsumer choose,int columns,TextView value){
        LinearLayout strip=null;
        TextView[] buttons=new TextView[options.length];
        java.util.function.IntConsumer select=n->{
            if(value!=null&&n>=0)value.setText(options[n]);
            for(int j=0;j<buttons.length;j++){
                buttons[j].setSelected(n==j);
                buttons[j].setTextColor(n==j?Color.BLACK:WHITE);
                GradientDrawable g=pill(n==j?WHITE:0xff222224,25);
                if(n!=j)g.setStroke(dp(1),0xff48484a);
                buttons[j].setBackground(g);
            }
        };
        for(int i=0;i<options.length;i++){
            int index=i;
            if(i%columns==0)strip=row(box,46);
            TextView t=buttons[i]=text(options[i],12,WHITE);
            t.setOnClickListener(v->{choose.accept(index);select.accept(index);});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,1);lp.setMargins(dp(2),dp(3),dp(2),dp(3));strip.addView(t,lp);
        }
        select.accept(initial);
    }
    TextView caption(LinearLayout parent,String s){
        TextView t=text(s,14,WHITE);t.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        parent.addView(t,-1,dp(40));return t;
    }
    volatile boolean minimal=true,angle,bypass,highRate,hlg;
    volatile int kelvin,tech,assist;
    volatile Cube custom;
    volatile float[] wave;
    String customTitle="Мой LUT";
    static final String[] technical={"Auto","709","Soft","Natural","Neutral"};
    String lookName(){return look==13?customTitle:looks[look];}
    void whiteBalance(){
        boolean manual=engine!=null&&engine.info!=null&&Processing.manualColor(engine.info)&&engine.matrix!=null;
        int[] values={0,-1,2800,3200,4000,4500,5000,5500,6000,6500};
        String[] labels=manual?new String[]{"Авто","Lock","2800","3200","4000","4500","5000","5500","6000","6500"}:new String[]{"Авто","Lock"};
        manualSheet(manual?"WB · K ≈":"WB",labels,wb?1:kelvin>0&&manual?Arrays.binarySearch(values,2,values.length,kelvin):0,n->{wb=n==1;kelvin=Math.max(0,values[n]);update();});
    }
    void focusSheet(){
        Engine current=engine;
        if(current==null||current.info==null)return;
        Float max=current.info.get(android.hardware.camera2.CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        if(max==null||max<=0){toast("Фокус фиксирован");return;}
        LinearLayout box=sheet("Фокус");
        TextView value=caption(box,focus<0?"AF":focus+" D");
        SeekBar slider=new SeekBar(this);slider.setMax(500);
        slider.setProgress(Math.round(Math.max(0,focus)*500/max));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int n,boolean user){
                if(!user)return;
                focus=max*n/500f;value.setText(String.format(Locale.US,"%.2f D",focus));
                if(!camera.hasCallbacks(refocus))camera.postDelayed(refocus,25);
            }
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){update();}
        });
        box.addView(slider,-1,dp(54));
        caption(box,"AF  ·  Автофокус").setOnClickListener(v->{focus=-1;value.setText("AF");update();});
    }
    final Runnable refocus=()->{Engine e=engine;if(e!=null)e.apply();};
    void collection(){
        LinearLayout box=sheet("Мои LUT");
        caption(box,"+  Импорт .cube · Rec.709").setOnClickListener(v->{
            try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),86);}
            catch(ActivityNotFoundException e){toast("Нет приложения для выбора файлов");}
        });
        java.io.File[] filesList=new java.io.File(getFilesDir(),"cubes").listFiles();
        if(filesList!=null)for(java.io.File f:filesList)if(f.getName().endsWith(".cube"))
            caption(box,f.getName()).setOnClickListener(v->loadCube(Uri.fromFile(f),false));
    }
    void loadCube(Uri uri,boolean copy){
        files.execute(()->{
            try{
                java.io.File dir=new java.io.File(getFilesDir(),"cubes");dir.mkdirs();
                String title=uri.getLastPathSegment();
                if(copy)try(android.database.Cursor c=getContentResolver().query(uri,null,null,null,null)){
                    if(c!=null&&c.moveToFirst())title=c.getString(c.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME));
                }
                if(title==null||!title.toLowerCase(Locale.ROOT).endsWith(".cube"))throw new java.io.IOException();
                String name=new java.io.File(title).getName().replaceAll("(?i)\\.cube$",".cube");
                java.io.File target=new java.io.File(dir,name);
                if(copy){
                    java.io.File tmp=java.io.File.createTempFile("import",".tmp",dir);
                    try{
                        try(java.io.InputStream in=getContentResolver().openInputStream(uri);
                            java.io.OutputStream out=new java.io.FileOutputStream(tmp)){
                            byte[] buffer=new byte[16384];int total=0;
                            for(int n;(n=in.read(buffer))>=0;){
                                if((total+=n)>24*1024*1024)throw new java.io.IOException();
                                out.write(buffer,0,n);
                            }
                        }
                        Cube cube=new Cube(new java.io.FileInputStream(tmp));
                        if(!tmp.renameTo(target))throw new java.io.IOException();
                        activate(cube,name);
                    }finally{tmp.delete();}
                }else activate(new Cube(new java.io.FileInputStream(target)),name);
            }catch(Exception e){runOnUiThread(()->toast("Нужен 3D .cube, 2–65, диапазон 0–1"));}
        });
    }
    void activate(Cube cube,String name){
        runOnUiThread(()->{
            if(busy||rec||isDestroyed())return;
            custom=cube;customTitle=name;look=13;refresh();toast(name);
        });
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==86&&result==RESULT_OK&&data!=null&&data.getData()!=null){loadCube(data.getData(),true);return;}
    }
    void tools(){
        LinearLayout box=sheet("Видоискатель");
        if(lastResult!=null){
            TextView result=caption(box,"Последнее видео\n"+lastResult);
            result.setTextSize(12);result.getLayoutParams().height=ViewGroup.LayoutParams.WRAP_CONTENT;
            result.setPadding(0,dp(10),0,dp(10));
        }
        if(!busy&&!rec){
            caption(box,"Поправка ориентации камеры");
            segments(box,new String[]{"Авто","−90°","+90°","180°"},correction,n->{
                if(!busy&&!rec&&correction!=n){correction=n;restart();}
            });
        }
        if(!busy&&!rec){
            if(ten){
                caption(box,"Обработка камеры");
                segments(box,new String[]{"Штатная","Минимум"},minimal?1:0,i->{minimal=i==1;restart();});
            }
            caption(box,"Выдержка 180° · ручная экспозиция");
            segments(box,new String[]{"Свободная","180°"},angle?1:0,i->{
                angle=i==1;if(angle&&iso==0)iso=100;update();
            });
        }
        caption(box,"Контроль изображения");
        segments(box,new String[]{"Выкл","Focus","False","Wave"},assist,i->{assist=i;guide.invalidate();});
        caption(box,"Сетка");
        segments(box,grids,grid,i->{grid=i;guide.invalidate();});
        caption(box,"Рамка кадра");
        segments(box,new String[]{"Выкл","1:1","4:3","2.39"},frameGuide,i->{frameGuide=i;guide.invalidate();});
        caption(box,"Видоискатель при записи");
        segments(box,new String[]{"Плавный","Экономный · ½"},economy?1:0,i->economy=i==1);
        caption(box,"Зебра · порог яркости, %");
        segments(box,new String[]{"—","70","80","90","95","100"},Arrays.binarySearch(levels,zebra),
            i->{zebra=levels[i];refresh();});
        TextView hint=caption(box,"Разметка в файл не попадает");hint.setTextColor(GREY);hint.setTextSize(12);
    }
    void color(){
        LinearLayout box=sheet("Цвет");
        segments(box,new String[]{"STANDARD","N-Log N.F"},ten?1:0,i->{
            if(ten==(i==1))return;
            ten=i==1;profile=ten?Grade.LOG:Grade.STANDARD;fps=Math.min(30,fps);
            monitor=true;restart();
            ((Dialog)box.getTag()).dismiss();color();
        });
        if(ten){
            caption(box,"Технический LUT  ·  BT.2020 → 709");
            segments(box,technical,tech,i->{
                tech=i;refresh();
                if(engine!=null){Engine e=engine;worker.post(()->e.pipe.tech=i);}
                if(previewCards!=null)previewCards.run();
            });
        }
        TextView rates=caption(box,"Сменить FPS  ↻");
        rates.setOnClickListener(v->nextFps());
        TextView name=caption(box,"Художественный  /  "+lookName());
        HorizontalScrollView scroll=new HorizontalScrollView(this);
        LinearLayout cards=new LinearLayout(this);scroll.addView(cards);box.addView(scroll,-1,dp(108));
        ImageView[] pics=new ImageView[looks.length];
        Runnable highlight=()->{
            for(int j=0;j<pics.length;j++){
                GradientDrawable border=pill(0xff303033,12);
                border.setStroke(dp(2),look==j?RED:0xff303033);
                pics[j].setBackground(border);
            }
            name.setText("Художественный  /  "+lookName());
        };
        for(int i=0;i<looks.length;i++){
            int k=i;
            LinearLayout card=new LinearLayout(this);card.setOrientation(1);card.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView image=pics[i]=new ImageView(this);image.setClipToOutline(true);
            image.setPadding(dp(3),dp(3),dp(3),dp(3));card.addView(image,dp(77),dp(77));
            card.addView(text(looks[i],11,WHITE),-1,dp(27));cards.addView(card,dp(91),-1);
            card.setOnClickListener(v->{look=k;highlight.run();refresh();});
        }
        highlight.run();
        scroll.post(()->scroll.scrollTo(Math.max(0,look*dp(91)-dp(100)),0));
        previewCards=()->{
          Engine current=engine;
          if(live && current!=null)worker.post(()->{
            if(current.closed)return;
            try{
                Bitmap[] thumbs=current.pipe.thumbnails(current.crop,current.rotation);
                if(thumbs!=null)runOnUiThread(()->{
                    if(engine==current && box.isAttachedToWindow())
                        for(int i=0;i<thumbs.length;i++)pics[i].setImageBitmap(thumbs[i]);
                });
            }catch(RuntimeException|OutOfMemoryError ignored){}
        });
        };
        previewCards.run();
        LinearLayout actions=row(box,42);
        TextView mine=text("Мои LUT  +",13,WHITE);add(actions,mine);
        mine.setOnClickListener(v->{((Dialog)box.getTag()).dismiss();collection();});
        TextView compare=text("Удержи · до",13,RED);add(actions,compare);
        compare.setOnTouchListener((v,e)->{bypass=e.getActionMasked()==MotionEvent.ACTION_DOWN||e.getActionMasked()==MotionEvent.ACTION_MOVE;return true;});
        LinearLayout strength=row(box,38);
        TextView label=text("Сила LUT",15,WHITE);label.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);add(strength,label);
        TextView value=text(Math.round(amount*100)+"%",15,WHITE);strength.addView(value,dp(64),-1);
        SeekBar slider=new SeekBar(this);slider.setMax(100);slider.setProgress(Math.round(amount*100));
        slider.setProgressTintList(android.content.res.ColorStateList.valueOf(RED));
        slider.setThumbTintList(android.content.res.ColorStateList.valueOf(WHITE));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int n,boolean user){amount=n/100f;value.setText(n+"%");if(showOutput!=null)showOutput.run();}
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){refresh();}
        });box.addView(slider,-1,dp(42));
        rule(box,1);
        segments(box,new String[]{"Только просмотр","Записать с LUT"},monitor?0:1,i->{monitor=i==0;refresh();});
        TextView output=text("",12,WHITE);output.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        box.addView(output,-1,dp(54));
        showOutput=()->{
            int effect=Grade.fileLook(look,amount,monitor);
            String base=(ten&&!Grade.logFile(tech,look,amount,monitor)?"709 · "+technical[tech>0?tech:1]:Grade.names[profile])+(ten?" · 10 бит":profile==Grade.LOG?" · "+logSource:"");
            String suffix=effect==0?" без LUT":" + "+looks[effect]+" "+Math.round(amount*100)+"%";
            Crop size=new Crop(width,mode);
            output.setText("В файл: "+base+suffix+"\n"+(ten?"HEVC · "+size.w+"×"+size.h+" · "+rateLabel()+" fps · "+Crop.names[mode]:profile==Grade.LOG?
                "N-Log N.F · экспериментальный · 8 бит":"SDR · 8 бит"));
        };
        showOutput.run();
        box.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){}
            public void onViewDetachedFromWindow(View v){bypass=false;previewCards=null;showOutput=null;}
        });
    }
    void play(){
        try{
            if(last==null)throw new ActivityNotFoundException();
            startActivity(new Intent(Intent.ACTION_VIEW,last).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        }catch(Exception e){toast("Снимки и видео сохраняются в DCIM/N.FRAME");}
    }
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    void lock(){busy=true;captureTilt=tilt;}
    void recording(){rec=true;busy=false;start=SystemClock.elapsedRealtime();take.invalidate();tick();}
    void tick(){
        if(!rec)return;
        long s=(SystemClock.elapsedRealtime()-start)/1000;
        timer.setText(String.format(Locale.US,"● %02d:%02d:%02d",s/3600,s/60%60,s%60));
        timer.postDelayed(tickTask,1000-(SystemClock.elapsedRealtime()-start)%1000);
    }
    void saving(){
        if(isDestroyed())return;
        timer.removeCallbacks(tickTask);
        rec=false;busy=true;take.invalidate();timer.setText("Сохранение…");
    }
    void saved(Uri u,String note){
        runOnUiThread(()->{
            if(isDestroyed()||isFinishing())return;
            if(u!=null){last=u;thumbnail(u);if(note!=null)lastResult=note;}
            timer.removeCallbacks(tickTask);rec=busy=false;take.invalidate();timer.setText("● 00:00:00");
            if(note!=null)Toast.makeText(this,note,Toast.LENGTH_LONG).show();
            else toast(u==null?"Сохранение не удалось. Попробуй FHD, 16:9":"Сохранено в DCIM/N.FRAME");

        });
    }
    boolean allowed(String permission){return checkSelfPermission(permission)==0;}
    void ready(){
        live=true;message.setVisibility(View.GONE);
        if(profile==Grade.LOG){
            logSource=ten?"10 bit":engine.confirmed?"CAM":"SDR";
            if(!ten&&!engine.confirmed)toast("N-Log N.F SDR · программная кривая поверх SDR");
        }
        refresh();
        if(previewCards!=null)previewCards.run();
    }
    int retryRate(){return VideoMode.retryRate(fps,engine==null?null:engine.problems);}
    void error(String stage){live=false;retry=true;message.setVisibility(View.VISIBLE);message.setText(ten?"N-Log N.F 10 бит недоступен\n"+stage+(retryRate()==0?"\nНажми для FHD · 8 бит":"\nНажми для "+retryRate()+" FPS"):"Камера недоступна\nПовторить в FHD");}
    void retire(){
        Engine old=engine;engine=null;
        if(old!=null)worker.post(old::close);
    }
    Runnable reopen;
    void shutdown(){
        if(reopen!=null)main.removeCallbacks(reopen);
        changes.cancel();guide.invalidate();live=false;retry=false;retire();
    }
    void restart(){
        if(reopen!=null)main.removeCallbacks(reopen);
        int ticket=changes.request();
        live=false;retry=false;message.setVisibility(View.GONE);logSource="…";refresh();
        reopen=()->{
            if(!changes.consume(ticket)||!resumed)return;
            Engine old=engine;
            if(old!=null&&old.reusable()){
                old.switchTo(mode,fps,ticket);
            }else{retire();open();}
        };
        main.postDelayed(reopen,SwitchPlan.DELAY);
    }
    void open(){
        if(changes.pending||engine!=null||!resumed)return;
        retry=!allowed(CAMERA);
        message.setVisibility(View.VISIBLE);
        if(!allowed(CAMERA)){message.setText("Разрешить доступ к камере");return;}
        message.setText("Открываю камеру…");
        SurfaceHolder holder=view.getHolder();
        if(holder.getSurface().isValid()&&view.getWidth()>1&&view.getHeight()>1){
            engine=new Engine(this,holder.getSurface(),view.getWidth(),view.getHeight());
            Engine current=engine;
            worker.post(()->current.open(current.output));
        }
    }
    void fallback(Engine source,int ticket,int rate){
        if(engine!=source||changes.revision!=ticket)return;
        toast("Доступная частота: "+rate+" FPS");
        format(width,rate,mode);
    }
    public void surfaceCreated(SurfaceHolder holder){open();}
    public void surfaceChanged(SurfaceHolder holder,int f,int w,int h){
        open();if(engine!=null){engine.w=w;engine.h=h;}
    }
    public void surfaceDestroyed(SurfaceHolder holder){shutdown();}
    @Override protected void onResume(){super.onResume();orientation.enable();resumed=true;open();}
    @Override protected void onPause(){orientation.disable();resumed=false;shutdown();super.onPause();}
    @Override protected void onDestroy(){timer.removeCallbacks(tickTask);
        worker.post(()->{files.shutdown();camera.postDelayed(controlsThread::quitSafely,1500);thread.quitSafely();});super.onDestroy();}
    @Override public void onRequestPermissionsResult(int n,String[] p,int[] g){
        super.onRequestPermissionsResult(n,p,g);
        if(n==2)sound=allowed(RECORD_AUDIO);
        refresh();open();
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);
        b.putInt("tech",tech);b.putBoolean("minimal",minimal);b.putBoolean("angle",angle);b.putInt("kelvin",kelvin);
        b.putBoolean("preferTen",preferTen);b.putString("lastResult",lastResult);b.putInt("correction",correction);b.putInt("mode",mode);b.putInt("width",width);b.putInt("fps",fps);b.putInt("look",look);
        b.putFloat("amount",amount);b.putBoolean("monitor",monitor);b.putBoolean("front",front);
        b.putBoolean("sound",sound);b.putInt("grid",grid);b.putInt("zebra",zebra);b.putBoolean("economy",economy);b.putInt("profile",profile);b.putBoolean("ten",ten);b.putBoolean("wb",wb);
        b.putInt("iso",iso);b.putInt("shutter",shutter);b.putFloat("zoom",zoom);b.putFloat("focus",focus);
        if(last!=null)b.putString("last",last.toString());
    }
}
