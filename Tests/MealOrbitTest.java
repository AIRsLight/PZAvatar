package bridge;

import static bridge.DisplayTest.*;
import static bridge.IdleMotionTest.*;
import static pzaview.InventoryFixture.fixture;
import static org.lwjgl.glfw.GLFW.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import viewpoint.core.Frame;
import viewpoint.render.ModelDraws;
import zombie.characters.CharacterTimedActions.BaseAction;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.skinnedmodel.ModelManager;
import zombie.core.skinnedmodel.animation.*;
import zombie.core.skinnedmodel.model.*;
import zombie.core.skinnedmodel.model.jassimp.JAssImpImporter;
import zombie.inventory.types.Food;
import zombie.scripting.objects.ModelAttachment;
import zombie.scripting.objects.ModelScript;

/** Compare the GPU item transform to the source clip's palm contact, before camera and spine adjustments. */
public final class MealOrbitTest {
    public static void main(String[] args)throws Exception{
        JAssImpImporter.Init();
        var media=Path.of(args[0],"media");
        check(glfwInit(),"GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long win=glfwCreateWindow(64,64,"Meal",0,0);
        glfwMakeContextCurrent(win);GL.createCapabilities();
        try{
            for(int i=1;i<args.length;i++)run(media,Path.of(args[i]));
        }finally{IsoPlayer.players[0]=null;glfwDestroyWindow(win);glfwTerminate();}
    }
    private static void run(Path media,Path file)throws Exception{
        var pack=Pack.load(file);
        var motion=file.resolveSibling(file.getFileName().toString().replaceFirst("(?i)\\.pza$",".pzam"));
        if(Files.isRegularFile(motion))pack.motions=MotionSet.read(pack,motion,Avatars.fingerprint(file));
        var actor=Avatars.self=new Avatars.Actor(new Avatars.Asset("a".repeat(64),pack),-1,"");
        actor.updated=Long.MAX_VALUE;
        var player=fixture(IsoPlayer.class);
        IsoPlayer.players[0]=player;
        field(IsoPlayer.class.getMethod("getECSComponentMap").getDeclaringClass(),"ecsComponentMap").set(player,new HashMap<>());
        var queue=new Stack<BaseAction>();
        field(IsoGameCharacter.class,"characterActions").set(player,queue);
        var action=fixture(BaseAction.class);
        queue.push(action);
        action.setOverrideHandModels(null,fixture(Food.class),false);
        var body=new ModelInstance();body.model=fixture(Model.class);body.character=player;
        var item=new ModelInstance();item.parent=body;item.character=player;
        item.model=fixture(Model.class);item.scale=1;
        field(Model.class,"isStatic").setBoolean(item.model,true);
        item.parentBoneName="Bip01_Prop2";player.secondaryHandModel=item;
        var script=item.modelScript=new ModelScript();
        var attachment=new ModelAttachment("Bip01_Prop2");
        attachment.getOffset().set(.0142f,.0401f,0);
        attachment.getRotate().set(-23.3606f,21.2788f,37.5386f);
        attachment.setScale(.828f);
        script.addAttachment(attachment);
        Matrix4f offset=ModelInstanceRenderData.makeAttachmentTransform(attachment,new Matrix4f());
        if(ModelInstanceRenderData.invertAttachmentSelfTransform)offset.invert();
        var slot=new ModelSlotRenderData();
        slot.character=player;
        slot.modelSlot=fixture(ModelManager.ModelSlot.class);slot.modelSlot.model=body;
        var skinData=new ModelInstanceRenderData();skinData.model=body.model;skinData.modelInstance=body;
        var propData=new ModelInstanceRenderData();propData.model=item.model;propData.modelInstance=item;
        slot.modelData.add(skinData);slot.modelData.add(propData);
        var ctor=Class.forName("viewpoint.render.ModelUploads").getDeclaredConstructor();ctor.setAccessible(true);
        var uploads=ctor.newInstance();
        var submit=call(uploads.getClass(),"put",ModelDraws.class);
        var begin=call(Class.forName("viewpoint.render.FrameStream"),"frameStarted");
        var turns=Class.forName("viewpoint.render.ArmsTurn");
        var turnCtor=turns.getDeclaredConstructor();turnCtor.setAccessible(true);
        var armsTurn=turnCtor.newInstance();
        var rotate=call(turns,"turn",ModelDraws.class,ModelDraws.class,float.class,float.class,float.class);
        var vp=pzaview.Main.class;
        int checks=0;
        float max=0,uncorrected=0;
        for(String name:new String[]{"FemaleBody.x","MaleBody.x"}){
            var skin=skeleton(media.resolve("models_X/Skinned").resolve(name));
            var ids=BodyBinding.of(skin);
            body.model.tag=skin;
            var anim=body.animPlayer=fixture(AnimationPlayer.class);
            var tracks=new AnimationMultiTrack();
            field(AnimationPlayer.class,"multiTrack").set(anim,tracks);
            field(AnimationPlayer.class,"skinningData").set(anim,skin);
            int n=skin.numBones(),prop=ids.get("Bip01_Prop2"),wrist=ids.get("Bip01_L_Hand");
            item.parentBone=prop;
            FloatBuffer pose=BufferUtils.createFloatBuffer(n*16),temp=BufferUtils.createFloatBuffer(16);
            skinData.matrixPalette=pose;
            var base=new Matrix4f[n];var world=new Matrix4f[n];
            var rig=new Rig(pack,ids);
            for(String label:new String[]{"IdleEating1Hand","IdleEating1H_Small","IdleEatingFromBowl","IdleEatingFromPlate",
                    "IdleEatingFromCan","IdleEating2Hand","IdleEating_Box","IdleEatingPizza","DrinkFromTeacup"}){
                Map<String,AnimationClip> clips=get(IdleMotionTest.read(media.resolve("anims_X/Bob/Bob_"+label+".x"),skin),"clips");
                var clip=clips.values().iterator().next();
                var track=AnimationTrack.alloc();
                track.startClip(clip,true,1f);track.setName("Bob_"+label);
                track.setBlendWeight(1);
                tracks.addTrack(track);
                float time=0;
                for(var k:clip.getKeyframes())time=Math.max(time,k.time);
                for(float part:new float[]{.11f,.36f,.59f,.88f}){
                    track.setCurrentTimeValue(time*part);
                    float t=track.getCurrentAnimationTime();
                    for(int j=0;j<n;j++){
                        var local=sample(clip.getBoneFramesAt(j),t);
                        int parent=skin.getParentBoneIdx(j);
                        world[j]=parent<0?local:world[parent].mul(local,new Matrix4f());
                        skin.boneOffset.get(j).store(temp.clear());
                        base[j]=world[j].mul(new Matrix4f(temp.flip()).transpose(),new Matrix4f());
                    }
                    var stock=world[prop].mul(offset,new Matrix4f());
                    var pivot=stock.invert(new Matrix4f()).transformPosition(base[wrist].transformPosition(rig.hands.stock[0],new Vector3f()));
                    Frame frame=null;
                    for(int step=0;step<33;step++){
                        float angle=(float)(step*Math.PI/12),s=(float)Math.sin(angle),c=(float)Math.cos(angle);
                        boolean frozen=step>=24 && step<32;
                        boolean bag=step==32;
                        var shoulder=world[ids.get("Bip01_L_Clavicle")].getTranslation(new Vector3f());
                        var turn=new Matrix4f().translate(shoulder).rotateY(.6f*s).rotateX(.45f*(1-c)).translate(shoulder.negate());
                        for(var e:ids.entrySet()){
                            int bone=e.getValue();
                            Matrix4f transform=new Matrix4f(base[bone]);
                            if(e.getKey().startsWith("Bip01_L_"))transform.mulLocal(turn);
                            transform.transpose().get(bone*16,pose);
                        }
                        if(!frozen)frame=new Frame();
                        var raw=frame.scene.models;
                        var display=frozen?new ModelDraws():raw;
                        int index=display.palette(pose,n);
                        var place=new Matrix4f().translation(c*4,1.5f,s*4).scale(-1.5f,1.5f,1.5f).rotateY(angle);
                        display.add(null,frozen?null:body,null,place,index,index,0,ModelDraws.SELF);
                        var rigid=new Matrix4f(place).mul(stock).translateLocal(.03f*s,.02f*c,0);
                        display.add(null,frozen?null:item,null,rigid,-1,-1,0,ModelDraws.SELF);
                        if(frozen){
                            var arms=raw.arms;
                            arms.first=0;arms.count=1;
                            arms.bones=ids.entrySet().stream().filter(e->e.getKey().startsWith("Bip01_L_"))
                                .mapToInt(Map.Entry::getValue).toArray();
                            arms.leftShoulder=ids.get("Bip01_L_Clavicle");
                            arms.rightShoulder=ids.get("Bip01_R_Clavicle");
                            for(int k=0;k<3;k++){
                                arms.left[k]=world[arms.leftShoulder].get(3,k);
                                arms.right[k]=world[arms.rightShoulder].get(3,k);
                            }
                            if(step==24)arms.hold(1);
                            rotate.invoke(armsTurn,raw,display,angle,.65f*c,1.2f*s);
                            check(!Arrays.equals((float[])field(ModelDraws.class,"palettes").get(raw),
                                (float[])field(ModelDraws.class,"palettes").get(display)),"no arm turn");
                        }else{
                            if(bag){
                                queue.clear();
                                field(IsoGameCharacter.class,"secondaryHandItem").set(player,fixture(zombie.inventory.types.InventoryContainer.class));
                            }
                            propData.xfrm.set(stock).transpose();
                            if(step%3==1)propData.xfrm.zero();
                            pzaview.Main.capture(frame,slot,false);
                            if(bag){
                                queue.push(action);
                                field(IsoGameCharacter.class,"secondaryHandItem").set(player,null);
                            }
                        }
                        begin.invoke(null);
                        pzaview.Main.prepare(null,frame.scene);
                        field(vp,"pendingUpload").set(null,uploads);
                        pzaview.Main.beforeUpload(uploads,display);
                        try{submit.invoke(uploads,display);}
                        finally{pzaview.Main.afterUpload();pzaview.Main.endPrepare();}
                        var avatar=actor.view;
                        check(avatar!=null && (avatar.equipment&Hands.LEFT)!=0,"left hand not captured");
                        var palm=avatar.pose[avatar.hands.wrist[0]].transformPosition(avatar.hands.palm[0],new Vector3f());
                        var gpu=OrbitTest.read(uploads,1);
                        var contact=bag?stock.invert(new Matrix4f()).transformPosition(avatar.humanoid.originalGrip[0],new Vector3f()):pivot;
                        float gap=gpu.transformPosition(contact,new Vector3f()).distance(place.transformPosition(palm));
                        check(gap<.00003f,label+" step "+step+" gap "+gap);
                        uncorrected=Math.max(uncorrected,stock.transformPosition(pivot,new Vector3f()).distance(avatar.humanoid.originalGrip[0]));
                        max=Math.max(max,gap);checks++;
                    }
                }
                tracks.removeTrack(track);
            }
        }
        System.out.printf(Locale.ROOT,"Meal %s %d GPU checks max %.7f, stock pose drift %.6f%n",pack.name,checks,max,uncorrected);
        check(max<.00003f && uncorrected>.05f,"lost grip");
    }
}
