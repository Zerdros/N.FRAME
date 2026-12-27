package studio.rinnco.frame;

import android.content.*;
import android.graphics.*;
import android.hardware.camera2.*;
import android.media.MediaRecorder;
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
    final boolean front;
    final Crop crop;
    final int width,fps,displayAngle;
    volatile int w,h;
    int rotation;
    CameraDevice device;
    CameraCaptureSession session;
    CameraCharacteristics info;
    boolean closed,ready,started;
    MediaRecorder recorder;
    ParcelFileDescriptor fd;
    Uri pending;
    Surface sink;

    Engine(CameraScreen ui,Surface out,int w,int h){
        this.ui=ui;this.w=w;this.h=h;worker=ui.worker;resolver=ui.getContentResolver();
        width=ui.width;crop=new Crop(width,ui.mode);front=ui.front;fps=ui.fps;
        displayAngle=ui.getDisplay().getRotation()*90;
        worker.post(()->open(out));
    }
    void fail(){
        if(closed)return;
        close();
        ui.runOnUiThread(()->{if(ui.engine==this)ui.error();});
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
            pipe.open(out,width);
            pipe.feed.setOnFrameAvailableListener(t->{
                if(closed)return;
                try{
                    pipe.flat=ui.flat;
                    pipe.zebra=ui.zebra;
                    pipe.frame(crop,rotation,w,h,ui.look,ui.amount,ui.monitor);
                    if(ui.hist){
                        int[] bins=pipe.readHistogram(crop,rotation,ui.look,ui.amount);
                        if(bins!=null)ui.runOnUiThread(()->{
                            if(ui.engine==this){ui.bins=bins;ui.guide.invalidate();}
                        });
                    }
                    if(!ready){
                        ready=true;
                        ui.runOnUiThread(()->{if(ui.engine==this)ui.ready();});
                    }
                }catch(Exception e){fail();}
            },worker);
            manager.openCamera(id,new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice d){
                    if(closed){d.close();return;}
                    device=d;
                    try{
                        d.createCaptureSession(Collections.singletonList(pipe.input),new CameraCaptureSession.StateCallback(){
                            public void onConfigureFailed(CameraCaptureSession s){s.close();fail();}
                            public void onConfigured(CameraCaptureSession s){
                                if(closed){s.close();return;}
                                session=s;apply();
                            }
                        },worker);
                    }catch(Exception e){fail();}
                }
                public void onDisconnected(CameraDevice d){d.close();fail();}
                public void onError(CameraDevice d,int n){d.close();fail();}
            },worker);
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
            session.setRepeatingRequest(b.build(),null,worker);
        }catch(Exception e){fail();}
    }
    Uri create(boolean video)throws IOException{
        ContentValues v=new ContentValues();
        v.put("relative_path","DCIM/N.FRAME");
        v.put("_display_name","NF_"+System.currentTimeMillis()+(video?".mp4":".jpg"));
        v.put("mime_type",video?"video/mp4":"image/jpeg");
        v.put("is_pending",1);
        Uri u=resolver.insert(video?MediaStore.Video.Media.EXTERNAL_CONTENT_URI:MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v);
        if(u==null)throw new IOException();
        return u;
    }
    void publish(Uri u,boolean ok){
        try{
            if(ok){
                ContentValues v=new ContentValues();v.put("is_pending",0);
                if(resolver.update(u,v,null,null)==1){ui.saved(u);return;}
            }
        }catch(Exception ignored){}
        if(u!=null)try{resolver.delete(u,null,null);}catch(Exception ignored){}
        ui.saved(null);
    }
    void photo(){
        if(closed)return;
        Uri u=null;boolean ok=false;
        try{
            Bitmap b=pipe.photo(crop,rotation,ui.monitor?0:ui.look,ui.amount);
            u=create(false);
            try(OutputStream out=resolver.openOutputStream(u)){
                ok=b.compress(Bitmap.CompressFormat.JPEG,96,out);
            }finally{b.recycle();}
        }catch(Exception e){ok=false;}
        publish(u,ok);
    }
    void start(boolean sound){
        if(closed||recorder!=null)return;
        try{
            pending=create(true);
            fd=resolver.openFileDescriptor(pending,"rw");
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
            recorder.setOnErrorListener((r,a,b)->{if(r==recorder)stop();});
            recorder.prepare();
            sink=recorder.getSurface();pipe.encoder=pipe.window(sink);
            recorder.start();started=true;
            ui.runOnUiThread(()->{if(ui.engine==this)ui.recording();});
        }catch(Exception e){stop();}
    }
    void stop(){
        pipe.detach();
        boolean ok=false;
        if(recorder!=null){
            try{if(started){recorder.stop();ok=true;}}catch(Exception ignored){}
            recorder.release();recorder=null;
        }
        if(sink!=null)sink.release();
        sink=null;started=false;
        if(fd!=null)try{fd.close();}catch(Exception ignored){}
        fd=null;publish(pending,ok);pending=null;
    }
    void close(){
        if(closed)return;
        closed=true;
        if(recorder!=null)stop();
        if(session!=null)session.close();
        if(device!=null)device.close();
        pipe.close();
    }
}
