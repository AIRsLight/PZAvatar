package bridge;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import static org.lwjgl.opengl.GL40.glBlendFunci;

public final class TransparencyTest {
    static Pack p;
    static Rig rig;
    static final Matrix4f eye=new Matrix4f().ortho(-1,1,-1,1,.1f,10).lookAt(0,0,-2,0,0,0,0,1,0);
    static final Matrix4f world=new Matrix4f();
    static final Lighting lighting=new Lighting().deferred(new org.joml.Vector3f(0,0,-2),0,1,0,0);
    static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    static void near(float got,float expected,String key){
        check(Math.abs(got-expected)<.006,key+" expected "+expected+" got "+got);
    }
    static Pack.Mesh layer(float z,int queue,int mode,boolean write,float red,float green,float blue,float alpha){
        var v=BufferUtils.createByteBuffer(64*3);
        for(float[] point:new float[][]{{-1,-1},{0,1},{1,-1}}){
            v.putFloat(point[0]).putFloat(point[1]).putFloat(z);
            v.putFloat(0).putFloat(0).putFloat(-1).putFloat(0).putFloat(0);
            v.putInt(0).putInt(0).putInt(0).putInt(0);
            v.putFloat(1).putFloat(0).putFloat(0).putFloat(0);
        }
        var ebo=BufferUtils.createByteBuffer(12).putInt(0).putInt(1).putInt(2).flip();
        var part=new Pack.Part(-1,new float[]{red,green,blue,alpha},new float[]{1,1,0,0},
            mode==Pack.CUTOUT?.5f:-1f,0,new float[]{0,1,1,1},null,ebo,-1,queue,mode,write);
        return new Pack.Mesh("triangle",v.flip(),new Pack.Part[]{part});
    }
    static Pack.Mesh red(float z,int queue){return layer(z,queue,2,false,1,0,0,.5f);}
    static Pack.Mesh singleSided(int mode){
        var m=layer(0,2000,0,true,1,1,1,1);
        var old=m.parts()[0];
        m.parts()[0]=new Pack.Part(old.texture(),old.color(),old.st(),old.cutoff(),mode,old.tone(),null,old.indices());
        return m;
    }
    static Pack.Mesh blue(float z,int queue){return layer(z,queue,2,false,0,0,1,.5f);}
    static float[] pixels(int a){
        glReadBuffer(GL_COLOR_ATTACHMENT0+a);
        float[] rgba=new float[4];
        glReadPixels(32,32,1,1,GL_RGBA,GL_FLOAT,rgba);
        check(glGetError()==GL_NO_ERROR,"GL error");
        return rgba;
    }
    static float[] iso(Pack.Mesh... layers){
        System.arraycopy(layers,0,p.meshes,0,layers.length);
        glDisable(GL_BLEND);glEnable(GL_DEPTH_TEST);glDepthMask(true);
        glBlendFuncSeparate(GL_ONE,GL_ZERO,GL_SRC_ALPHA,GL_ONE);
        glBlendEquationSeparate(GL_FUNC_REVERSE_SUBTRACT,GL_FUNC_ADD);
        glClearColor(0,0,0,0);glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        var r=new Renderer();
        r.draw(rig,eye,world,false,false,.5f,1,1,1,1,false);
        check(!glIsEnabled(GL_BLEND) && glGetBoolean(GL_DEPTH_WRITEMASK) &&
            glGetInteger(GL_BLEND_EQUATION_RGB)==GL_FUNC_REVERSE_SUBTRACT && glGetInteger(GL_BLEND_SRC_ALPHA)==GL_SRC_ALPHA,"state leak");
        var result=pixels(0);r.dispose();
        empty();
        return result;
    }
    static void empty(){Arrays.fill(p.meshes,new Pack.Mesh("empty",BufferUtils.createByteBuffer(0),new Pack.Part[0]));}
    static final float[] one={1,1,1,1},zero={0,0,0,0},unit={1,1,0,0};
    static final Pack.CapSettings cap=new Pack.CapSettings(unit,unit,1,0,false,false,false,false);
    static void clear(){
        glDisable(GL_BLEND);glDepthMask(true);glDepthFunc(GL_LESS);glBlendEquation(GL_FUNC_ADD);
        glClearColor(0,0,0,0);glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
    }
    static void coverage(){
        empty();
        for(boolean reverse:new boolean[]{false,true})
        for(float room:new float[]{.07f,.9f})for(int alpha:new int[]{128,230,253,254,255}){
            var texels=BufferUtils.createByteBuffer(32);
            for(int j=0;j<8;j++)texels.put((byte)255).put((byte)0).put((byte)0).put((byte)(j==0?alpha:255));
            p.images[0]=new Pack.Image(8,1,texels.flip());
            p.meshes[0]=layer(.2f,2000,0,true,0,0,1,1);
            var partial=p.meshes[1]=layer(-.3f,2460,2,true,1,1,1,1);
            var base=partial.parts()[0];
            partial.parts()[0]=new Pack.Part(0,base.color(),new float[]{1,1,.0625f,.5f},0,0,base.tone(),
                null,base.indices(),-1,2460,Pack.BLEND,true);
            var r=new Renderer();
            clear();
            var projection=new Matrix4f(eye);
            if(reverse){
                projection.scaleLocal(1,1,-1);
                glClearDepth(0);glClear(GL_DEPTH_BUFFER_BIT);glDepthFunc(GL_GREATER);
            }
            glBlendFuncSeparate(GL_ONE,GL_ZERO,GL_ONE,GL_ZERO);
            glActiveTexture(GL_TEXTURE15);
            int reserved=glGenTextures();
            glBindTexture(GL_TEXTURE_2D,reserved);
            r.draw(rig,projection,world,true,false,.5f,1,room,room,room,0,projection,lighting);
            check(!glIsEnabled(GL_BLEND) && glGetInteger(GL_BLEND_SRC_RGB)==GL_ONE &&
                glGetInteger(GL_DEPTH_FUNC)==(reverse?GL_GREATER:GL_LESS) && glGetBoolean(GL_DEPTH_WRITEMASK) &&
                glGetInteger(GL_TEXTURE_BINDING_2D)==reserved,"layer state restoration");
            glDeleteTextures(reserved);glActiveTexture(GL_TEXTURE0);
            var pixel=pixels(0);
            near(pixel[0],alpha/255f,"albedo red");
            near(pixel[2],1-alpha/255f,"albedo blue");
            near(pixel[3],31f/255,"material tag");
            near(pixels(2)[0],room,"deferred light");
            near(pixels(1)[3],1,"foreground normal");
            glClear(GL_COLOR_BUFFER_BIT);
            glClearBufferfv(GL_COLOR,1,one);
            glDisable(GL_BLEND);glDepthMask(false);
            glDepthFunc(reverse?GL_GEQUAL:GL_LEQUAL);
            r.glass(rig,projection,world,false,room,room,room,0,lighting);
            near(pixels(1)[0],1,"no second glass contribution");
            near(pixels(0)[0],0,"no additive albedo");
            r.dispose();glClearDepth(1);
        }
        empty();clear();
        p.meshes[0]=layer(-.1f,3000,Pack.BLEND,true,1,1,1,.04f);
        var lens=new Renderer();
        lens.draw(rig,eye,world,true,false,.5f,1,1,1,1,0,eye,lighting);
        near(pixels(0)[3],0,"4% lens must stay out of G-buffer");
        glClearBufferfv(GL_COLOR,1,one);
        glEnable(GL_BLEND);glBlendEquation(GL_FUNC_ADD);
        glBlendFunci(0,GL_ONE,GL_ONE);glBlendFunci(1,GL_ZERO,GL_ONE_MINUS_SRC_COLOR);
        lens.glass(rig,eye,world,false,1,1,1,0,lighting);
        near(pixels(1)[0],.96f,"4% lens reveal");
        lens.dispose();clear();
        System.out.println("PASS: partial depth-writing texture, 20 dark/bright and reversed depth samples, opacity, material tag, GL state, 4% VP lens");
    }
    static float[] finish(int mask,int secondMask,boolean metal,boolean spec,boolean matcap){
        empty();clear();
        var source=p.meshes[0]=layer(0,2000,0,true,.25f,.25f,.25f,1);
        var old=source.parts()[0];
        var none=new Pack.MapUV(-1,unit);
        var c=matcap?new Pack.SecondCap(one,1,0,secondMask,1,0,0,0,cap):null;
        var f=spec || metal?new Pack.Finish(spec,metal,false,false,1,one,1,1,.04f,.5f,.1f,
            1,1,none,none,new Pack.MapUV(mask,unit),3,one):null;
        var surface=new Pack.Surface(-1,0,null,cap,c,f);
        var t=new Pack.Toon(0,zero,zero,zero,-1,zero,new float[]{1,1,1},-1,zero,-1,
            zero,0,-1,-1,0,Pack.Highlights.LEGACY,Pack.Glow.LEGACY,surface);
        source.parts()[0]=new Pack.Part(-1,old.color(),unit,-1,0,old.tone(),t,old.indices());
        var r=new Renderer();
        r.draw(rig,eye,world,true,false,.5f,1,1,1,1,1,eye,
            new Lighting().deferred(new org.joml.Vector3f(0,0,-2),0,0,-1,1));
        var result=pixels(0);r.dispose();return result;
    }
    static void coatings(){
        p.images[0]=new Pack.Image(1,1,ByteBuffer.wrap(new byte[]{-1,-1,-1,-1}));
        p.images[1]=new Pack.Image(1,1,ByteBuffer.wrap(new byte[]{0,-1,0,-1}));
        p.images[2]=new Pack.Image(1,1,ByteBuffer.wrap(new byte[]{0,0,0,-1}));
        p.images[3]=new Pack.Image(1,1,ByteBuffer.wrap(new byte[]{-64,-64,-64,-1}));
        float[] base=finish(-1,-1,false,false,false);
        float[] green=finish(-1,1,false,false,true);
        float[] masked=finish(2,-1,true,true,false);
        float[] reflection=finish(-1,-1,true,false,false);
        float[] direct=finish(-1,-1,false,true,false);
        near(base[0],.25f,"matte swatch");
        near(green[0],base[0],"no red leakage");
        near(green[2],base[2],"no blue leakage");
        near(masked[0],base[0],"masked metal must stay matte");
        check(green[1]>.95 && reflection[0]>base[0]+.10f && direct[0]>base[0]+.10f,"missing MatCap 2 or reflection");
        System.out.printf(Locale.ROOT,"PASS: MatCap 2 green %.3f, mask %.3f, metal %.3f, directional specular %.3f%n",green[1],masked[0],reflection[0],direct[0]);
    }
    static void test(){
        float[] baseline=iso(layer(0,2000,0,true,1,1,1,1));
        check(baseline[0]>.1,"test surface");
        float normal=iso(singleSided(2))[3];
        check(normal>.99f && iso(singleSided(1))[3]<.01f,"front and back selection");
        world.scaling(-1,1,1);
        near(iso(singleSided(2))[3],normal,"negative model scale");
        world.identity();
        eye.scaleLocal(-1,1,1);
        near(iso(singleSided(2))[3],normal,"mirrored clip");
        eye.scaleLocal(-1,1,1);
        float[] a=iso(red(-.5f,3000),blue(.5f,3000));
        near(a[0],baseline[0]*.5f,"equal queue near");near(a[2],baseline[2]*.25f,"equal queue far");near(a[3],.75f,"alpha over");
        a=iso(red(-.5f,3000),blue(.5f,3100));
        near(a[0],baseline[0]*.25f,"queue first");near(a[2],baseline[2]*.5f,"queue last");
        a=iso(blue(-.5f,3100),layer(0,2000,0,true,0,1,0,1),red(.5f,3000));
        near(a[0],0,"occluded");near(a[1],baseline[1]*.5f,"opaque under glass");near(a[2],baseline[2]*.5f,"front glass");
        a=iso(layer(-.5f,3000,2,true,1,0,0,.5f),blue(.5f,3100));
        near(a[2],0,"ZWrite");
        a=iso(layer(-.5f,3000,2,false,1,1,1,.04f),layer(.5f,2450,1,true,1,0,0,.3f));
        near(a[0],baseline[0]*.04f,"4% lens");near(a[3],.04f,"4% over cutout");
        p.meshes[0]=red(-.5f,3000);p.meshes[1]=blue(.5f,3000);
        var r=new Renderer();
        glDisable(GL_BLEND);glDepthMask(true);glClearColor(0,0,0,0);
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        r.draw(rig,eye,world,true,false,.5f,1,1,1,1,0,eye,lighting);
        near(pixels(0)[0],0,"gbuffer empty");near(pixels(1)[0],0,"normals untouched");near(pixels(3)[0],0,"velocity untouched");
        check(r.hasGlass(),"glass requested");
        glClearBufferfv(GL_COLOR,1,new float[]{1,1,1,1});
        glEnable(GL_BLEND);glBlendEquation(GL_FUNC_ADD);
        glBlendFunci(0,GL_ONE,GL_ONE);glBlendFunci(1,GL_ZERO,GL_ONE_MINUS_SRC_COLOR);glBlendFunci(2,GL_ONE,GL_ONE);
        glDepthMask(false);r.glass(rig,eye,world,false,1,1,1,0,lighting);
        float[] sum=pixels(0),reveal=pixels(1),dist=pixels(2);
        near(sum[0],.5f/(float)Math.sqrt(1.5),"glassy red");near(sum[2],.5f/(float)Math.sqrt(2.5),"glassy blue");
        near(reveal[0],.25f,"reveal");near(dist[0],1,"distance");near(dist[1],.5f,"opacity weight");
        check(!glGetBoolean(GL_DEPTH_WRITEMASK) && glIsEnabled(GL_BLEND),"VP GL state changed");
        r.dispose();
        System.out.printf(Locale.ROOT,"PASS: sorted layers, queue, ZWrite, clip, 4%% lens, no G-buffer pollution, OIT sum %.4f/%.4f reveal %.3f%n",sum[0],sum[2],reveal[0]);
    }
    public static void main(String[] args)throws Exception{
        p=Pack.load(Path.of(args[0]));
        check(p.v5 && p.meshes.length>=3,"PZA5 with 3+ meshes required");
        var ids=new TreeMap<String,Integer>();
        Rig.bind.keySet().forEach(k->ids.put(k,ids.size()));
        rig=new Rig(p,ids,null);
        empty();
        if(!glfwInit())throw new AssertionError();
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        var win=glfwCreateWindow(64,64,"Layers",0,0);
        glfwMakeContextCurrent(win);GL.createCapabilities();glViewport(0,0,64,64);
        int fbo=glGenFramebuffers();glBindFramebuffer(GL_FRAMEBUFFER,fbo);
        int[] out=new int[4];
        for(int i=0;i<4;i++){
            int t=glGenTextures();glBindTexture(GL_TEXTURE_2D,t);
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA32F,64,64,0,GL_RGBA,GL_FLOAT,0L);
            glFramebufferTexture2D(GL_FRAMEBUFFER,out[i]=GL_COLOR_ATTACHMENT0+i,GL_TEXTURE_2D,t,0);
        }
        glDrawBuffers(out);
        int depth=glGenRenderbuffers();glBindRenderbuffer(GL_RENDERBUFFER,depth);
        glRenderbufferStorage(GL_RENDERBUFFER,GL_DEPTH_COMPONENT24,64,64);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_DEPTH_ATTACHMENT,GL_RENDERBUFFER,depth);
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"FBO");
        try{test();coverage();coatings();}finally{glfwDestroyWindow(win);glfwTerminate();}
    }
}
