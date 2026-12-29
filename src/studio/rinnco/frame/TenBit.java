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
    static Range<Integer> target(CameraCharacteristics info,int fps){
        Range<Integer>[] choices=info.get(CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        Range<Integer> best=null;
        if(choices!=null)for(Range<Integer> r:choices){
            if(VideoMode.betterRange(fps,r.getLower(),r.getUpper(),best==null?-1:best.getLower()))best=r;
        }
        return best;
    }
    static Range<Integer> previewTarget(CameraCharacteristics info,int fps){
        Range<Integer>[] choices=info.get(CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        Range<Integer> best=null;
        if(choices!=null)for(Range<Integer> r:choices)
            if(r.getUpper()==fps&&(best==null||r.getLower()>best.getLower()))best=r;
        return best;
    }
    static String problem(CameraCharacteristics info,int fps,int width,Crop crop){
        try{
            DynamicRangeProfiles profiles=info.get(REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES);
            if(profiles==null||!profiles.getSupportedProfiles().contains(DynamicRangeProfiles.HLG10))return "Нет HLG10";
            if(target(info,fps)==null)return fps==60?"Camera2 не предлагает диапазон до 60 FPS":"Нет фиксированной частоты Camera2";
            android.hardware.camera2.params.StreamConfigurationMap map=info.get(SCALER_STREAM_CONFIGURATION_MAP);
            if(map!=null){
                android.util.Size size=new android.util.Size(width,width*9/16);
                Class<android.graphics.SurfaceTexture> type=android.graphics.SurfaceTexture.class;
                if(!Arrays.asList(map.getOutputSizes(type)).contains(size))return "Размер потока недоступен";
                if(!VideoMode.fastEnough(map.getOutputMinFrameDuration(type,size),fps))return "Камера медленнее в этом размере";
            }
            return encoders(fps,crop).isEmpty()?"Нет подходящего HEVC Main10":null;
        }catch(RuntimeException e){return "Не удалось проверить режим";}
    }
    private static final Map<String,List<String>> cached=new HashMap<>();
    static synchronized List<String> encoders(int fps,Crop crop){
        String key=crop.w+"x"+crop.h+"@"+fps;
        return cached.computeIfAbsent(key,k->Collections.unmodifiableList(findEncoders(fps,crop)));
    }
    private static List<String> findEncoders(int fps,Crop crop){
        List<String> names=new ArrayList<>();
        for(MediaCodecInfo codec:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
            if(!codec.isEncoder()||!codec.isHardwareAccelerated()||codec.isAlias())continue;
            try{
                MediaCodecInfo.CodecCapabilities caps=codec.getCapabilitiesForType("video/hevc");
                if(!caps.getVideoCapabilities().areSizeAndRateSupported(crop.w,crop.h,fps)
                    ||!caps.getVideoCapabilities().getBitrateRange().contains(VideoMode.bitrate(fps)))continue;
                boolean surface=false;
                for(int fmt:caps.colorFormats)if(fmt==MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)surface=true;
                if(surface)for(MediaCodecInfo.CodecProfileLevel pl:caps.profileLevels){
                    if(pl.profile==HEVCProfileMain10||pl.profile==HEVCProfileMain10HDR10||pl.profile==HEVCProfileMain10HDR10Plus){
                        names.add(codec.getName());break;
                    }
                }
            }catch(IllegalArgumentException ignored){}
        }
        return names;
    }
    static final class Result {
        boolean main10;
        String dimensions="";
        boolean complete,audioTrack;
        long videoUs,audioUs;
        final Cadence cadence;
        Result(int fps,int floor){cadence=new Cadence(fps,floor);}
        String note(boolean ten){
            String format=ten?(main10?dimensions+" Main10":"Main10 не подтверждён"):"AVC";
            if(!complete)return format+" · проверка FPS прервана";
            return format+" · "+cadence.summary();
        }
    }
    static Result inspect(FileDescriptor fd,int fps,int floor,Crop crop){
        Result r=new Result(fps,floor);
        MediaExtractor ex=new MediaExtractor();
        try{
            ex.setDataSource(fd);
            int video=-1;
            for(int i=0;i<ex.getTrackCount();i++){
                MediaFormat f=ex.getTrackFormat(i);
                String mime=f.getString(MediaFormat.KEY_MIME);
                if(mime==null)continue;
                long duration=f.containsKey(MediaFormat.KEY_DURATION)?f.getLong(MediaFormat.KEY_DURATION):0;
                if(mime.startsWith("audio/")){r.audioTrack=true;r.audioUs=duration;}
                if(!mime.startsWith("video/")||video>=0)continue;
                video=i;r.videoUs=duration;
                r.dimensions=crop.w+"×"+crop.h;
                r.main10="video/hevc".equals(mime) && f.getInteger(MediaFormat.KEY_WIDTH)==crop.w &&
                    f.getInteger(MediaFormat.KEY_HEIGHT)==crop.h && Hevc.main10(f.getByteBuffer("csd-0"),crop.w,crop.h);
            }
            if(video>=0){
                ex.selectTrack(video);
                for(long pts=ex.getSampleTime();pts>=0;pts=ex.getSampleTime()){
                    r.cadence.add(pts);
                    if(!ex.advance())break;
                }
                r.cadence.finish();
                r.complete=r.cadence.count>0;
            }
        }catch(Exception ignored){}finally{ex.release();}
        return r;
    }
}
