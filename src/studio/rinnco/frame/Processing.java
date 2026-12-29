package studio.rinnco.frame;

import android.hardware.camera2.*;
import android.hardware.camera2.params.RggbChannelVector;

import static android.hardware.camera2.CameraCharacteristics.*;

final class Processing {
    static boolean has(int[] values,int target){
        if(values!=null)for(int value:values)if(value==target)return true;
        return false;
    }
    static void set(CameraCharacteristics info,CaptureRequest.Builder b,
                    CaptureRequest.Key<Integer> key,CameraCharacteristics.Key<int[]> modes,int... choices){
        if(!info.getAvailableCaptureRequestKeys().contains(key))return;
        int[] values=info.get(modes);
        for(int value:choices)if(has(values,value)){b.set(key,value);return;}
    }
    static void minimal(CameraCharacteristics info,CaptureRequest.Builder b){
        set(info,b,CaptureRequest.EDGE_MODE,EDGE_AVAILABLE_EDGE_MODES,EDGE_MODE_OFF);
        set(info,b,CaptureRequest.NOISE_REDUCTION_MODE,NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES,
            NOISE_REDUCTION_MODE_MINIMAL,NOISE_REDUCTION_MODE_OFF);
        set(info,b,CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES,
            CONTROL_VIDEO_STABILIZATION_MODE_OFF);
        set(info,b,CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION,
            LENS_OPTICAL_STABILIZATION_MODE_ON);
    }
    static boolean manualColor(CameraCharacteristics info){
        return has(info.get(REQUEST_AVAILABLE_CAPABILITIES),REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)
            &&has(info.get(CONTROL_AWB_AVAILABLE_MODES),CONTROL_AWB_MODE_OFF);
    }
    static void kelvin(CaptureRequest.Builder b,int temperature,android.hardware.camera2.params.ColorSpaceTransform matrix){
        // Approximate gains relative to daylight. Sensor-specific tuning still required.
        float ratio=temperature/5500f;
        b.set(CaptureRequest.CONTROL_AWB_MODE,CONTROL_AWB_MODE_OFF);
        b.set(CaptureRequest.COLOR_CORRECTION_MODE,COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
        b.set(CaptureRequest.COLOR_CORRECTION_GAINS,new RggbChannelVector(
            Math.max(1,2*ratio),1,1,Math.max(1,1.7f/ratio)));
        b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM,
            matrix);
    }
}
