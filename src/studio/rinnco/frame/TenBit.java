package studio.rinnco.frame;

import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.params.DynamicRangeProfiles;
import android.media.*;
import android.util.Range;
import java.io.FileDescriptor;
import java.util.*;
import static android.hardware.camera2.CameraCharacteristics.*;
import static android.media.MediaCodecInfo.CodecProfileLevel.*;

final class TenBit {
    static final int WIDTH=3840,HEIGHT=2160,FPS=24;
    static final int RATE=40000000;
    static boolean supported(CameraCharacteristics info){
        DynamicRangeProfiles profiles=info.get(REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES);
        Range<Integer>[] targets=info.get(CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if(profiles==null||!profiles.getSupportedProfiles().contains(DynamicRangeProfiles.HLG10)
            ||targets==null||!Arrays.asList(targets).contains(new Range<>(FPS,FPS)))return false;
        for(MediaCodecInfo codec:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
            if(!codec.isEncoder()||!codec.isHardwareAccelerated())continue;
            try{
                MediaCodecInfo.CodecCapabilities caps=codec.getCapabilitiesForType("video/hevc");
                if(!caps.getVideoCapabilities().areSizeAndRateSupported(WIDTH,HEIGHT,FPS))continue;
                boolean surface=false;
                for(int fmt:caps.colorFormats)if(fmt==MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)surface=true;
                if(surface)for(MediaCodecInfo.CodecProfileLevel pl:caps.profileLevels)
                    if(pl.profile==HEVCProfileMain10||pl.profile==HEVCProfileMain10HDR10||pl.profile==HEVCProfileMain10HDR10Plus)return true;
            }catch(IllegalArgumentException ignored){}
        }
        return false;
    }
    static void configure(MediaRecorder r){
        r.setVideoSize(WIDTH,HEIGHT);
        r.setVideoFrameRate(FPS);
        r.setVideoEncodingBitRate(RATE);
        r.setVideoEncoder(MediaRecorder.VideoEncoder.HEVC);
        r.setVideoEncodingProfileLevel(HEVCProfileMain10,HEVCMainTierLevel51);
    }
    static final class Result {
        boolean main10;
        double fps;
        String note(){
            if(!main10)return "Файл сохранён · 4K Main10 не подтверждён";
            if(fps<=0)return "4K Main10 · слишком короткий ролик для оценки FPS";
            return String.format(Locale.US,"4K Main10 · %.2f кадр/с%s",fps,Math.abs(fps-24)>.5?" · отклонение от 24":"");
        }
    }
    static Result inspect(FileDescriptor fd){
        Result r=new Result();
        MediaExtractor ex=new MediaExtractor();
        try{
            ex.setDataSource(fd);
            for(int i=0;i<ex.getTrackCount();i++){
                MediaFormat f=ex.getTrackFormat(i);
                if(!"video/hevc".equals(f.getString(MediaFormat.KEY_MIME)))continue;
                if(f.getInteger(MediaFormat.KEY_WIDTH)!=WIDTH||f.getInteger(MediaFormat.KEY_HEIGHT)!=HEIGHT)break;
                r.main10=Hevc.main10Uhd(f.getByteBuffer("csd-0"));
                ex.selectTrack(i);
                long min=Long.MAX_VALUE,max=-1;
                int count=0;
                while(count<240 && ex.getSampleTime()>=0){
                    long t=ex.getSampleTime();
                    min=Math.min(min,t);max=Math.max(max,t);count++;
                    if(!ex.advance())break;
                }
                if(count>=12&&max>min)r.fps=1e6*(count-1)/(max-min);
                break;
            }
        }catch(Exception ignored){}finally{ex.release();}
        return r;
    }
}
