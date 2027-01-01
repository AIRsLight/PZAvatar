package bridge;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import static bridge.DisplayTest.*;
import static bridge.IdleMotionTest.*;
import viewpoint.render.ModelDraws;
import viewpoint.render.SceneData;
import viewpoint.render.FrameContext;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.skinnedmodel.model.jassimp.JAssImpImporter;
import zombie.core.skinnedmodel.animation.AnimationClip;

public final class OrbitTest {
    static Matrix4f read(Object uploads,int row)throws Exception{
        var range=DisplayTest.field(uploads.getClass(),"records").get(uploads);
        int buffer=DisplayTest.field(range.getClass(),"buffer").getInt(range);
        long offset=DisplayTest.field(range.getClass(),"at").getLong(range);
        FloatBuffer out=BufferUtils.createFloatBuffer(16);
        glBindBuffer(GL_COPY_READ_BUFFER,buffer);
        glGetBufferSubData(GL_COPY_READ_BUFFER,offset+row*68L*4,out);
        glBindBuffer(GL_COPY_READ_BUFFER,0);
        if(glGetError()!=GL_NO_ERROR)throw new AssertionError("readback");
        return new Matrix4f(out);
    }
    @SuppressWarnings("unchecked")
    public static void main(String[] args)throws Exception{
        JAssImpImporter.Init();
        System.setProperty("user.home",args[0]);
        Main.main(new String[0]);
        var media=Path.of(args[1],"media");
        if(!glfwInit())throw new AssertionError();
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long win=glfwCreateWindow(64,64,"test",0,0);
        glfwMakeContextCurrent(win);GL.createCapabilities();
        var vp=pzaview.Main.class;
        var ctor=Class.forName("pzaview.Main$Capture").getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        var poses=(Map<SceneData,Object>)DisplayTest.field(vp,"poses").get(null);
        var type=Class.forName("viewpoint.render.ModelUploads");
        var ctorU=type.getDeclaredConstructor();ctorU.setAccessible(true);
        var uploads=ctorU.newInstance();
        var submit=call(type,"put",ModelDraws.class);
        var begin=call(Class.forName("viewpoint.render.FrameStream"),"frameStarted");
        var body=new ModelInstance();
        var held=new ModelInstance();held.parent=body;held.parentBoneName="Bip01_Prop1";
        var extra=new ModelInstance();extra.parent=held;
        var part=new Matrix4f().translation(.02f,.17f,.07f).rotateX(.48f);
        int checks=0;
        float peak=0,legacy=0;
        for(String name:new String[]{"FemaleBody.x","MaleBody.x"}){
            var skin=skeleton(media.resolve("models_X/Skinned").resolve(name));
            var ids=BodyBinding.of(skin);
            int n=skin.numBones(),prop=ids.get("Bip01_Prop1");
            var pose=BufferUtils.createFloatBuffer(n*16);
            var tmp=BufferUtils.createFloatBuffer(16);
            var worlds=new Matrix4f[n];
            for(String clipName:new String[]{"IdleNoAim1Hand","Idle1HandExt02","IdleAim1Hand","IdleBat"}){
                Map<String,AnimationClip> clips=get(IdleMotionTest.read(media.resolve("anims_X/Bob/Bob_"+clipName+".x"),skin),"clips");
                var clip=clips.values().iterator().next();
                float time=0;
                for(var key:clip.getKeyframes())time=Math.max(time,key.time);
                for(int j=0;j<n;j++){
                    var local=sample(clip.getBoneFramesAt(j),time*.37f);
                    int parent=skin.getParentBoneIdx(j);
                    var world=worlds[j]=parent<0?local:worlds[parent].mul(local,new Matrix4f());
                    skin.boneOffset.get(j).store(tmp.clear());
                    world.mul(new Matrix4f(tmp.flip()).transpose(),new Matrix4f()).transpose().get(j*16,pose);
                }
                var scene=new SceneData();
                var capture=ctor.newInstance(body,Set.of(body),ids,n,false,held,null);
                poses.put(scene,capture);
                var mount=call(capture.getClass(),"bind",ModelInstance.class,Matrix4f.class,FloatBuffer.class);
                var object=worlds[prop];
                mount.invoke(capture,held,new Matrix4f(object).transpose(),pose);
                mount.invoke(capture,extra,new Matrix4f(object).mul(part).transpose(),pose);
                var draws=scene.models;
                int base=draws.palette(pose,n);
                for(ModelInstance owner:new ModelInstance[]{body,held,extra}){
                    int palette=owner==body?base:-1;
                    draws.add(null,owner,null,new Matrix4f(),palette,palette,0,ModelDraws.COLOUR|ModelDraws.SELF|ModelDraws.MOTION);
                }
                float[] cpu=(float[])DisplayTest.field(ModelDraws.class,"values").get(draws);
                for(int step=0;step<72;step++){
                    float angle=(float)(step*Math.PI/18);
                    float x=(float)Math.cos(angle),z=(float)Math.sin(angle);
                    Matrix4f placed=new Matrix4f().translation(x*4,1.33f,z*4).scale(-1.5f,1.5f,1.5f).rotateY(.37f);
                    var rigid=new Matrix4f(placed).mul(object);
                    if(step>=36)rigid.translateLocal(.13f*x,.04f*z,.13f*z);
                    placed.get(cpu,0);rigid.get(cpu,68);new Matrix4f(rigid).mul(part).get(cpu,136);
                    var copy=cpu.clone();
                    begin.invoke(null);
                    pzaview.Main.prepare(null,scene);
                    DisplayTest.field(vp,"pendingUpload").set(null,uploads);
                    pzaview.Main.beforeUpload(uploads,draws);
                    try{submit.invoke(uploads,draws);}
                    finally{pzaview.Main.afterUpload();pzaview.Main.endPrepare();}
                    if(!Arrays.equals(copy,cpu))throw new AssertionError("CPU restoration");
                    var avatar=Avatars.self.view;
                    var grip=avatar.pose[avatar.hands.wrist[1]].transformPosition(avatar.hands.palm[1],new Vector3f());
                    placed.transformPosition(grip);
                    var pivot=new Matrix4f(object).invert().transformPosition(avatar.humanoid.originalGrip[1],new Vector3f());
                    var result=read(uploads,1);
                    float d=result.transformPosition(pivot,new Vector3f()).distance(grip);
                    peak=Math.max(peak,d);
                    var old=new Matrix4f(placed).mul(avatar.humanoid.item[1]).mul(new Matrix4f(placed).invert()).mul(rigid);
                    legacy=Math.max(legacy,old.transformPosition(pivot,new Vector3f()).distance(grip));
                    if(d>.000015f || !new Matrix4f(result).mul(part).equals(read(uploads,2),.00002f))
                        throw new AssertionError(clipName+" item or attachment drift "+step+" gap="+d);
                    checks++;
                }
            }
        }
        System.out.printf(Locale.ROOT,"PASS: %d GPU mount checks, max error %.8f, simulated independent row drift %.5f%n",checks,peak,legacy);
        glfwDestroyWindow(win);glfwTerminate();
    }
}
