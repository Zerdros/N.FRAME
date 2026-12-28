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
    final ByteBuffer meter=ByteBuffer.allocateDirect(128*72*4);
    long nextMeter;
    int zebra;
    boolean flat,softwareLog,ten;
    int vertexBuffer;
    // The camera supplies HLG in BT.2020. Convert to linear light before N.FRAME log.
    static final String HLG=
        "vec3 fromHLG(vec3 v){v=clamp(v,0.,1.);"+
        "vec3 lin=mix(v*v/3.,(exp((v-.55991073)/.17883277)+.28466892)/12.,step(vec3(.5),v));"+
        "vec3 rgb=mat3(1.660491,-.124550,-.018151,-.587641,1.132900,-.100579,-.072850,-.008349,1.118730)*lin;"+
        "return .08+.82*log2(1.+15.*clamp(rgb,0.,1.))/4.;}";
    static final String YUV=
        "uniform highp __samplerExternal2DY2YEXT tex;uniform int fullRange;"+
        "vec3 cameraRGB(){vec3 v=texture(tex,u).rgb;"+
        "vec3 yuv=fullRange==1?v-vec3(0.,512./1023.,512./1023.):"+
        "(v*1023.-vec3(64.,512.,512.))/vec3(876.,896.,896.);"+
        "return yuv.xxx+vec3(1.4746*yuv.z,-.164553*yuv.y-.571353*yuv.z,1.8814*yuv.y);}";
    boolean yuv;
    int fullRange;
    long offset,lastStamp;
    static FloatBuffer buf(){return ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();}
    static void check(boolean ok){if(!ok)throw new IllegalStateException();}
    void bind(EGLSurface s){check(eglMakeCurrent(display,s,s,ctx));}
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
                    .replace("texture2D(tex,u).rgb","fromHLG(cameraRGB())")
                    .replace("texture2D(","texture(").replace("gl_FragColor","pixel");
            }
        }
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
          "uniform int look; uniform float amount, zebra, flatMode, softwareLog, rows;"+
          "void main(){vec3 c=texture2D(tex,u).rgb;vec3 weights=vec3(.2126,.7152,.0722);"+
          "if(softwareLog>.5){vec3 v=clamp(c,0.,1.);"+
          "vec3 lin=mix(v/4.5,pow((v+.099)/1.099,vec3(1./.45)),step(vec3(.081),v));"+
          "c=.08+.82*log2(1.+15.*lin)/4.;}"+
          "if(flatMode>0.5)c=mix(vec3(dot(c,weights)),c,.78)*.84+.08;"+
          "if(look>0){vec3 p=clamp(c,0.,1.)*32.;float slice=floor(p.b);"+
          "vec2 xy=vec2(p.r+slice*33.+.5,p.g+float(look)*33.+.5)/vec2(1089.,rows);"+
          "vec3 a=texture2D(atlas,xy).rgb;vec3 b=texture2D(atlas,xy+vec2(1./33.,0.)).rgb;"+
          "c=mix(c,mix(a,b,fract(p.b)),amount);}"+
          "if(zebra>0. && dot(c,weights)>=zebra){float stripe=step(.5,fract((gl_FragCoord.x+gl_FragCoord.y)/22.));"+
          "c=mix(c,vec3(stripe),.76);}gl_FragColor=vec4(c,1.);}");
        glBindAttribLocation(program,0,"p");glBindAttribLocation(program,1,"t");
        glLinkProgram(program);glGetProgramiv(program,GL_LINK_STATUS,v,0);check(v[0]!=0);
        glUseProgram(program);
        vertices.put(new float[]{-1,-1,1,-1,-1,1,1,1}).rewind();
        glEnableVertexAttribArray(0);glEnableVertexAttribArray(1);
        glGenBuffers(1,v,0);vertexBuffer=v[0];glBindBuffer(GL_ARRAY_BUFFER,vertexBuffer);
        glBufferData(GL_ARRAY_BUFFER,64,null,GL_DYNAMIC_DRAW);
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
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,Looks.WIDTH,Looks.HEIGHT,0,GL_RGBA,GL_UNSIGNED_BYTE,Looks.atlas());
        glUniform1i(glGetUniformLocation(program,"atlas"),1);
        glUniform1f(glGetUniformLocation(program,"rows"),Looks.HEIGHT);
        glActiveTexture(GL_TEXTURE0);
        sample=eglCreatePbufferSurface(display,cfg,new int[]{EGL_WIDTH,128,EGL_HEIGHT,128,EGL_NONE},0);
        feed.setDefaultBufferSize(width,width*9/16);
        input=new Surface(feed);
    }
    void draw(EGLSurface dest,int w,int h,float[] coords,int look,float amount){
        bind(dest);glViewport(0,0,w,h);
        uv.clear();uv.put(coords).rewind();glBufferSubData(GL_ARRAY_BUFFER,32,32,uv);
        if(yuv)glUniform1i(glGetUniformLocation(program,"fullRange"),fullRange);
        glUniformMatrix4fv(glGetUniformLocation(program,"m"),1,false,matrix,0);
        glUniform1i(glGetUniformLocation(program,"look"),look);
        glUniform1f(glGetUniformLocation(program,"amount"),amount);
        glUniform1f(glGetUniformLocation(program,"zebra"),dest==screen?zebra*.01f:0);
        glUniform1f(glGetUniformLocation(program,"flatMode"),flat?1:0);
        glUniform1f(glGetUniformLocation(program,"softwareLog"),softwareLog?1:0);
        glDrawArrays(GL_TRIANGLE_STRIP,0,4);
    }
    void frame(Crop crop,int rotation,int w,int h,int look,float amount,boolean monitor){
        bind(screen);feed.updateTexImage();feed.getTransformMatrix(matrix);
        if(ten){
            int ds=feed.getDataSpace();
            check(android.hardware.DataSpace.getTransfer(ds)==android.hardware.DataSpace.TRANSFER_HLG);
            check(android.hardware.DataSpace.getStandard(ds)==android.hardware.DataSpace.STANDARD_BT2020);
            fullRange=android.hardware.DataSpace.getRange(ds)==android.hardware.DataSpace.RANGE_FULL?1:0;
        }
        if(encoder!=null && feed.getTimestamp()>lastStamp){
            // Preserve camera cadence, using the recorder clock as the origin.
            lastStamp=feed.getTimestamp();
            if(offset==0)offset=System.nanoTime()-lastStamp;
            draw(encoder,crop.w,crop.h,crop.uv(0,false),Grade.fileLook(look,amount,monitor),amount);
            EGLExt.eglPresentationTimeANDROID(display,encoder,lastStamp+offset);
            check(eglSwapBuffers(display,encoder));
        }
        draw(screen,w,h,crop.uv(rotation,false),look,amount);
        check(eglSwapBuffers(display,screen));
    }
    int[] readHistogram(Crop crop,int rotation,int look,float amount){
        long now=System.nanoTime();
        if(now<nextMeter || sample==EGL_NO_SURFACE)return null;
        nextMeter=now+160000000L;
        try{
            draw(sample,128,72,crop.uv(rotation,false),look,amount);
            meter.clear();
            glReadPixels(0,0,128,72,GL_RGBA,GL_UNSIGNED_BYTE,meter);
            return Looks.histogram(meter);
        }finally{bind(screen);}
    }
    Bitmap[] thumbnails(Crop crop,int rotation){
        if(sample==EGL_NO_SURFACE)return null;
        Bitmap[] result=new Bitmap[Looks.names.length];
        ByteBuffer pixels=ByteBuffer.allocateDirect(112*112*4);
        float[] coords=crop.uv(rotation,true);
        float ratio=(float)crop.w/crop.h;
        for(int i=0;i<8;i+=2)coords[i]=.5f+(coords[i]-.5f)/ratio;
        try{
            for(int k=0;k<result.length;k++){
                draw(sample,112,112,coords,k,1);
                pixels.clear();glReadPixels(0,0,112,112,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
                result[k]=Bitmap.createBitmap(112,112,Bitmap.Config.ARGB_8888);
                result[k].copyPixelsFromBuffer(pixels);
            }
            return result;
        }finally{bind(screen);}
    }
    Bitmap photo(Crop crop,int rot,int look,float amount){
        int w=rot%180==0?crop.w:crop.h,h=rot%180==0?crop.h:crop.w;
        EGLSurface target=eglCreatePbufferSurface(display,cfg,new int[]{EGL_WIDTH,w,EGL_HEIGHT,h,EGL_NONE},0);
        try{
            draw(target,w,h,crop.uv(rot,true),look,amount);
            ByteBuffer data=ByteBuffer.allocateDirect(w*h*4);
            glReadPixels(0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,data);check(glGetError()==GL_NO_ERROR);
            Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            b.copyPixelsFromBuffer(data);return b;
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
        offset=lastStamp=0;
        if(encoder!=null){eglMakeCurrent(display,screen,screen,ctx);eglDestroySurface(display,encoder);encoder=null;}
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
