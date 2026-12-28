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
    static final int WIDTH=3840,HEIGHT=2160;
    static String problem(CameraCharacteristics info,int fps){
        try{
            DynamicRangeProfiles profiles=info.get(REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES);
            if(profiles==null||!profiles.getSupportedProfiles().contains(DynamicRangeProfiles.HLG10))return "Нет HLG10";
            Range<Integer>[] targets=info.get(CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if(targets==null||!Arrays.asList(targets).contains(new Range<>(fps,fps)))return "Нет фиксированной частоты Camera2";
            android.hardware.camera2.params.StreamConfigurationMap map=info.get(SCALER_STREAM_CONFIGURATION_MAP);
            if(map!=null){
                android.util.Size size=new android.util.Size(WIDTH,HEIGHT);
                Class<android.graphics.SurfaceTexture> type=android.graphics.SurfaceTexture.class;
                if(!Arrays.asList(map.getOutputSizes(type)).contains(size))return "Нет потока 4K";
                if(!VideoMode.fastEnough(map.getOutputMinFrameDuration(type,size),fps))return "Камера медленнее в 4K";
            }
            return encoders(fps).isEmpty()?"Нет подходящего HEVC Main10":null;
        }catch(RuntimeException e){return "Не удалось проверить режим";}
    }
    private static volatile List<String>[] cached;
    @SuppressWarnings("unchecked")
    static synchronized List<String> encoders(int fps){
        if(cached==null)cached=new List[VideoMode.rates.length];
        int i=Arrays.binarySearch(VideoMode.rates,fps);
        if(i<0)return Collections.emptyList();
        if(cached[i]==null)cached[i]=Collections.unmodifiableList(findEncoders(fps));
        return cached[i];
    }
    private static List<String> findEncoders(int fps){
        List<String> names=new ArrayList<>();
        for(MediaCodecInfo codec:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
            if(!codec.isEncoder()||!codec.isHardwareAccelerated()||codec.isAlias())continue;
            try{
                MediaCodecInfo.CodecCapabilities caps=codec.getCapabilitiesForType("video/hevc");
                if(!caps.getVideoCapabilities().areSizeAndRateSupported(WIDTH,HEIGHT,fps)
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
        boolean complete,audioTrack;
        long videoUs,audioUs;
        final Cadence cadence;
        Result(int fps){cadence=new Cadence(fps);}
        String note(boolean ten){
            String format=ten?(main10?"4K Main10":"Main10 не подтверждён"):"AVC";
            if(!complete)return format+" · проверка FPS прервана";
            if(cadence.count<12)return format+" · короткая запись";
            return String.format(Locale.US,"%s · %.2f кадр/с",format,cadence.average())+
                (cadence.warn()?" · нестабильно · паузы: "+cadence.gaps+" · макс. "+Math.round(cadence.longest/1000.)+" мс":"");
        }
    }
    static Result inspect(FileDescriptor fd,int fps){
        Result r=new Result(fps);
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
                r.main10="video/hevc".equals(mime) && f.getInteger(MediaFormat.KEY_WIDTH)==WIDTH &&
                    f.getInteger(MediaFormat.KEY_HEIGHT)==HEIGHT && Hevc.main10Uhd(f.getByteBuffer("csd-0"));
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
