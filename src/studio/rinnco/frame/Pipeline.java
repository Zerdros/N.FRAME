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
    long offset,lastStamp;
    static FloatBuffer buf(){return ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();}
    static void check(boolean ok){if(!ok)throw new IllegalStateException();}
    void bind(EGLSurface s){check(eglMakeCurrent(display,s,s,ctx));}
    EGLSurface window(Surface s){
        EGLSurface e=eglCreateWindowSurface(display,cfg,s,new int[]{EGL_NONE},0);
        check(e!=EGL_NO_SURFACE);
        return e;
    }
    void shader(int type,String src){
        int n=glCreateShader(type);
        glShaderSource(n,src);glCompileShader(n);
        int[] ok=new int[1];glGetShaderiv(n,GL_COMPILE_STATUS,ok,0);check(ok[0]!=0);
        glAttachShader(program,n);glDeleteShader(n);
    }
    void open(Surface out,int width){
        display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
        int[] v=new int[2];
        check(eglInitialize(display,v,0,v,1));
        EGLConfig[] configs=new EGLConfig[1];
        int[] spec={EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,
            EGL_SURFACE_TYPE,EGL_WINDOW_BIT|EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,0x3142,1,EGL_NONE};
        check(eglChooseConfig(display,spec,0,configs,0,1,v,0)&&v[0]>0);
        cfg=configs[0];
        ctx=eglCreateContext(display,cfg,EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE},0);
        screen=window(out);bind(screen);
        program=glCreateProgram();
        shader(GL_VERTEX_SHADER,"attribute vec2 p,t; uniform mat4 m; varying highp vec2 u; void main(){gl_Position=vec4(p,0.,1.);u=(m*vec4(t,0.,1.)).xy;}");
        shader(GL_FRAGMENT_SHADER,"#extension GL_OES_EGL_image_external : require\n"+
          "precision highp float; varying highp vec2 u; uniform samplerExternalOES tex; uniform int look; uniform float amount;"+
          "void main(){vec3 c=texture2D(tex,u).rgb;vec3 d=c;float l=dot(c,vec3(.2126,.7152,.0722));"+
          "if(look==1)d=mix(vec3(l),c,.78)*.84+.08;"+
          "if(look==2)d=c*vec3(1.09,1.,.88)+vec3(-.04,.035,.075)*(1.-l);"+
          "if(look==3)d=mix(vec3(l),c,smoothstep(.04,.32,abs(c.r-c.g))*.85+.12)*vec3(.96,1.,1.04);"+
          "if(look==4)d=mix(c,l*vec3(1.85,.35,.23),smoothstep(.0,.4,l));"+
          "if(look==5)d=mix(c,l*vec3(.29,1.43,.47),smoothstep(.0,.32,l));"+
          "gl_FragColor=vec4(mix(c,d,amount),1.);}");
        glBindAttribLocation(program,0,"p");glBindAttribLocation(program,1,"t");
        glLinkProgram(program);glGetProgramiv(program,GL_LINK_STATUS,v,0);check(v[0]!=0);
        glUseProgram(program);
        vertices.put(new float[]{-1,-1,1,-1,-1,1,1,1}).rewind();
        glEnableVertexAttribArray(0);glEnableVertexAttribArray(1);
        glVertexAttribPointer(0,2,GL_FLOAT,false,0,vertices);
        glGenTextures(1,v,0);glBindTexture(GL_TEXTURE_EXTERNAL_OES,v[0]);
        for(int p:new int[]{GL_TEXTURE_MIN_FILTER,GL_TEXTURE_MAG_FILTER})glTexParameteri(GL_TEXTURE_EXTERNAL_OES,p,GL_LINEAR);
        for(int p:new int[]{GL_TEXTURE_WRAP_S,GL_TEXTURE_WRAP_T})glTexParameteri(GL_TEXTURE_EXTERNAL_OES,p,GL_CLAMP_TO_EDGE);
        feed=new SurfaceTexture(v[0]);
        feed.setDefaultBufferSize(width,width*9/16);
        input=new Surface(feed);
    }
    void draw(EGLSurface dest,int w,int h,float[] coords,int look,float amount){
        bind(dest);glViewport(0,0,w,h);
        uv.clear();uv.put(coords).rewind();glVertexAttribPointer(1,2,GL_FLOAT,false,0,uv);
        glUniformMatrix4fv(glGetUniformLocation(program,"m"),1,false,matrix,0);
        glUniform1i(glGetUniformLocation(program,"look"),look);
        glUniform1f(glGetUniformLocation(program,"amount"),amount);
        glDrawArrays(GL_TRIANGLE_STRIP,0,4);
    }
    void frame(Crop crop,int rotation,int w,int h,int look,float amount,boolean monitor){
        bind(screen);feed.updateTexImage();feed.getTransformMatrix(matrix);
        if(encoder!=null && feed.getTimestamp()>lastStamp){
            // Preserve camera cadence, using the recorder clock as the origin.
            lastStamp=feed.getTimestamp();
            if(offset==0)offset=System.nanoTime()-lastStamp;
            draw(encoder,crop.w,crop.h,crop.uv(0,false),monitor?0:look,amount);
            EGLExt.eglPresentationTimeANDROID(display,encoder,lastStamp+offset);
            check(eglSwapBuffers(display,encoder));
        }
        draw(screen,w,h,crop.uv(rotation,false),look,amount);
        check(eglSwapBuffers(display,screen));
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
        if(screen!=null)eglDestroySurface(display,screen);
        if(ctx!=null)eglDestroyContext(display,ctx);
        eglTerminate(display);eglReleaseThread();
    }
}
