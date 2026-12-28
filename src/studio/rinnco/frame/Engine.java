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
    final boolean front,ten;
    final Crop crop;
    final int width,fps,displayAngle,profile;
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
    HardwareVideo hardware;
    MediaRecorder recorder;
    ParcelFileDescriptor fd;
    Uri pending;
    String videoName;
    Surface sink;

    Engine(CameraScreen ui,Surface out,int w,int h){
        this.ui=ui;profile=ui.profile;ten=ui.ten;this.w=w;this.h=h;worker=ui.worker;resolver=ui.getContentResolver();
        width=ui.width;crop=new Crop(width,ui.mode);front=ui.front;fps=ui.fps;
        displayAngle=ui.getDisplay().getRotation()*90;
        worker.post(()->open(out));
    }
    void describe(String event){
        if(Diagnostics.active==null)return;
        Diagnostics.event(event+" "+crop.w+"x"+crop.h+" target_fps="+fps+" front="+front+
            " profile="+Grade.names[profile]+" ten="+ten+" curve_confirmed="+confirmed+
            " lut="+ui.look+" strength="+ui.amount+" preview_only="+ui.monitor+" eco="+ui.economy+
            " zebra="+ui.zebra+" iso="+ui.iso+" shutter_den="+ui.shutter+" zoom="+ui.zoom);
    }
    void fail(){
        if(Looper.myLooper()!=worker.getLooper()){worker.post(this::fail);return;}
        if(closed)return;
        describe("failure="+stage);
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
            rotation=(info.get(SENSOR_ORIENTATION)+(front?displayAngle:-displayAngle)+360)%360;
            stage="HLG10, 24 fps или HEVC Main10";
            if(ten && (profile!=Grade.LOG||fps!=24||crop.w!=3840||crop.h!=2160||!TenBit.supported(info))){
                fail();return;
            }
            stage="10-битный OpenGL";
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
                    stage="Кадр HLG10 или вывод GPU";
                    pipe.frame(crop,rotation,w,h,ui.look,ui.amount,ui.monitor);
                    if(!ready){
                        ready=true;describe("ready");
                        ui.runOnUiThread(()->{if(ui.engine==this)ui.ready();});
                    }
                }catch(Exception e){fail();}
            },worker);
            stage="Поток камеры HLG10";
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
                            params.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,new Range<>(24,24));
                            sc.setSessionParameters(params.build());
                            d.createCaptureSession(sc);
                        }else d.createCaptureSession(Collections.singletonList(pipe.input),callback,ui.camera);
                    }catch(Exception e){fail();}
                }
                public void onDisconnected(CameraDevice d){d.close();fail();}
                public void onError(CameraDevice d,int n){Diagnostics.event("camera_error="+n);d.close();fail();}
            };
            String selected=id;
            ui.camera.post(()->{
                if(closed)return;
                try{manager.openCamera(selected,state,ui.camera);}
                catch(Exception e){fail();}
            });
            worker.postDelayed(()->{if(!ready && !closed)fail();},8000);
        }catch(Exception e){fail();}
    }
    void apply(){
        if(closed||session==null)return;
        try{
            CaptureRequest.Builder b=device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            b.addTarget(pipe.input);
            Range<Float> zoom=info.get(CONTROL_ZOOM_RATIO_RANGE);
            if(zoom!=null)b.set(CaptureRequest.CONTROL_ZOOM_RATIO,zoom.clamp(ui.zoom));
            Range<Integer> fixed=new Range<>(fps,fps);
            if(Arrays.asList(info.get(CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)).contains(fixed))
                b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,fixed);
            if(Boolean.TRUE.equals(info.get(CONTROL_AWB_LOCK_AVAILABLE)))b.set(CaptureRequest.CONTROL_AWB_LOCK,ui.wb);
            Float near=info.get(LENS_INFO_MINIMUM_FOCUS_DISTANCE);
            if(ui.focus>=0 && near!=null && near>0){
                b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_OFF);
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE,Math.min(ui.focus,near));
            }
            if(ui.iso>0 && info.get(SENSOR_INFO_SENSITIVITY_RANGE)!=null){
                b.set(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_OFF);
                b.set(CaptureRequest.SENSOR_SENSITIVITY,info.get(SENSOR_INFO_SENSITIVITY_RANGE).clamp(ui.iso));
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,1000000000L/ui.shutter);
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
                ui.saved(null,note);return;
            }
        }catch(Exception ignored){}
        if(!ok && u!=null)try{resolver.delete(u,null,null);}catch(Exception ignored){}
        ui.saved(null,note);
    }
    void photo(){
        if(closed){ui.saved(null,null);return;}
        try{
            Bitmap bitmap=pipe.photo(crop,rotation,Grade.fileLook(ui.look,ui.amount,ui.monitor),ui.amount);
            ui.files.execute(()->savePhoto(bitmap));
        }catch(RuntimeException e){ui.saved(null,null);}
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
            describe(sound?"start_audio":"start_silent");
            pending=create(true);
            fd=resolver.openFileDescriptor(pending,"rw");
            if(ten){
                hardware=new HardwareVideo(()->worker.post(()->{if(hardware!=null)stop();}));
                sink=hardware.prepare(fd.getFileDescriptor(),rotation,sound);
                pipe.attach(sink);
                pipe.originNs=hardware.start();
                started=true;
                ui.runOnUiThread(()->{if(ui.engine==this)ui.recording();});
                return;
            }
            recorder=new MediaRecorder(ui);
            if(sound)recorder.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setVideoSize(crop.w,crop.h);
            recorder.setVideoFrameRate(fps);
            recorder.setVideoEncodingBitRate(Math.max(6000000,crop.w*crop.h*6));
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            if(sound){
                recorder.setAudioEncodingBitRate(160000);
                recorder.setAudioSamplingRate(48000);
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            }
            recorder.setOrientationHint(rotation);
            recorder.setOutputFile(fd.getFileDescriptor());
            recorder.setOnErrorListener((r,a,b)->{if(r==recorder){Diagnostics.event("AVC error="+a+"/"+b);stop();}});
            recorder.prepare();
            sink=recorder.getSurface();pipe.attach(sink);
            recorder.start();started=true;
            ui.runOnUiThread(()->{if(ui.engine==this)ui.recording();});
        }catch(Exception e){Diagnostics.event("start_error="+e.getClass().getSimpleName());stop();}
    }
    void stop(){
        if(pending==null && recorder==null && hardware==null){ui.saved(null,null);return;}
        Diagnostics.event("stop");
        long stopTime=SystemClock.elapsedRealtime();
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
                    TenBit.Result result=TenBit.inspect(file.getFileDescriptor(),fps);
                    if(ten)videoName=videoName.replace("PENDING",result.main10?"10BIT":"CHECK");
                    note=result.note(ten);
                    if(Diagnostics.active!=null){
                        Cadence c=result.cadence;
                        Diagnostics.event("inspect_ms="+(SystemClock.elapsedRealtime()-stopTime)+" "+note+
                            " frames="+c.count+" gaps="+c.gaps+" max_us="+c.longest+" duplicate_pts="+c.repeated+
                            " reversed="+c.backwards+" interrupted="+(hw!=null && hw.interrupted()));
                    }
                    if(hw!=null && hw.interrupted())note="Запись прервана · "+note;
                }
            }catch(RuntimeException e){note="Файл сохранён без проверки";}
            finally{
                if(file!=null)try{file.close();}catch(IOException ignored){}
            }
            if(!ok)Diagnostics.event("finalize_failed");
            publish(uri,ok,note);
        });
    }
    void close(){
        if(closed)return;
        closed=true;
        if(recorder!=null||hardware!=null)stop();
        ui.camera.post(()->{
            if(session!=null)session.close();
            if(device!=null)device.close();
        });
        pipe.close();
    }
}
