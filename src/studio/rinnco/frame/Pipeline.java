package studio.rinnco.frame;

import android.graphics.*;
import android.opengl.*;
import android.view.Surface;
import java.nio.*;
import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;
import static android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES;

final class Pipeline {
    EGLDisplay display;
    EGLConfig cfg;
    EGLContext ctx;
    EGLSurface screen,encoder;
    SurfaceTexture feed;
    Surface input;
    float[] matrix=new float[16];
    FloatBuffer vertices=buf(), uv=buf();
    int program;
    EGLSurface sample;
    int rangeLoc,matrixLoc,lookLoc,amountLoc,zebraLoc,flatLoc,logLoc;
    float[] captureUV,previewUV;
    int previewRotation=-1,previewWidth,previewHeight;
    boolean economy,skip;
    long previousTexture=-1;
    private EGLSurface current;
    private float[] extraUV;
    private int uvOffset=-1;
    int zebra,tech,assist,techLoc,assistLoc,userTexture;
    boolean previewOnly,bypass,hlg;
    Cube loaded;
    void upload(Cube cube){
        if(cube==null||cube==loaded)return;
        glActiveTexture(GL_TEXTURE2);
        glBindTexture(GL_TEXTURE_2D,userTexture);
        if(ten)glTexImage2D(GL_TEXTURE_2D,0,GLES30.GL_RGB10_A2,1089,33,0,GL_RGBA,
            GLES30.GL_UNSIGNED_INT_2_10_10_10_REV,cube.packed);
        else glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,1089,33,0,GL_RGBA,GL_UNSIGNED_BYTE,cube.bytes);
        glActiveTexture(GL_TEXTURE0);
        loaded=cube;
    }
    boolean flat,ten;
    volatile boolean softwareLog;
    int vertexBuffer;
    // Nikon N-Log Specification 1.0, pp. 4–5. HLG 75% is our reference
    // white (linear 0.26496). The encoder maps normalized RGB to legal range.
    static final String HLG=
        "uniform int technical;vec3 fromHLG(vec3 v,int preset,float strength){v=clamp(v,0.,1.);"+
        "vec3 lin=mix(v*v/3.,(exp((v-.55991073)/.17883277)+.28466892)/12.,step(vec3(.5),v));"+
        "vec3 scene=lin/.26496256;"+
        "if(technical==5)return v;"+
        "if(technical==0&&(preset==0||strength<=0.)){"+
        "vec3 toe=650.*pow(scene+.0075,vec3(1./3.));"+
        "vec3 high=150.*log(max(scene,vec3(.328)))+619.;"+
        "return (mix(toe,high,step(vec3(.328),scene))-64.)/876.;}"+
        // Creative LUTs expect display RGB. Compress highlights before the OETF.
        "vec3 rgb=mat3(1.660491,-.124550,-.018151,-.587641,1.132900,-.100579,-.072850,-.008349,1.118730)*scene;"+
        "float peak=max(max(rgb.r,rgb.g),rgb.b);"+
        "float knee=technical==2?.43:(technical==4?.55:.65);"+
        "if(peak>knee)rgb*=(1.-(1.-knee)*(1.-knee)/(peak+1.-2.*knee))/peak;"+
        "float sat=technical==3?.90:(technical==4?.78:1.);"+
        "rgb=mix(vec3(dot(rgb,vec3(.2126,.7152,.0722))),rgb,sat);"+
        "rgb=max(rgb,vec3(0.));"+
        "return mix(4.5*rgb,1.099*pow(rgb,vec3(.45))-.099,step(vec3(.018),rgb));}";
    static final String YUV=
        "uniform highp __samplerExternal2DY2YEXT tex;uniform int fullRange;"+
        "vec3 cameraRGB(){vec3 v=texture(tex,u).rgb;"+
        "vec3 yuv=fullRange==1?v-vec3(0.,512./1023.,512./1023.):"+
        "(v*1023.-vec3(64.,512.,512.))/vec3(876.,896.,896.);"+
        "return yuv.xxx+vec3(1.4746*yuv.z,-.164553*yuv.y-.571353*yuv.z,1.8814*yuv.y);}";
    boolean yuv;
    int fullRange;
    long offset,lastStamp,originNs;
    static FloatBuffer buf(){return ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();}
    static void check(boolean ok){if(!ok)throw new IllegalStateException();}
    void bind(EGLSurface s){if(s!=current){check(eglMakeCurrent(display,s,s,ctx));current=s;}}
    EGLSurface window(Surface s){
        EGLSurface e=eglCreateWindowSurface(display,cfg,s,new int[]{EGL_NONE},0);
        check(e!=EGL_NO_SURFACE);
        return e;
    }
    boolean glGetIntegerv10(){
        int[] bits=new int[1];
        for(int channel:new int[]{GL_RED_BITS,GL_GREEN_BITS,GL_BLUE_BITS}){
            glGetIntegerv(channel,bits,0);
            if(bits[0]<10)return false;
        }
        return true;
    }
    void shader(int type,String src){
        if(ten){
            if(type==GL_VERTEX_SHADER){
                src="#version 300 es\n"+src.replace("attribute ","in ").replace("varying ","out ");
            }else{
                String extension=yuv?"GL_EXT_YUV_target":"GL_OES_EGL_image_external_essl3";
                String camera=yuv?YUV:"uniform highp samplerExternalOES tex;vec3 cameraRGB(){return texture(tex,u).rgb;}";
                src="#version 300 es\n#extension "+extension+" : require\n"+
                    src.substring(src.indexOf("precision highp"))
                    .replace("varying highp vec2 u; uniform samplerExternalOES tex;","in highp vec2 u;out highp vec4 pixel;"+camera+HLG)
                    .replace("texture2D(tex,u).rgb","fromHLG(cameraRGB(),look,amount)")
                    .replace("texture2D(","texture(").replace("gl_FragColor","pixel");
            }
        }
        src=src.replace("PEAK",ten?
            "if(assist==1&&fwidth(lum)>.047)c=vec3(1.,.2,.12);":
            "if(assist==1&&abs(lum-dot(texture2D(tex,clamp(u+vec2(.0008,0.),0.,1.)).rgb,weights))>.09)c=vec3(1.,.2,.12);");
        int n=glCreateShader(type);
        glShaderSource(n,src);glCompileShader(n);
        int[] ok=new int[1];glGetShaderiv(n,GL_COMPILE_STATUS,ok,0);check(ok[0]!=0);
        glAttachShader(program,n);glDeleteShader(n);
    }
    void open(Surface out,int width,boolean useTen){
        ten=useTen;
        display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
        int[] v=new int[2];
        check(eglInitialize(display,v,0,v,1));
        EGLConfig[] configs=new EGLConfig[1];
        int[] spec={EGL_RED_SIZE,ten?10:8,EGL_GREEN_SIZE,ten?10:8,EGL_BLUE_SIZE,ten?10:8,EGL_ALPHA_SIZE,ten?2:8,
            EGL_SURFACE_TYPE,EGL_WINDOW_BIT|EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,ten?0x0040:EGL_OPENGL_ES2_BIT,0x3142,1,EGL_NONE};
        check(eglChooseConfig(display,spec,0,configs,0,1,v,0)&&v[0]>0);
        cfg=configs[0];
        ctx=eglCreateContext(display,cfg,EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,ten?3:2,EGL_NONE},0);
        screen=window(out);bind(screen);
        if(ten){
            check(glGetIntegerv10());
            yuv=glGetString(GL_EXTENSIONS).contains("GL_EXT_YUV_target");
        }
        program=glCreateProgram();
        shader(GL_VERTEX_SHADER,"attribute vec2 p,t; uniform mat4 m; varying highp vec2 u; void main(){gl_Position=vec4(p,0.,1.);u=(m*vec4(t,0.,1.)).xy;}");
        shader(GL_FRAGMENT_SHADER,"#extension GL_OES_EGL_image_external : require\n"+
          "precision highp float; varying highp vec2 u; uniform samplerExternalOES tex; uniform highp sampler2D atlas;"+
          "uniform highp sampler2D customTable; uniform int assist;uniform int look; uniform float amount, zebra, flatMode, softwareLog, rows;"+
          "void main(){vec3 c=texture2D(tex,u).rgb;vec3 weights=vec3(.2126,.7152,.0722);"+
          "if(softwareLog>.5){vec3 v=clamp(c,0.,1.);"+
          "vec3 lin=mix(v/4.5,pow((v+.099)/1.099,vec3(1./.45)),step(vec3(.081),v));"+
          "c=.08+.82*log2(1.+15.*lin)/4.;}"+
          "if(flatMode>0.5)c=mix(vec3(dot(c,weights)),c,.78)*.84+.08;"+
          "vec3 source=c;"+
          "if(look==13&&amount>0.){vec3 p=clamp(c,0.,1.)*32.;float slice=floor(p.b);"+
          "vec2 xy=vec2(p.r+slice*33.+.5,p.g+.5)/vec2(1089.,33.);"+
          "c=mix(c,mix(texture2D(customTable,xy).rgb,texture2D(customTable,xy+vec2(1./33.,0.)).rgb,fract(p.b)),amount);}"+
          "else if(look>0&&amount>0.){vec3 p=clamp(c,0.,1.)*32.;float slice=floor(p.b);"+
          "vec2 xy=vec2(p.r+slice*33.+.5,p.g+float(look)*33.+.5)/vec2(1089.,rows);"+
          "vec3 a=texture2D(atlas,xy).rgb;vec3 b=texture2D(atlas,xy+vec2(1./33.,0.)).rgb;"+
          "c=mix(c,mix(a,b,fract(p.b)),amount);}"+
          "float lum=dot(source,weights);"+
          "if(assist==2)c=lum<.03?vec3(.36,0.,.65):lum<.1?vec3(.1,.25,1.):lum>.95?vec3(1.,0.,0.):lum>.85?vec3(1.,.8,0.):abs(lum-.42)<.035?vec3(.2,.8,.35):vec3(lum);"+
          "PEAK"+
          "if(zebra>0. && dot(c,weights)>=zebra){float stripe=step(.5,fract((gl_FragCoord.x+gl_FragCoord.y)/22.));"+
          "c=mix(c,vec3(stripe),.76);}gl_FragColor=vec4(c,1.);}");
        glBindAttribLocation(program,0,"p");glBindAttribLocation(program,1,"t");
        glLinkProgram(program);glGetProgramiv(program,GL_LINK_STATUS,v,0);check(v[0]!=0);
        glUseProgram(program);
        techLoc=glGetUniformLocation(program,"technical");
        assistLoc=glGetUniformLocation(program,"assist");
        glActiveTexture(GL_TEXTURE2);glGenTextures(1,v,0);userTexture=v[0];
        glBindTexture(GL_TEXTURE_2D,userTexture);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,1,1,0,GL_RGBA,GL_UNSIGNED_BYTE,null);
        glUniform1i(glGetUniformLocation(program,"customTable"),2);
        glActiveTexture(GL_TEXTURE0);
        rangeLoc=glGetUniformLocation(program,"fullRange");
        matrixLoc=glGetUniformLocation(program,"m");
        lookLoc=glGetUniformLocation(program,"look");
        amountLoc=glGetUniformLocation(program,"amount");
        zebraLoc=glGetUniformLocation(program,"zebra");
        flatLoc=glGetUniformLocation(program,"flatMode");
        logLoc=glGetUniformLocation(program,"softwareLog");

        vertices.put(new float[]{-1,-1,1,-1,-1,1,1,1}).rewind();
        glEnableVertexAttribArray(0);glEnableVertexAttribArray(1);
        glGenBuffers(1,v,0);vertexBuffer=v[0];glBindBuffer(GL_ARRAY_BUFFER,vertexBuffer);
        glBufferData(GL_ARRAY_BUFFER,128,null,GL_DYNAMIC_DRAW);
        glBufferSubData(GL_ARRAY_BUFFER,0,32,vertices);
        glVertexAttribPointer(0,2,GL_FLOAT,false,0,0);
        glVertexAttribPointer(1,2,GL_FLOAT,false,0,32);
        glGenTextures(1,v,0);glBindTexture(GL_TEXTURE_EXTERNAL_OES,v[0]);
        for(int p:new int[]{GL_TEXTURE_MIN_FILTER,GL_TEXTURE_MAG_FILTER})glTexParameteri(GL_TEXTURE_EXTERNAL_OES,p,GL_LINEAR);
        for(int p:new int[]{GL_TEXTURE_WRAP_S,GL_TEXTURE_WRAP_T})glTexParameteri(GL_TEXTURE_EXTERNAL_OES,p,GL_CLAMP_TO_EDGE);
        feed=new SurfaceTexture(v[0]);
        glActiveTexture(GL_TEXTURE1);glGenTextures(1,v,0);glBindTexture(GL_TEXTURE_2D,v[0]);
        for(int param:new int[]{GL_TEXTURE_MIN_FILTER,GL_TEXTURE_MAG_FILTER})glTexParameteri(GL_TEXTURE_2D,param,GL_LINEAR);
        for(int param:new int[]{GL_TEXTURE_WRAP_S,GL_TEXTURE_WRAP_T})glTexParameteri(GL_TEXTURE_2D,param,GL_CLAMP_TO_EDGE);
        if(ten)glTexImage2D(GL_TEXTURE_2D,0,GLES30.GL_RGB10_A2,Looks.WIDTH,Looks.HEIGHT,
            0,GL_RGBA,GLES30.GL_UNSIGNED_INT_2_10_10_10_REV,Looks.atlas10());
        else glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,Looks.WIDTH,Looks.HEIGHT,0,GL_RGBA,GL_UNSIGNED_BYTE,Looks.atlas());
        glUniform1i(glGetUniformLocation(program,"atlas"),1);
        glUniform1f(glGetUniformLocation(program,"rows"),Looks.HEIGHT);
        glActiveTexture(GL_TEXTURE0);

        feed.setDefaultBufferSize(width,width*9/16);
        input=new Surface(feed);
    }
    private void uploadUV(int offset,float[] coords){
        uv.clear();uv.put(coords).rewind();
        glBufferSubData(GL_ARRAY_BUFFER,offset,32,uv);
    }
    void draw(EGLSurface dest,int w,int h,float[] coords,int look,float amount){
        drawAt(dest,0,0,w,h,coords,look,amount);
    }
    private void drawAt(EGLSurface dest,int x,int y,int w,int h,float[] coords,int look,float amount){
        bind(dest);glViewport(x,y,w,h);
        int slot=coords==previewUV?32:coords==captureUV?64:96;
        if(slot==96 && coords!=extraUV){uploadUV(slot,coords);extraUV=coords;}
        if(slot!=uvOffset){
            glVertexAttribPointer(1,2,GL_FLOAT,false,0,slot);
            uvOffset=slot;
        }
        if(yuv)glUniform1i(rangeLoc,fullRange);
        glUniformMatrix4fv(matrixLoc,1,false,matrix,0);
        boolean clean=dest==encoder&&previewOnly||dest==screen&&bypass;
        glUniform1i(techLoc,hlg?5:clean?0:tech);
        glUniform1i(assistLoc,dest==screen?assist:0);
        glUniform1i(lookLoc,clean||hlg?0:look);
        glUniform1f(amountLoc,amount);
        glUniform1f(zebraLoc,dest==screen?zebra*.01f:0);
        glUniform1f(flatLoc,flat?1:0);
        glUniform1f(logLoc,softwareLog?1:0);
        glDrawArrays(GL_TRIANGLE_STRIP,0,4);
    }
    private Crop lastCrop;
    void frame(Crop crop,int rotation,int w,int h,int look,float amount,boolean monitor){
        // The GL context stays current on the encoder during skipped previews.
        feed.updateTexImage();
        long stamp=feed.getTimestamp();
        if(stamp==previousTexture)return;
        previousTexture=stamp;
        feed.getTransformMatrix(matrix);
        Crop.sensorAxes(matrix);
        if(ten){
            int ds=feed.getDataSpace();
            check(android.hardware.DataSpace.getTransfer(ds)==android.hardware.DataSpace.TRANSFER_HLG);
            check(android.hardware.DataSpace.getStandard(ds)==android.hardware.DataSpace.STANDARD_BT2020);
            fullRange=android.hardware.DataSpace.getRange(ds)==android.hardware.DataSpace.RANGE_FULL?1:0;
        }
        if(lastCrop!=crop||previewRotation!=rotation||previewWidth!=w||previewHeight!=h){
            lastCrop=crop;
            previewRotation=rotation;previewWidth=w;previewHeight=h;
            previewUV=crop.preview(rotation,w,h);
            captureUV=crop.uv(0,false);
            uploadUV(32,previewUV);uploadUV(64,captureUV);
        }
        if(encoder!=null && stamp>lastStamp){
            // Preserve camera cadence, using the recorder clock as the origin.
            lastStamp=stamp;
            if(offset==0)offset=System.nanoTime()-lastStamp-originNs;
            draw(encoder,crop.w,crop.h,captureUV,Grade.fileLook(look,amount,monitor),amount);
            check(EGLExt.eglPresentationTimeANDROID(display,encoder,lastStamp+offset));
            check(eglSwapBuffers(display,encoder));
        }
        if(encoder!=null && economy && (skip=!skip))return;
        draw(screen,w,h,previewUV,look,amount);
        check(eglSwapBuffers(display,screen));
    }
    private final ByteBuffer scopePixels=ByteBuffer.allocateDirect(128*72*4);
    long scopeTime;
    void waveform(CameraScreen ui,Crop crop,int rotation,int look,float amount){
        long now=android.os.SystemClock.elapsedRealtime();
        if(now-scopeTime<220)return;
        scopeTime=now;
        if(sample==null)sample=eglCreatePbufferSurface(display,cfg,new int[]{EGL_WIDTH,448,EGL_HEIGHT,448,EGL_NONE},0);
        if(sample==EGL_NO_SURFACE)return;
        try{
            drawAt(sample,0,0,128,72,crop.uv(rotation,true),look,amount);
            scopePixels.clear();
            glReadPixels(0,0,128,72,GL_RGBA,GL_UNSIGNED_BYTE,scopePixels);
            float[] dots=new float[128*72*2];
            for(int i=0;i<128*72;i++){
                int r=scopePixels.get()&255,g=scopePixels.get()&255,b=scopePixels.get()&255;
                scopePixels.get();
                dots[2*i]=i%128;
                dots[2*i+1]=64-(r*.2126f+g*.7152f+b*.0722f)/4;
            }
            ui.wave=dots;ui.guide.postInvalidate();
        }finally{bind(screen);}
    }
    Bitmap[] thumbnails(Crop crop,int rotation){
        final int edge=112,cols=4,count=Looks.names.length;
        final int width=cols*edge,height=edge*((count+cols-1)/cols);
        if(sample==null)sample=eglCreatePbufferSurface(display,cfg,new int[]{EGL_WIDTH,width,EGL_HEIGHT,height,EGL_NONE},0);
        if(sample==EGL_NO_SURFACE)return null;
        Bitmap[] result=new Bitmap[count];
        ByteBuffer pixels=ByteBuffer.allocateDirect(width*height*4);
        float[] coords=crop.uv(rotation,true);
        for(int i=0;i<8;i+=2)coords[i]=.5f+(coords[i]-.5f)*crop.h/crop.w;
        try{
            for(int k=0;k<count;k++)drawAt(sample,k%cols*edge,k/cols*edge,edge,edge,coords,k,1);
            glReadPixels(0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
            check(glGetError()==GL_NO_ERROR);
        }finally{bind(screen);}
        Bitmap all=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        all.copyPixelsFromBuffer(pixels);
        for(int k=0;k<count;k++)result[k]=Bitmap.createBitmap(all,k%cols*edge,k/cols*edge,edge,edge);
        all.recycle();
        return result;
    }
    Bitmap photo(Crop crop,int rot,int look,float amount){
        int w=rot%180==0?crop.w:crop.h,h=rot%180==0?crop.h:crop.w;
        EGLSurface target=eglCreatePbufferSurface(display,cfg,new int[]{EGL_WIDTH,w,EGL_HEIGHT,h,EGL_NONE},0);
        try{
            draw(target,w,h,crop.uv(rot,true),look,amount);
            int rows=CaptureGuard.stripRows(h);
            ByteBuffer data=ByteBuffer.allocateDirect(w*rows*4);
            Bitmap strip=Bitmap.createBitmap(w,rows,Bitmap.Config.ARGB_8888);
            try{
                Bitmap out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                Canvas canvas=new Canvas(out);
                for(int y=0;y<h;y+=rows){
                    data.clear();
                    glReadPixels(0,y,w,rows,GL_RGBA,GL_UNSIGNED_BYTE,data);
                    check(glGetError()==GL_NO_ERROR);
                    data.rewind();strip.copyPixelsFromBuffer(data);
                    canvas.drawBitmap(strip,0,y,null);
                }
                return out;
            }finally{strip.recycle();}
        }finally{bind(screen);eglDestroySurface(display,target);}
    }
    void attach(Surface surface){
        encoder=window(surface);
        if(ten){
            bind(encoder);
            check(glGetIntegerv10());
            bind(screen);
        }
    }
    void detach(){
        originNs=offset=lastStamp=0;skip=false;
        if(encoder!=null){eglMakeCurrent(display,screen,screen,ctx);current=screen;eglDestroySurface(display,encoder);encoder=null;}
    }
    void close(){
        if(input!=null)input.release();
        if(feed!=null)feed.release();
        if(display==null)return;
        detach();
        eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        if(sample!=null && sample!=EGL_NO_SURFACE)eglDestroySurface(display,sample);
        if(screen!=null)eglDestroySurface(display,screen);
        if(ctx!=null)eglDestroyContext(display,ctx);
        eglTerminate(display);eglReleaseThread();
    }
}
