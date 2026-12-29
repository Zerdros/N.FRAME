package studio.rinnco.frame;

import android.content.*;
import android.graphics.*;
import android.hardware.camera2.*;
import android.media.MediaRecorder;
import android.hardware.camera2.params.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Range;
import android.view.Surface;
import java.io.*;
import java.util.*;
import static android.hardware.camera2.CameraCharacteristics.*;

final class Engine {
    final CameraScreen ui;
    final Handler worker;
    final Pipeline pipe=new Pipeline();
    final ContentResolver resolver;
    final boolean front,ten,landscape;
    volatile String[] problems;
    volatile Range<Integer> requested;
    volatile Crop crop;
    volatile int fps;
    final Surface output;
    volatile int revision;
    int mode;
    boolean current(int ticket){return !closed&&ui.engine==this&&ticket==ui.changes.revision;}
    boolean reusable(){
        return ready&&!closed&&front==ui.front&&width==ui.width&&profile==ui.profile&&ten==ui.ten
            &&correction==ui.correction&&(!ten||fps==ui.fps);
    }
    String[] check(int targetMode,Crop target){
        String key=CameraScreen.configKey(front,width,targetMode);
        return ui.capabilities.computeIfAbsent(key,k->{
            String[] errors=new String[3];
            for(int i=0;i<3;i++)errors[i]=TenBit.problem(info,VideoMode.rates[i],width,target);
            return errors;
        });
    }
    boolean validateRate(int ticket,int rate,int targetMode,Crop target){
        if(!ten)return true;
        if(rate==25&&TenBit.problem(info,25,width,target)==null)return true;
        problems=check(targetMode,target);
        int valid=SwitchPlan.supported(rate,problems);
        if(valid==rate)return true;
        if(valid==0){stage="Нет доступной частоты · "+Arrays.toString(problems);fail();}
        else ui.runOnUiThread(()->ui.fallback(this,ticket,valid));
        return false;
    }
    void switchTo(int targetMode,int rate,int ticket){
        worker.post(()->{
            if(!current(ticket)){if(closed)rebuild(ticket);return;}
            revision=ticket;
            Crop target=new Crop(width,targetMode);
            if(!validateRate(ticket,rate,targetMode,target))return;
            boolean rateChanged=fps!=rate;
            mode=targetMode;crop=target;
            ready=false;worker.removeCallbacks(openTimeout);worker.postDelayed(openTimeout,8000);
            if(rateChanged){
                switching=true;
                requested=TenBit.previewTarget(info,rate);fps=rate;
                ui.camera.post(()->{
                    if(!current(ticket))return;
                    apply();
                    worker.post(()->{if(current(ticket))switching=false;});
                });
            }
        });
    }
    volatile boolean switching;
    void rebuild(int ticket){
        ui.runOnUiThread(()->{if(ui.engine==this&&ui.changes.revision==ticket){ui.retire();ui.open();}});
    }
    final int width,displayAngle,profile,correction;
    volatile String stage="Камера";
    volatile boolean awaitingCurve,confirmed;
    volatile int drain;
    void softwareFallback(){
        if(closed||!awaitingCurve)return;
        awaitingCurve=false;
        pipe.softwareLog=true;
        drain=5;
        apply();
    }
    boolean supportsCurve(){
        int[] modes=info.get(TONEMAP_AVAILABLE_TONE_MAP_MODES);
        Integer points=info.get(TONEMAP_MAX_CURVE_POINTS);
        if(modes!=null && points!=null && points>=16)
            for(int m:modes)if(m==CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE)return true;
        return false;
    }
    boolean curveMatches(TotalCaptureResult result){
        if(!Objects.equals(result.get(CaptureResult.TONEMAP_MODE),CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE))return false;
        TonemapCurve curve=result.get(CaptureResult.TONEMAP_CURVE);
        if(curve==null)return false;
        for(int c=0;c<3;c++){
            float[] pairs=new float[2*curve.getPointCount(c)];
            curve.copyColorCurve(c,pairs,0);
            if(!Grade.matches(pairs))return false;
        }
        return true;
    }
    final CameraCaptureSession.CaptureCallback verifyCurve=new CameraCaptureSession.CaptureCallback(){
        @Override public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest req,TotalCaptureResult result){
            if(closed||!awaitingCurve)return;
            try{
                if(curveMatches(result)){
                    confirmed=true;awaitingCurve=false;drain=1;
                }else softwareFallback();
            }catch(RuntimeException e){softwareFallback();}
        }
        @Override public void onCaptureFailed(CameraCaptureSession s,CaptureRequest req,CaptureFailure failure){
            softwareFallback();
        }
    };
    volatile int w,h;
    int rotation;
    volatile CameraDevice device;
    volatile CameraCaptureSession session;
    CameraCharacteristics info;
    volatile boolean closed;
    volatile boolean ready;
    boolean started;
    final Runnable openTimeout=()->{if(!ready&&!closed)fail();};
    HardwareVideo hardware;
    long recordingId;
    MediaRecorder recorder;
    ParcelFileDescriptor fd;
    Uri pending;
    String videoName;
    Surface sink;
    private Runnable watch;
    private volatile long lastFrameMs;
    private String warning;
    private boolean withAudio;
    private int bitrate(){return ten?VideoMode.outputRate(width,fps,ui.highRate):Math.max(6000000,crop.w*crop.h*6);}
    private long available(){
        try{return new StatFs(Environment.getExternalStorageDirectory().getPath()).getAvailableBytes();}
        catch(RuntimeException ignored){return -1;}
    }
    private void monitor(){
        lastFrameMs=SystemClock.elapsedRealtime();
        watch=new Runnable(){
            public void run(){
                long bytes=available();
                worker.post(()->{
                    if(watch!=this||!started||closed)return;
                    if(CaptureGuard.low(bytes,bitrate(),false))interrupt("Мало места");
                    else if(CaptureGuard.stalled(SystemClock.elapsedRealtime(),lastFrameMs))interrupt("Камера перестала отдавать кадры");
                    else ui.camera.postDelayed(this,1500);
                });
            }
        };
        ui.camera.postDelayed(watch,1500);
    }
    private void interrupt(String reason){
        if(!started)return;
        warning=reason;stop();
    }

    Engine(CameraScreen ui,Surface out,int w,int h){
        this.ui=ui;profile=ui.profile;ten=ui.ten;this.w=w;this.h=h;worker=ui.worker;resolver=ui.getContentResolver();
        width=ui.width;crop=new Crop(width,ui.mode);landscape=ui.land;front=ui.front;fps=ui.fps;
        correction=ui.correction;displayAngle=ui.getDisplay().getRotation()*90;
        output=out;revision=ui.changes.revision;mode=ui.mode;
    }
    void fail(){
        if(Looper.myLooper()!=worker.getLooper()){worker.post(this::fail);return;}
        if(closed)return;
        if(started)warning="Сбой камеры";
        close();
        int ticket=revision;
        ui.runOnUiThread(()->{if(ui.engine==this&&ui.changes.revision==ticket)ui.error(stage);});
    }
    void open(Surface out){
        if(!current(revision))return;
        try{
            CameraManager manager=ui.getSystemService(CameraManager.class);
            String id=null;
            for(String key:manager.getCameraIdList()){
                CameraCharacteristics c=manager.getCameraCharacteristics(key);
                if(Objects.equals(c.get(LENS_FACING),front?LENS_FACING_FRONT:LENS_FACING_BACK)){
                    id=key;info=c;break;
                }
            }
            if(id==null){fail();return;}
            rotation=VideoMode.orientation(info.get(SENSOR_ORIENTATION),displayAngle,front,landscape,correction);
            requested=ten?TenBit.target(info,fps):TenBit.previewTarget(info,fps);
            if(ten){
                if(!validateRate(revision,fps,mode,crop))return;
                if(profile!=Grade.LOG){fail();return;}
            }
            if(!current(revision))return;
            stage=ten?"10-битный OpenGL":"OpenGL";
            pipe.open(out,width,ten);
            pipe.flat=profile==Grade.FLAT;
            awaitingCurve=!ten && profile==Grade.LOG && supportsCurve();
            pipe.softwareLog=!ten && profile==Grade.LOG && !awaitingCurve;
            pipe.feed.setOnFrameAvailableListener(t->{
                if(closed)return;
                try{
                    if(awaitingCurve||drain>0){
                        pipe.bind(pipe.screen);
                        pipe.feed.updateTexImage();
                        if(!awaitingCurve)drain--;
                        return;
                    }
                    pipe.zebra=ui.zebra;pipe.economy=ui.economy;
                    stage=ten?"Кадр HLG10 или вывод GPU":"Вывод GPU";
                    long before=pipe.lastStamp,texture=pipe.previousTexture;
                    pipe.tech=ten?ui.tech:0;
                    pipe.assist=ui.assist;
                    pipe.hlg=ui.hlg;
                    pipe.bypass=ui.bypass;
                    pipe.previewOnly=ui.monitor;
                    pipe.upload(ui.custom);
                    pipe.frame(crop,rotation,w,h,ui.look,ui.amount,ui.monitor);
                    if(ui.assist==3&&pipe.previousTexture!=texture)
                        pipe.waveform(ui,crop,rotation,ui.look,ui.amount);
                    if(started&&pipe.lastStamp!=before)lastFrameMs=SystemClock.elapsedRealtime();
                    if(!ready&&!switching&&pipe.previousTexture!=texture){
                        int ticket=revision;
                        ready=true;worker.removeCallbacks(openTimeout);
                        ui.runOnUiThread(()->{if(current(ticket))ui.ready();});
                    }
                }catch(Exception e){fail();}
            },worker);
            stage=ten?"Поток камеры HLG10":"Поток камеры";
            CameraDevice.StateCallback state=new CameraDevice.StateCallback(){
                public void onClosed(CameraDevice d){ui.gate.release(Engine.this);}
                public void onOpened(CameraDevice d){
                    if(closed||ui.engine!=Engine.this){d.close();return;}
                    device=d;
                    try{
                        CameraCaptureSession.StateCallback callback=new CameraCaptureSession.StateCallback(){
                            public void onConfigureFailed(CameraCaptureSession s){s.close();fail();}
                            public void onConfigured(CameraCaptureSession s){
                                if(closed||ui.engine!=Engine.this){s.close();return;}
                                session=s;apply();if(awaitingCurve)ui.camera.postDelayed(Engine.this::softwareFallback,1800);
                            }
                        };
                        if(ten){
                            OutputConfiguration config=new OutputConfiguration(pipe.input);
                            config.setDynamicRangeProfile(DynamicRangeProfiles.HLG10);
                            SessionConfiguration sc=new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                                Collections.singletonList(config),ui.camera::post,callback);
                            CaptureRequest.Builder params=d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                            params.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,requested);
                            sc.setSessionParameters(params.build());
                            d.createCaptureSession(sc);
                        }else d.createCaptureSession(Collections.singletonList(pipe.input),callback,ui.camera);
                    }catch(Exception e){fail();}
                }
                public void onDisconnected(CameraDevice d){d.close();fail();}
                public void onError(CameraDevice d,int n){d.close();fail();}
            };
            String selected=id;
            ui.camera.post(()->ui.gate.acquire(this,()->{
                if(!current(revision)){ui.gate.release(this);return;}
                try{manager.openCamera(selected,state,ui.camera);}
                catch(Exception e){ui.gate.release(this);fail();}
            }));
            worker.postDelayed(openTimeout,8000);
        }catch(Exception e){fail();}
    }
    volatile android.hardware.camera2.params.ColorSpaceTransform matrix;
    boolean basic;
    private void retryBasic(){
        if(basic||closed)return;
        basic=true;
        ui.runOnUiThread(()->{if(ui.engine==this)ui.toast("Камера вернулась к штатной обработке");});
        apply();
    }
    private final CameraCaptureSession.CaptureCallback audit=new CameraCaptureSession.CaptureCallback(){
        CaptureRequest seen;
        public void onCaptureCompleted(CameraCaptureSession session,CaptureRequest req,TotalCaptureResult result){
            if(closed||seen==req&&matrix!=null)return;
            if(ui.kelvin==0)matrix=result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM);
            if(seen==req)return;
            seen=req;

        }
        public void onCaptureFailed(CameraCaptureSession s,CaptureRequest req,CaptureFailure failure){
            if(!closed&&s==session&&!basic&&(ten||ui.kelvin>0)&&failure.getReason()==CaptureFailure.REASON_ERROR)retryBasic();
        }
    };
    void apply(){
        if(closed||session==null||ui.engine!=this)return;
        try{
            CaptureRequest.Builder b=device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            b.addTarget(pipe.input);
            int[] modes=info.get(SCALER_AVAILABLE_ROTATE_AND_CROP_MODES);
            if(modes!=null)for(int m:modes)if(m==CaptureRequest.SCALER_ROTATE_AND_CROP_NONE)
                b.set(CaptureRequest.SCALER_ROTATE_AND_CROP,m);
            Range<Float> zoom=info.get(CONTROL_ZOOM_RATIO_RANGE);
            if(zoom!=null)b.set(CaptureRequest.CONTROL_ZOOM_RATIO,zoom.clamp(ui.zoom));
            Range<Integer> range=requested;
            if(range!=null)b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,range);
            if(!basic&&ten&&ui.minimal)Processing.minimal(info,b);
            if(!basic&&ui.kelvin>0&&Processing.manualColor(info)&&matrix!=null)
                Processing.kelvin(b,ui.kelvin,matrix);
            else if(Boolean.TRUE.equals(info.get(CONTROL_AWB_LOCK_AVAILABLE)))b.set(CaptureRequest.CONTROL_AWB_LOCK,ui.wb);
            Float near=info.get(LENS_INFO_MINIMUM_FOCUS_DISTANCE);
            if(ui.focus>=0 && near!=null && near>0){
                b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_OFF);
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE,Math.min(ui.focus,near));
            }
            if(ui.iso>0 && info.get(SENSOR_INFO_SENSITIVITY_RANGE)!=null){
                b.set(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_OFF);
                b.set(CaptureRequest.SENSOR_SENSITIVITY,info.get(SENSOR_INFO_SENSITIVITY_RANGE).clamp(ui.iso));
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,1000000000L/(ui.angle?fps*2:SwitchPlan.effective(ui.shutter,fps)));
                b.set(CaptureRequest.SENSOR_FRAME_DURATION,1000000000L/fps);
            }
            if(awaitingCurve||confirmed){
                float[] p=Grade.points(info.get(TONEMAP_MAX_CURVE_POINTS));
                b.set(CaptureRequest.TONEMAP_MODE,CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE);
                b.set(CaptureRequest.TONEMAP_CURVE,new TonemapCurve(p,p,p));
            }
            stage="Настройки камеры";
            session.setRepeatingRequest(b.build(),awaitingCurve?verifyCurve:basic?null:audit,ui.camera);
        }catch(Exception e){if(awaitingCurve)softwareFallback();else if(!basic&&(ten||ui.kelvin>0))retryBasic();else fail();}
    }
    Uri create(boolean video)throws IOException{
        ContentValues v=new ContentValues();
        v.put("relative_path","DCIM/N.FRAME");
        int effect=Grade.fileLook(ui.look,ui.amount,ui.monitor);
        String tag=profile==Grade.LOG?(confirmed?"NLOG_CAM":"NLOG_SDR"):Grade.names[profile];
        if(ten)tag=video?"NLOG_PENDING":"NLOG_JPEG";
        if(ten&&ui.hlg)tag="HLG_PENDING";
        else if(ten&&!ui.monitor&&ui.tech>0)tag+="_T"+ui.tech;
        if(effect>0)tag+="_LUT"+effect+"_"+Math.round(ui.amount*100);
        v.put("_display_name","NF_"+tag+"_"+System.currentTimeMillis()+(video?".mp4":".jpg"));
        if(video)videoName=v.getAsString("_display_name");
        v.put("mime_type",video?"video/mp4":"image/jpeg");
        v.put("is_pending",1);
        Uri u=resolver.insert(video?MediaStore.Video.Media.EXTERNAL_CONTENT_URI:MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v);
        if(u==null)throw new IOException();
        return u;
    }
    void publish(Uri u,boolean ok,String note){
        try{
            if(ok){
                ContentValues v=new ContentValues();v.put("is_pending",0);
                if(ten && note!=null)v.put("_display_name",videoName);
                try{
                    if(resolver.update(u,v,null,null)==1){ui.saved(u,note);return;}
                }catch(RuntimeException updateFailed){
                    if(!ten || note==null)throw updateFailed;
                }
                // A failed rename should not discard a completed recording.
                v.remove("_display_name");
                if(resolver.update(u,v,null,null)==1){ui.saved(u,note);return;}
                ui.saved(null,"Не удалось добавить файл в галерею");return;
            }
        }catch(Exception ignored){}
        if(!ok && u!=null)try{resolver.delete(u,null,null);}catch(Exception ignored){}
        ui.saved(null,ok?"Не удалось добавить файл в галерею":note);
    }
    void photo(){
        if(closed){ui.saved(null,null);return;}
        try{
            pipe.tech=ten&&!ui.monitor?ui.tech:0;
            pipe.upload(ui.custom);
            Bitmap bitmap=pipe.photo(crop,VideoMode.mediaAngle(rotation,ui.captureTilt,front),Grade.fileLook(ui.look,ui.amount,ui.monitor),ui.amount);
            ui.files.execute(()->savePhoto(bitmap));
        }catch(RuntimeException|OutOfMemoryError e){ui.saved(null,"Недостаточно ресурсов для фото · попробуй FHD");}
    }
    private void savePhoto(Bitmap b){
        Uri u=null;boolean ok=false;
        try{
            u=create(false);
            try(OutputStream out=resolver.openOutputStream(u)){
                ok=b.compress(Bitmap.CompressFormat.JPEG,96,out);
            }
        }catch(Exception e){ok=false;}finally{b.recycle();}
        publish(u,ok,null);
    }
    void start(boolean sound){
        if(closed){ui.saved(null,null);return;}
        if(recorder!=null||hardware!=null)return;
        try{
            int angle=VideoMode.mediaAngle(rotation,ui.captureTilt,front);
            warning=null;withAudio=sound;
            if(CaptureGuard.low(available(),bitrate(),true)){
                ui.saved(null,"Недостаточно места для видео");return;
            }
            pending=create(true);
            fd=resolver.openFileDescriptor(pending,"rw");
            if(ten){
                long id=++recordingId;
                hardware=new HardwareVideo(()->worker.post(()->{if(id==recordingId&&hardware!=null)interrupt("Сбой кодировщика");}));
                sink=hardware.prepare(fd.getFileDescriptor(),angle,sound,fps,crop,
                    Grade.logFile(ui.tech,ui.look,ui.amount,ui.monitor),ui.hlg,ui.highRate);
                pipe.attach(sink);
                pipe.originNs=hardware.start();
                started=true;monitor();
                ui.runOnUiThread(()->{if(ui.engine==this)ui.recording();});
                return;
            }
            recorder=new MediaRecorder(ui);
            if(sound)recorder.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setVideoSize(crop.w,crop.h);
            recorder.setVideoFrameRate(fps);
            recorder.setVideoEncodingBitRate(bitrate());
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            if(sound){
                recorder.setAudioEncodingBitRate(160000);
                recorder.setAudioSamplingRate(48000);
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            }
            recorder.setOrientationHint(angle);
            recorder.setOutputFile(fd.getFileDescriptor());
            recorder.setOnErrorListener((r,a,b)->{if(r==recorder)interrupt("Сбой AVC");});
            recorder.prepare();
            sink=recorder.getSurface();pipe.attach(sink);
            recorder.start();started=true;monitor();
            ui.runOnUiThread(()->{if(ui.engine==this)ui.recording();});
        }catch(Exception e){
            warning=ten?"Запись не запустилась · проверь FPS и звук":"Не удалось начать запись";
            if(pending==null&&recorder==null&&hardware==null)ui.saved(null,warning);
            else stop();
        }
    }
    void stop(){
        if(pending==null && recorder==null && hardware==null)return;
        if(watch!=null){ui.camera.removeCallbacks(watch);watch=null;}
        String reason=warning;
        boolean audioExpected=withAudio;
        int floor=requested==null||ui.iso>0?fps:requested.getLower();
        ui.runOnUiThread(ui::saving);
        pipe.detach();
        HardwareVideo hw=hardware;hardware=null;
        MediaRecorder avc=recorder;recorder=null;
        Surface surface=sink;sink=null;
        Uri uri=pending;pending=null;
        ParcelFileDescriptor file=fd;fd=null;
        boolean active=started;started=false;
        final int fps=this.fps;
        final Crop crop=this.crop;
        final boolean autoRate=requested==null&&ui.iso==0;
        ui.files.execute(()->{
            boolean ok=false,timedOut=false;
            String note=null;
            try{
                ok=CodecStop.finish(()->{
                    try{
                        if(hw!=null)return hw.finish();
                        if(avc!=null&&active){avc.stop();return true;}
                        return false;
                    }finally{
                        if(avc!=null)try{avc.release();}catch(RuntimeException ignored){}
                        if(surface!=null)surface.release();
                    }
                },6000);
            }catch(java.util.concurrent.TimeoutException timeout){timedOut=true;}
            try{
                if(ok && file!=null){
                    TenBit.Result result=TenBit.inspect(file.getFileDescriptor(),fps,floor,crop);
                    if(ten)videoName=videoName.replace("PENDING",result.main10?"10BIT":"CHECK");
                    note=result.note(ten)+(autoRate?" · авто FPS":floor==fps?" · цель "+fps:" · диапазон "+floor+"–"+fps);
                    if(result.complete)note+=CaptureGuard.audioWarning(audioExpected,result.audioTrack,result.videoUs,result.audioUs);
                    if(hw!=null && hw.interrupted())note="Запись прервана · "+note;
                }
            }catch(RuntimeException e){
                if(ten)videoName=videoName.replace("PENDING","CHECK");
                note="Файл сохранён без проверки";
            }
            finally{
                if(file!=null)try{file.close();}catch(IOException ignored){}
            }
            if(timedOut)note="Тайм-аут кодировщика · видео не сохранено";
            else if(!ok)note=reason!=null?reason:"Видео не сохранено";
            else if(reason!=null)note=reason+" · "+note;
            publish(uri,ok,note);
        });
    }
    void close(){
        if(closed)return;
        closed=true;worker.removeCallbacks(openTimeout);
        if(recorder!=null||hardware!=null)stop();
        ui.camera.post(()->{
            try{if(session!=null)session.close();}catch(RuntimeException ignored){}
            try{if(device!=null)device.close();}catch(RuntimeException ignored){}
            // Some drivers omit onClosed after a failed open.
            if(ui.gate.owner==this)ui.camera.postDelayed(()->ui.gate.release(this),2500);
        });
        pipe.close();
    }
}
