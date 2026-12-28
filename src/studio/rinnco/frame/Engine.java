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
    volatile Range<Integer> sixty;
    final Crop crop;
    final int width,fps,displayAngle,profile,correction;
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
    boolean ready,started;
    final Runnable openTimeout=()->{if(!ready&&!closed)fail();};
    HardwareVideo hardware;
    MediaRecorder recorder;
    ParcelFileDescriptor fd;
    Uri pending;
    String videoName;
    Surface sink;
    private Runnable watch;
    private volatile long lastFrameMs;
    private String warning;
    private boolean withAudio;
    private int bitrate(){return ten?VideoMode.bitrate(fps):Math.max(6000000,crop.w*crop.h*6);}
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
        worker.post(()->open(out));
    }
    void fail(){
        if(Looper.myLooper()!=worker.getLooper()){worker.post(this::fail);return;}
        if(closed)return;
        if(started)warning="Сбой камеры";
        close();
        ui.runOnUiThread(()->{if(ui.engine==this)ui.error(stage);});
    }
    void open(Surface out){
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
            requested=TenBit.target(info,fps);
            if(ten){
                String[] checks=new String[VideoMode.rates.length];
                int selected=-1;
                for(int i=0;i<checks.length;i++){
                    int rate=VideoMode.rates[i];
                    checks[i]=TenBit.problem(info,rate,width,crop);
                    if(rate==fps)selected=i;
                }
                sixty=TenBit.target(info,60);
                problems=checks;
                stage=selected<0?"Частота":fps+" FPS · "+checks[selected];
                if(profile!=Grade.LOG||selected<0||checks[selected]!=null){
                    fail();return;
                }
            }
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
                    long before=pipe.lastStamp;
                    pipe.frame(crop,rotation,w,h,ui.look,ui.amount,ui.monitor);
                    if(started&&pipe.lastStamp!=before)lastFrameMs=SystemClock.elapsedRealtime();
                    if(!ready){
                        ready=true;worker.removeCallbacks(openTimeout);
                        ui.runOnUiThread(()->{if(ui.engine==this)ui.ready();});
                    }
                }catch(Exception e){fail();}
            },worker);
            stage=ten?"Поток камеры HLG10":"Поток камеры";
            CameraDevice.StateCallback state=new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice d){
                    if(closed){d.close();return;}
                    device=d;
                    try{
                        CameraCaptureSession.StateCallback callback=new CameraCaptureSession.StateCallback(){
                            public void onConfigureFailed(CameraCaptureSession s){s.close();fail();}
                            public void onConfigured(CameraCaptureSession s){
                                if(closed){s.close();return;}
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
            ui.camera.post(()->{
                if(closed)return;
                try{manager.openCamera(selected,state,ui.camera);}
                catch(Exception e){fail();}
            });
            worker.postDelayed(openTimeout,8000);
        }catch(Exception e){fail();}
    }
    void apply(){
        if(closed||session==null)return;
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
            if(Boolean.TRUE.equals(info.get(CONTROL_AWB_LOCK_AVAILABLE)))b.set(CaptureRequest.CONTROL_AWB_LOCK,ui.wb);
            Float near=info.get(LENS_INFO_MINIMUM_FOCUS_DISTANCE);
            if(ui.focus>=0 && near!=null && near>0){
                b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_OFF);
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE,Math.min(ui.focus,near));
            }
            if(ui.iso>0 && info.get(SENSOR_INFO_SENSITIVITY_RANGE)!=null){
                b.set(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_OFF);
                b.set(CaptureRequest.SENSOR_SENSITIVITY,info.get(SENSOR_INFO_SENSITIVITY_RANGE).clamp(ui.iso));
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,1000000000L/Math.max(fps,ui.shutter));
                b.set(CaptureRequest.SENSOR_FRAME_DURATION,1000000000L/fps);
            }
            if(awaitingCurve||confirmed){
                float[] p=Grade.points(info.get(TONEMAP_MAX_CURVE_POINTS));
                b.set(CaptureRequest.TONEMAP_MODE,CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE);
                b.set(CaptureRequest.TONEMAP_CURVE,new TonemapCurve(p,p,p));
            }
            stage="Настройки камеры";
            session.setRepeatingRequest(b.build(),awaitingCurve?verifyCurve:null,ui.camera);
        }catch(Exception e){if(awaitingCurve)softwareFallback();else fail();}
    }
    Uri create(boolean video)throws IOException{
        ContentValues v=new ContentValues();
        v.put("relative_path","DCIM/N.FRAME");
        int effect=Grade.fileLook(ui.look,ui.amount,ui.monitor);
        String tag=profile==Grade.LOG?(confirmed?"NLOG_CAM":"NLOG_SDR"):Grade.names[profile];
        if(ten)tag=video?"NLOG_PENDING":"NLOG_JPEG";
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
                hardware=new HardwareVideo(()->worker.post(()->{if(hardware!=null)interrupt("Сбой кодировщика");}));
                sink=hardware.prepare(fd.getFileDescriptor(),angle,sound,fps,crop);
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
        if(hw!=null)hw.end();
        ui.files.execute(()->{
            boolean ok=false;
            String note=null;
            try{
                if(hw!=null)ok=hw.finish();
                if(avc!=null && active){avc.stop();ok=true;}
            }catch(RuntimeException ignored){}
            finally{
                if(avc!=null)try{avc.release();}catch(RuntimeException ignored){}
                if(surface!=null)surface.release();
            }
            try{
                if(ok && file!=null){
                    TenBit.Result result=TenBit.inspect(file.getFileDescriptor(),fps,floor,crop);
                    if(ten)videoName=videoName.replace("PENDING",result.main10?"10BIT":"CHECK");
                    note=result.note(ten)+(floor==fps?" · цель "+fps:" · диапазон "+floor+"–"+fps);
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
            if(!ok)note=reason!=null?reason:"Видео не сохранено";
            else if(reason!=null)note=reason+" · "+note;
            publish(uri,ok,note);
        });
    }
    void close(){
        if(closed)return;
        closed=true;worker.removeCallbacks(openTimeout);
        if(recorder!=null||hardware!=null)stop();
        ui.camera.post(()->{
            if(session!=null)session.close();
            if(device!=null)device.close();
        });
        pipe.close();
    }
}
