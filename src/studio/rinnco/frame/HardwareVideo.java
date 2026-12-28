package studio.rinnco.frame;

import android.media.*;
import android.view.Surface;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import static android.media.MediaCodec.*;
import static android.media.MediaFormat.*;
import static android.media.MediaCodecInfo.CodecProfileLevel.*;

// HEVC frames are drained independently of both EGL and the camera callbacks.
// Audio is opt-in. The two tracks use the same monotonic time origin.
final class HardwareVideo {
    private static final int RATE=48000;
    private MediaCodec video,audio;
    private AudioRecord mic;
    private MediaMuxer mux;
    private Thread videoThread,audioThread;
    private final Runnable error;
    private volatile long deadline=Long.MAX_VALUE;
    private volatile boolean failed;
    private boolean running;
    private int vid=-1,aud=-1;
    private long videoCount;
    private int pendingBytes;
    private final ArrayDeque<Packet> pending=new ArrayDeque<>();
    private static final class Packet {
        final int track;
        final ByteBuffer bytes;
        final BufferInfo info=new BufferInfo();
        Packet(int track,ByteBuffer src,BufferInfo b){
            this.track=track;
            bytes=ByteBuffer.allocateDirect(b.size);
            ByteBuffer slice=src.duplicate();
            slice.limit(b.offset+b.size).position(b.offset);
            bytes.put(slice).flip();
            info.set(0,b.size,b.presentationTimeUs,b.flags);
        }
    }
    HardwareVideo(Runnable error){this.error=error;}

    Surface prepare(FileDescriptor output,int rotation,boolean sound)throws IOException{
        MediaFormat f=createVideoFormat(MIMETYPE_VIDEO_HEVC,TenBit.WIDTH,TenBit.HEIGHT);
        f.setInteger(KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(KEY_PROFILE,HEVCProfileMain10);
        f.setInteger(KEY_FRAME_RATE,TenBit.FPS);
        f.setInteger(KEY_BIT_RATE,TenBit.RATE);
        f.setInteger(KEY_I_FRAME_INTERVAL,1);
        f.setInteger(KEY_MAX_B_FRAMES,0);
        f.setInteger(KEY_COLOR_STANDARD,COLOR_STANDARD_BT709);
        f.setInteger(KEY_COLOR_RANGE,COLOR_RANGE_LIMITED);
        // Custom N-Log is already baked into RGB. Do not tag this as HLG.
        f.setInteger(KEY_COLOR_TRANSFER,COLOR_TRANSFER_SDR_VIDEO);
        Surface surface=null;
        for(String name:TenBit.encoders()){
            MediaCodec candidate=null;
            try{
                candidate=MediaCodec.createByCodecName(name);
                candidate.configure(f,null,null,CONFIGURE_FLAG_ENCODE);
                surface=candidate.createInputSurface();
                video=candidate;
                if(Diagnostics.active!=null)Diagnostics.event("encoder="+name);
                break;
            }catch(IOException|RuntimeException e){release(candidate);}
        }
        if(video==null)throw new IOException("No hardware HEVC Main10 encoder");
        try{
            mux=new MediaMuxer(output,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            mux.setOrientationHint(rotation);
            if(sound){
                int channel=AudioFormat.CHANNEL_IN_MONO,pcm=AudioFormat.ENCODING_PCM_16BIT;
                int size=AudioRecord.getMinBufferSize(RATE,channel,pcm);
                if(size<=0)throw new IOException("Audio unavailable");
                mic=new AudioRecord(MediaRecorder.AudioSource.CAMCORDER,RATE,channel,pcm,Math.max(size*2,16384));
                if(mic.getState()!=AudioRecord.STATE_INITIALIZED)throw new IOException("Microphone unavailable");
                audio=MediaCodec.createEncoderByType(MIMETYPE_AUDIO_AAC);
                MediaFormat a=createAudioFormat(MIMETYPE_AUDIO_AAC,RATE,1);
                a.setInteger(KEY_AAC_PROFILE,AACObjectLC);
                a.setInteger(KEY_BIT_RATE,128000);
                audio.configure(a,null,null,CONFIGURE_FLAG_ENCODE);
            }
            return surface;
        }catch(IOException|RuntimeException e){surface.release();throw e;}
    }
    long start(){
        video.start();
        if(audio!=null){
            audio.start();mic.startRecording();
            if(mic.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IllegalStateException();
        }
        long origin=System.nanoTime();
        videoThread=new Thread(()->pump(true),"HEVC output");
        videoThread.start();
        if(audio!=null){
            audioThread=new Thread(()->pump(false),"AAC capture");
            audioThread.start();
        }
        return origin;
    }
    private synchronized void format(boolean isVideo,MediaFormat f){
        if(isVideo)vid=mux.addTrack(f);else aud=mux.addTrack(f);
        if(vid<0 || audio!=null && aud<0)return;
        mux.start();running=true;
        while(!pending.isEmpty()){
            Packet pkt=pending.remove();
            mux.writeSampleData(pkt.track,pkt.bytes,pkt.info);
        }
        pendingBytes=0;
    }
    private synchronized void sample(boolean isVideo,ByteBuffer data,BufferInfo info){
        int track=isVideo?vid:aud;
        if(isVideo)videoCount++;
        info.presentationTimeUs=Math.max(0,info.presentationTimeUs);
        if(!running){
            // Bounded only until the other encoder announces its format.
            if((pendingBytes+=info.size)>8*1024*1024||pending.size()>=128)throw new IllegalStateException();
            pending.add(new Packet(track,data,info));
        }else mux.writeSampleData(track,data,info);
    }
    private void pump(boolean isVideo){
        MediaCodec codec=isVideo?video:audio;
        BufferInfo info=new BufferInfo();
        long samples=0;
        boolean sent=false;
        try{
            while((isVideo||!failed) && System.nanoTime()<deadline){
                if(!isVideo&&!sent){
                    int index=audio.dequeueInputBuffer(10000);
                    if(index>=0){
                        ByteBuffer input=audio.getInputBuffer(index);input.clear();
                        boolean closing=deadline!=Long.MAX_VALUE;
                        int n=closing?0:mic.read(input,Math.min(2048,input.capacity()),AudioRecord.READ_BLOCKING);
                        if(n<=0){
                            if(deadline==Long.MAX_VALUE)throw new IllegalStateException();
                            n=0;sent=true;
                        }
                        audio.queueInputBuffer(index,0,n,samples*1000000L/RATE,sent?BUFFER_FLAG_END_OF_STREAM:0);
                        samples+=n/2;
                    }
                }
                int index=codec.dequeueOutputBuffer(info,isVideo||sent?30000:0);
                while(index!=INFO_TRY_AGAIN_LATER){
                    if(index==INFO_OUTPUT_FORMAT_CHANGED)format(isVideo,codec.getOutputFormat());
                    if(index>=0){
                        try{
                            if(info.size>0 && (info.flags&BUFFER_FLAG_CODEC_CONFIG)==0)
                                sample(isVideo,codec.getOutputBuffer(index),info);
                        }finally{codec.releaseOutputBuffer(index,false);}
                        if((info.flags&BUFFER_FLAG_END_OF_STREAM)!=0)return;
                    }
                    index=codec.dequeueOutputBuffer(info,0);
                }
            }
            failed=true;
        }catch(RuntimeException e){
            if(Diagnostics.active!=null)Diagnostics.event((isVideo?"HEVC":"AAC")+" error="+e.getClass().getSimpleName());
            failed=true;
            if(deadline==Long.MAX_VALUE)error.run();
        }
    }
    private static void release(MediaCodec codec){
        if(codec!=null)try{codec.release();}catch(RuntimeException ignored){}
    }
    void end(){
        deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
        if(videoThread!=null)try{video.signalEndOfInputStream();}catch(RuntimeException e){failed=true;}
        if(mic!=null)try{mic.stop();}catch(RuntimeException ignored){}
    }
    // Called on the file executor after the EGL output has been detached.
    boolean finish(){
        boolean ok=false;
        try{
            if(videoThread!=null)videoThread.join();
            if(audioThread!=null)audioThread.join();
            if(running){mux.stop();ok=videoCount>0;}
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(RuntimeException ignored){}
        finally{
            release(video);release(audio);
            if(mic!=null)try{mic.release();}catch(RuntimeException ignored){}
            if(mux!=null)try{mux.release();}catch(RuntimeException ignored){}
            pending.clear();
        }
        return ok;
    }
    boolean interrupted(){return failed;}
}
