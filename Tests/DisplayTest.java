package bridge;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import java.nio.*;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.*;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.joml.Matrix4f;
import viewpoint.render.ModelDraws;
import viewpoint.render.SceneData;
import viewpoint.render.FrameContext;
import zombie.core.skinnedmodel.model.ModelInstance;

public final class DisplayTest {
    static final int SIZE=384;
    static final FloatBuffer pixels=BufferUtils.createFloatBuffer(4*SIZE*SIZE);
    static Field field(Class<?> cls,String name)throws Exception{
        Field f=cls.getDeclaredField(name); f.setAccessible(true);return f;
    }
    static void check(boolean ok,String reason){
        if(!ok)throw new AssertionError(reason);
    }
    static int atlas() {
        int fbo=glGenFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER,fbo);
        for(int i=0;i<4;i++){
            int tex=glGenTextures();glBindTexture(GL_TEXTURE_2D,tex);
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA16F,SIZE,SIZE,0,GL_RGBA,GL_FLOAT,0L);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0+i,GL_TEXTURE_2D,tex,0);
        }
        int depth=glGenRenderbuffers();
        glBindRenderbuffer(GL_RENDERBUFFER,depth);
        glRenderbufferStorage(GL_RENDERBUFFER,GL_DEPTH24_STENCIL8,SIZE,SIZE);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_DEPTH_STENCIL_ATTACHMENT,GL_RENDERBUFFER,depth);
        glDrawBuffers(new int[]{GL_COLOR_ATTACHMENT0,GL_COLOR_ATTACHMENT1,GL_COLOR_ATTACHMENT2,GL_COLOR_ATTACHMENT3});
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"incomplete FBO");
        glViewport(0,0,SIZE,SIZE);
        return fbo;
    }
    static void read(int target){
        glReadBuffer(GL_COLOR_ATTACHMENT0+target);
        glReadPixels(0,0,SIZE,SIZE,GL_RGBA,GL_FLOAT,pixels);
        check(glGetError()==GL_NO_ERROR,"GL error");
    }
    static ModelDraws draws(ModelInstance body,ModelInstance coat,ModelInstance item,
                            ModelInstance other,float x,FloatBuffer bones,int count){
        ModelDraws d=new ModelDraws();
        int base=d.palette(bones,count);
        for(var owner:new ModelInstance[]{coat,body,item,other}){
            int idx=d.add(null,owner,null,new Matrix4f().translation(x,0,0),base,base,0,
                ModelDraws.COLOUR|ModelDraws.SELF|ModelDraws.MOTION);
            d.light(idx,.4f,.5f,.6f,1f);
        }
        return d;
    }
    @SuppressWarnings("unchecked")
    public static void main(String[] args)throws Exception {
        System.setProperty("user.home",args[0]);
        Main.main(new String[0]);
        check(Main.enabled(),"Missing test pack");
        check(glfwInit(),"GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long win=glfwCreateWindow(SIZE,SIZE,"Display",0,0);
        check(win!=0,"context");
        glfwMakeContextCurrent(win); GL.createCapabilities(); atlas();
        var ids=new TreeMap<String,Integer>();
        Rig.bind.keySet().stream().sorted().forEach(s->ids.put(s,ids.size()));
        int count=ids.size();
        FloatBuffer bones=BufferUtils.createFloatBuffer(count*16);
        for(int i=0;i<count;i++)new Matrix4f().get(i*16,bones);
        var body=new ModelInstance();
        var player=pzaview.InventoryFixture.fixture(zombie.characters.IsoPlayer.class);
        body.character=player;
        var coat=new ModelInstance();
        var item=new ModelInstance();
        var attachment=new ModelInstance();attachment.parent=item;
        var other=new ModelInstance();
        check(Main.held(attachment,item,null) && !Main.held(coat,item,null),"weapon ancestry");
        var capture=Class.forName("pzaview.Main$Capture").getDeclaredConstructors()[0];
        capture.setAccessible(true);
        item.parent=body;
        Object info=capture.newInstance(body,Set.of(body,coat),ids,count,false,item,null,player);
        var poses=(Map<SceneData,Object>)field(pzaview.Main.class,"poses").get(null);
        SceneData scene=new SceneData();
        FrameContext context=new FrameContext();context.scene=scene;
        context.viewProjection.ortho(-.70f,.70f,-.70f,.70f,.01f,5).lookAt(0,.49f,-2,0,.49f,0,0,1,0);
        ((Matrix4f)field(FrameContext.class,"plainViewProjection").get(context)).set(context.viewProjection);
        poses.put(scene,info);
        double last=0,step=0,worst=0;
        ModelDraws displayed=draws(body,coat,item,other,0,bones,count);
        float[] values=(float[])field(ModelDraws.class,"values").get(displayed);
        int[] base=(int[])field(ModelDraws.class,"palette").get(displayed);
        for(int frame=0;frame<53;frame++){
            float x=frame<40?frame*.004f:.156f;
            values[68+12]=x;
            if(frame==40)base[1]=-1;
            if(frame==41)base[1]=0;
            if(frame==42)poses.clear();
            if(frame==44){
                var replacement=new ModelInstance();replacement.parent=body;
                displayed=draws(body,replacement,attachment,other,x,bones,count);
            }
            if(frame==46 || frame==48 || frame==50 || frame==52){
                var newBody=new ModelInstance();
                newBody.character=player;
                var holster=new ModelInstance();holster.parent=newBody;holster.parentBoneName="Bip01_R_Calf";
                var held=new ModelInstance();held.parent=newBody;held.parentBoneName=frame==48?"Bip01_Prop1":"Bip01_Prop2";
                if(frame==48)poses.clear();
                else poses.put(scene,capture.newInstance(newBody,Set.of(newBody,holster),ids,count,false,null,held,player));
                displayed=draws(newBody,holster,held,other,x,bones,count);
                if(frame==46 || frame==50){
                    ((int[])field(ModelDraws.class,"palette").get(displayed))[1]=-1;
                    ((int[])field(ModelDraws.class,"shadowPalette").get(displayed))[1]=-1;
                }
            }
            glClearColor(0,0,0,0);
            glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
            pzaview.Main.begin(context);
            check(pzaview.Main.hidden(displayed,0),"coat drew "+frame);
            check(pzaview.Main.hidden(displayed,1),"body drew "+frame);
            check(!pzaview.Main.hidden(displayed,2),"weapon hidden");
            check(!pzaview.Main.hidden(displayed,3),"other passenger hidden");
            pzaview.Main.end();
            if(frame>=46){
                pzaview.Main.glassBegin(context);
                check(pzaview.Main.hidden(displayed,0) && pzaview.Main.hidden(displayed,1),"wardrobe glass leak");
                check(!pzaview.Main.hidden(displayed,2) && !pzaview.Main.hidden(displayed,3),"gun or passenger hidden in glass");
                pzaview.Main.glassEnd();
            }
            read(0);
            int filled=0; double sum=0;
            for(int j=0;j<SIZE*SIZE;j++){
                float material=pixels.get(j*4+3);
                if(material==0)continue;
                check(Math.abs(material-31f/255)<.0005f,"material");
                filled++;
                sum+=j%SIZE;
            }
            check(filled>3500,"empty draw frame "+frame);
            double center=sum/filled;
            if(frame>1 && frame<40){
                double dx=center-last;
                step+=dx;
                worst=Math.max(worst,Math.abs(dx+SIZE*.004/1.4));
                check(dx<-.20 && dx>-2.1,"jump "+dx);
            }
            last=center;
            read(2);
            int good=0;
            for(int j=0;j<SIZE*SIZE;j++)if(Math.abs(pixels.get(j*4)-.4f)<.002f)good++;
            check(good==filled,"light");
            if(frame>1 && frame<40){
                read(3);
                int moved=0;
                for(int j=0;j<SIZE*SIZE;j++)if(pixels.get(j*4+3)>.5f && pixels.get(j*4)<-.0002f)moved++;
                check(moved>filled*.6,"motion "+moved+" / "+filled);
            }
        }
        System.out.printf("PASS: 53 display frames including character rebuilds, mean dx %.3f px, largest step error %.3f px, material/light/motion/visibility checks passed%n",step/38,worst);
        item.parentBoneName="Bip01_R_Hand";
        poses.put(scene,capture.newInstance(body,Set.of(body,coat),ids,count,true,item,null,player));
        var held=draws(body,coat,attachment,other,0,bones,count);
        float[] rigid=(float[])field(ModelDraws.class,"values").get(held);
        int sphere=68*2+24;
        Arrays.fill(rigid,sphere,sphere+3,0);
        rigid[sphere+3]=.008f;
        for(int frame=0;frame<8;frame++){
            int at=68*2+12;
            float original=.01f*frame;
            rigid[at]=original;
            context.eyeX=.03f;context.eyeY=.91f+.001f*frame;context.eyeZ=-.04f;
            pzaview.Main.prepare(null,scene);
            check(rigid[at]==original,"stale previous frame transform");
            pzaview.Main.begin(context);
            check(!pzaview.Main.hidden(held,2),"holding an attachment before body");
            check(pzaview.Main.hidden(held,1),"local body after item");
            Rig view=Avatars.self.view;
            var offset=new org.joml.Vector3f(context.eyeX,context.eyeY,context.eyeZ)
                .sub(view.eye(new org.joml.Vector3f())).add(view.humanoid.gripDelta[1]);
            var displayedOffset=new org.joml.Vector3f(rigid[at]-original,rigid[at+1],rigid[at+2]);
            check(offset.distance(displayedOffset)<.000002f,"first-person item shift");
            var frustum=new org.joml.FrustumIntersection(new Matrix4f().ortho(-.011f,.011f,-.011f,.011f,-.011f,.011f)
                .translate(-offset.x,-offset.y,-offset.z));
            check(!frustum.testSphere(0,0,0,.008f),"stale gun bounds unexpectedly visible");
            check(frustum.testSphere(rigid[sphere],rigid[sphere+1],rigid[sphere+2],rigid[sphere+3]),"visible gun culled");
            pzaview.Main.end();
            var after=new float[4];
            held.sphere(2,after);
            check(Arrays.equals(after,new float[]{0,0,0,.008f}),"first-person culling sphere restoration");
            check(rigid[at]==original && rigid[at+1]==0 && rigid[at+2]==0,"first-person item restoration");
        }
        System.out.println("PASS: first-person grip and camera alignment, item-first draws, no glass pass, matrix restoration");
        upload(scene,context,held);
        glfwDestroyWindow(win);glfwTerminate();
    }
    static Method call(Class<?> type,String name,Class<?>... args)throws Exception{
        var m=type.getDeclaredMethod(name,args);m.setAccessible(true);return m;
    }
    static org.joml.Vector3f readItem(Object uploads)throws Exception{
        var range=field(uploads.getClass(),"records").get(uploads);
        int buffer=field(range.getClass(),"buffer").getInt(range);
        long at=field(range.getClass(),"at").getLong(range);
        FloatBuffer out=BufferUtils.createFloatBuffer(16);
        glBindBuffer(GL_COPY_READ_BUFFER,buffer);
        glGetBufferSubData(GL_COPY_READ_BUFFER,at+2*68*4,out);
        glBindBuffer(GL_COPY_READ_BUFFER,0);
        check(glGetError()==GL_NO_ERROR,"SSBO read");
        return new Matrix4f(out).getTranslation(new org.joml.Vector3f());
    }
    static void upload(SceneData scene,FrameContext context,ModelDraws held)throws Exception{
        var type=Class.forName("viewpoint.render.ModelUploads");
        var ctor=type.getDeclaredConstructor();ctor.setAccessible(true);
        var uploads=ctor.newInstance();
        call(Class.forName("viewpoint.render.FrameStream"),"frameStarted").invoke(null);
        var vp=pzaview.Main.class;
        pzaview.Main.prepare(null,scene);
        field(vp,"pendingUpload").set(null,uploads);
        float[] cpu=(float[])field(ModelDraws.class,"values").get(held);
        var copy=cpu.clone();
        var original=new Matrix4f().set(cpu,2*68).getTranslation(new org.joml.Vector3f());
        pzaview.Main.beforeUpload(uploads,held);
        try{call(type,"put",ModelDraws.class).invoke(uploads,held);}
        finally{pzaview.Main.afterUpload();pzaview.Main.endPrepare();}
        check(Arrays.equals(copy,cpu),"upload changed CPU snapshot");
        var view=Avatars.self.view;
        var world=new org.joml.Vector3f(original).add(view.humanoid.gripDelta[1]);
        check(world.distance(readItem(uploads))<.000002f,"SSBO world-space shadow item");
        pzaview.Main.begin(context);
        var local=new org.joml.Vector3f(world).add(context.eyeX,context.eyeY,context.eyeZ)
            .sub(view.eye(new org.joml.Vector3f()));
        check(local.distance(readItem(uploads))<.000002f,"SSBO first-person eye offset");
        check(pzaview.Main.hidden(held,1),"SSBO body");
        pzaview.Main.end();
        check(world.distance(readItem(uploads))<.000002f,"world range restored");
        pzaview.Main.glassBegin(context);
        check(local.distance(readItem(uploads))<.000002f,"glass range");
        pzaview.Main.glassEnd();
        check(world.distance(readItem(uploads))<.000002f && Arrays.equals(copy,cpu),"final range restoration");
        System.out.println("PASS: real Viewpoint ModelUploads GPU buffer readback, world, eye, glass and CPU restoration");
    }
}
