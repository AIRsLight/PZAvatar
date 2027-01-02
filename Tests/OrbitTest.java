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
import zombie.core.skinnedmodel.model.Model;
import zombie.core.skinnedmodel.model.jassimp.JAssImpImporter;
import zombie.core.skinnedmodel.animation.AnimationClip;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.inventory.types.HandWeapon;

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
        var nativeArms=Class.forName("viewpoint.render.ArmsTurn");
        var turnCtor=nativeArms.getDeclaredConstructor();turnCtor.setAccessible(true);
        var armsTurn=turnCtor.newInstance();
        var turn=call(nativeArms,"turn",ModelDraws.class,ModelDraws.class,float.class,float.class,float.class);
        var body=new ModelInstance();
        var held=new ModelInstance();held.parent=body;held.parentBoneName="Bip01_Prop1";
        held.model=pzaview.InventoryFixture.fixture(Model.class);
        field(Model.class,"isStatic").setBoolean(held.model,true);
        held.scale=1;
        var extra=new ModelInstance();extra.parent=held;
        var player=pzaview.InventoryFixture.fixture(IsoPlayer.class);
        field(IsoPlayer.class.getMethod("getECSComponentMap").getDeclaringClass(),"ecsComponentMap").set(player,new HashMap<>());
        field(IsoGameCharacter.class,"grappleable").set(player,new zombie.core.skinnedmodel.BaseGrappleable(player));
        var weapon=pzaview.InventoryFixture.fixture(HandWeapon.class);
        field(IsoGameCharacter.class,"primaryHandItem").set(player,weapon);
        Avatars.self.player=player;
        Avatars.self.updated=Long.MAX_VALUE;
        var part=new Matrix4f().translation(.02f,.17f,.07f).rotateX(.48f);
        int checks=0;
        float peak=0,legacy=0,supportPeak=0;
        for(String name:new String[]{"FemaleBody.x","MaleBody.x"}){
            var skin=skeleton(media.resolve("models_X/Skinned").resolve(name));
            var ids=BodyBinding.of(skin);
            int n=skin.numBones(),prop=ids.get("Bip01_Prop1");
            var pose=BufferUtils.createFloatBuffer(n*16);
            var tmp=BufferUtils.createFloatBuffer(16);
            var worlds=new Matrix4f[n];
            for(String clipName:new String[]{"IdleNoAim1Hand","Idle1HandExt02","IdleAim1Hand","IdleBat","IdleNoAimBat",
                    "IdleAimBat","IdleToAim_Bat","AimToIdle_Bat","IdleAimBat_Up75","IdleAimBat_Up45","IdleAimBat_Down","IdleAimBat_Down75",
                    "IdleAimHandgun","IdleAimHandgun_Up75","IdleAimHandgun_Down75","WalkAimHandgun",
                    "IdleToRun_Handgun","IdleToSprint_Handgun","Run_Handgun","Sprint_Handgun",
                    "Reload_Handgun","Reload_Handgun_Load","Reload_Handgun_Rack"}){
                boolean both=clipName.contains("Bat");
                boolean firearm=clipName.contains("Handgun"),aim=clipName.contains("AimHandgun");
                weapon.setRanged(firearm);
                player.setIsAiming(aim);
                field(IsoGameCharacter.class,"secondaryHandItem").set(player,both?weapon:null);
                Map<String,AnimationClip> clips=get(IdleMotionTest.read(media.resolve("anims_X/Bob/Bob_"+clipName+".x"),skin),"clips");
                var clip=clips.values().iterator().next();
                float time=0;
                for(var key:clip.getKeyframes())time=Math.max(time,key.time);
                for(int j=0;j<n;j++){
                    var local=sample(clip.getBoneFramesAt(j),time*(clipName.equals("IdleToAim_Bat")?.15f:.37f));
                    int parent=skin.getParentBoneIdx(j);
                    var world=worlds[j]=parent<0?local:worlds[parent].mul(local,new Matrix4f());
                    skin.boneOffset.get(j).store(tmp.clear());
                    world.mul(new Matrix4f(tmp.flip()).transpose(),new Matrix4f()).transpose().get(j*16,pose);
                }
              for(boolean first:new boolean[]{false,true}){
                var scene=new SceneData();
                var ctx=new FrameContext();ctx.scene=scene;
                var capture=ctor.newInstance(body,Set.of(body),ids,n,first,held,null,player);
                poses.put(scene,capture);
                var mount=call(capture.getClass(),"bind",ModelInstance.class,Matrix4f.class,FloatBuffer.class);
                var object=worlds[prop];
                var raw=scene.models;
                int source=raw.palette(pose,n);
                int collapsed=first?raw.palette(pose,n):source;
                var origin=new Matrix4f().translation(1,2,3).scale(-1.5f,1.5f,1.5f);
                raw.add(null,body,null,origin,collapsed,source,0,ModelDraws.SELF);
                raw.add(null,held,null,origin.mul(object),-1,-1,0,ModelDraws.SELF);
                raw.add(null,extra,null,origin.mul(part),-1,-1,0,ModelDraws.SELF);
                var arms=raw.arms;
                arms.first=0;arms.count=1;
                arms.bones=ids.entrySet().stream().filter(e->e.getKey().matches("Bip01_[RL]_(Clavicle|UpperArm|Forearm|Hand|Finger.*)"))
                    .mapToInt(Map.Entry::getValue).toArray();
                arms.leftShoulder=ids.get("Bip01_L_Clavicle");
                arms.rightShoulder=ids.get("Bip01_R_Clavicle");
                for(int i=0;i<3;i++){
                    arms.left[i]=worlds[arms.leftShoulder].get(3,i);
                    arms.right[i]=worlds[arms.rightShoulder].get(3,i);
                }
                arms.hold(1);arms.hold(2);
                if(!clipName.equals("IdleNoAimBat")){
                    var older=new Matrix4f(object).translateLocal(.065f,-.024f,.011f).rotateZ(.23f);
                    mount.invoke(capture,held,new Matrix4f(older).transpose(),pose);
                    mount.invoke(capture,extra,new Matrix4f(older).mul(part).transpose(),pose);
                }
                var draws=new ModelDraws();
                int base=draws.palette(pose,n);
                int colour=first?draws.palette(pose,n):base;
                for(ModelInstance owner:new ModelInstance[]{body,held,extra}){
                    int palette=owner==body?base:-1;
                    draws.add(null,owner,null,new Matrix4f(),owner==body?colour:-1,palette,0,ModelDraws.COLOUR|ModelDraws.SELF|ModelDraws.MOTION);
                }
                float[] cpu=(float[])DisplayTest.field(ModelDraws.class,"values").get(draws);
                float[] palette=(float[])DisplayTest.field(ModelDraws.class,"palettes").get(draws);
                if(first){
                    int head=(colour+ids.get("Bip01_Head"))*12;
                    Arrays.fill(palette,head,head+12,0);
                }
                var anchors=new Vector3f[2];
                var pivot=new Vector3f();
                var initial=palette.clone();
                for(int step=0;step<108;step++){
                    float angle=(float)(step*Math.PI/18);
                    float x=(float)Math.cos(angle),z=(float)Math.sin(angle);
                    Matrix4f placed=new Matrix4f().translation(x*4,1.33f,z*4).scale(-1.5f,1.5f,1.5f).rotateY(.37f);
                    var rigid=new Matrix4f(placed).mul(object);
                    if(step>=36)rigid.translateLocal(.13f*x,.04f*z,.13f*z);
                    // Frozen source frame, changing display-only arm pitch/yaw.
                    // The independent rigid row and the prop bone can trail the wrists.
                    if(both && step>=36 && step<72){
                        var rotation=new Matrix4f().translation(0,.76f,0).rotateY(.16f*x).rotateX(.18f*z).translate(0,-.76f,0);
                        for(var bone:ids.entrySet())if(bone.getKey().matches("Bip01_[RL]_(UpperArm|Forearm|Hand)")){
                            int j=bone.getValue();
                            var transformed=new Matrix4f().setTransposed(pose.duplicate().position(j*16)).mulLocal(rotation);
                            transformed.transpose().get(tmp.clear());
                            tmp.get(0,palette,12*(base+j),12);
                        }
                    }
                    placed.get(cpu,0);rigid.get(cpu,68);new Matrix4f(rigid).mul(part).get(cpu,136);
                    if(step>=72){
                        System.arraycopy(initial,0,palette,0,initial.length);
                        turn.invoke(armsTurn,raw,draws,.37f,.65f*x,1.31f*z);
                        check(!Arrays.equals(initial,palette),"missing Viewpoint arm rotation");
                    }
                    var copy=cpu.clone();
                    begin.invoke(null);
                    pzaview.Main.prepare(null,scene);
                    DisplayTest.field(vp,"pendingUpload").set(null,uploads);
                    pzaview.Main.beforeUpload(uploads,draws);
                    try{submit.invoke(uploads,draws);}
                    finally{pzaview.Main.afterUpload();pzaview.Main.endPrepare();}
                    if(!Arrays.equals(copy,cpu))throw new AssertionError("CPU restoration");
                    var avatar=Avatars.self.view;
                    if(firearm){
                        check(((avatar.equipment&Hands.PISTOL)!=0)==aim,"pistol posture "+clipName);
                        if(aim)checkPistol(avatar,clipName,step);
                    }
                    Matrix4f worldItem=read(uploads,1);
                    if(first){
                        var eye=placed.transformPosition(avatar.eye(new Vector3f()));
                        var shift=new Vector3f(.12f*x,.06f*z,-.071f*x);
                        ctx.eyeX=eye.x+shift.x;ctx.eyeY=eye.y+shift.y;ctx.eyeZ=eye.z+shift.z;
                        pzaview.Main.begin(ctx);
                        placed.translateLocal(shift.x,shift.y,shift.z);
                    }
                    var grip=avatar.pose[avatar.hands.wrist[1]].transformPosition(avatar.hands.palm[1],new Vector3f());
                    placed.transformPosition(grip);
                    if(step==0)new Matrix4f(object).invert().transformPosition(avatar.humanoid.originalGrip[1],pivot);
                    var result=read(uploads,1);
                    if(both){
                        check(avatar.equipment==15,"dual-hand fixture missing");
                        for(int s=0;s<2;s++){
                            var palm=avatar.pose[avatar.hands.wrist[s]].transformPosition(avatar.hands.palm[s],new Vector3f());
                            var relative=new Matrix4f(result).invert().transformPosition(placed.transformPosition(palm));
                            if(step==0){
                                check(Math.hypot(relative.x,relative.z)<.0001,"palm outside shaft "+relative);
                                anchors[s]=new Vector3f(relative);
                            }
                            float gap=anchors[s].distance(relative);
                            supportPeak=Math.max(supportPeak,gap);
                            check(gap<.00002f,clipName+" grip "+s+" drift at "+step+" gap="+gap);
                        }
                    }
                    float d=result.transformPosition(pivot,new Vector3f()).distance(grip);
                    peak=Math.max(peak,d);
                    var old=new Matrix4f(placed).mul(avatar.humanoid.item[1]).mul(new Matrix4f(placed).invert()).mul(rigid);
                    legacy=Math.max(legacy,old.transformPosition(pivot,new Vector3f()).distance(grip));
                    if(d>.000015f || !new Matrix4f(result).mul(part).equals(read(uploads,2),.00002f))
                        throw new AssertionError(clipName+" item or attachment drift "+step+" gap="+d);
                    if(first){
                        pzaview.Main.end();
                        check(worldItem.equals(read(uploads,1),.000002f),"eye offset leaked to shadow");
                        check(Arrays.equals(copy,cpu),"eye offset leaked to CPU");
                    }
                    checks++;
                }
              }
            }
        }
        System.out.printf(Locale.ROOT,"PASS: %d first- and third-person GPU mount checks, max error %.8f, two-hand drift %.8f, simulated independent row drift %.5f%n",checks,peak,supportPeak,legacy);
        HandItemsTest.run(media,uploads);
        glfwDestroyWindow(win);glfwTerminate();
    }
    static void checkPistol(Rig rig,String name,int f){
        var l=rig.pose[rig.hands.wrist[0]].transformPosition(rig.hands.palm[0],new Vector3f());
        var r=rig.pose[rig.hands.wrist[1]].transformPosition(rig.hands.palm[1],new Vector3f());
        int a=-1,b=-1;
        for(int i=0;i<rig.driver.length;i++){
            if(rig.driver[i]==rig.indices.get("Bip01_L_UpperArm"))a=i;
            if(rig.driver[i]==rig.indices.get("Bip01_R_UpperArm"))b=i;
        }
        var across=rig.pose[a].transformPosition(rig.pack.nodes[a].rest(),new Vector3f())
            .sub(rig.pose[b].transformPosition(rig.pack.nodes[b].rest(),new Vector3f())).normalize();
        l.sub(r);
        check(l.dot(across)>.005f && l.length()<.05f,name+" crossed or unsupported "+f+" gap "+l.length()+" side "+l.dot(across));
    }
}
