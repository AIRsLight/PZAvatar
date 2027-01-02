package bridge;

import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import viewpoint.render.ModelDraws;
import viewpoint.render.SceneData;
import zombie.characters.CharacterTimedActions.BaseAction;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.skinnedmodel.animation.AnimationClip;
import zombie.core.skinnedmodel.model.*;
import zombie.inventory.types.*;
import static bridge.DisplayTest.*;
import static bridge.IdleMotionTest.*;
import static bridge.Hands.*;
import static pzaview.InventoryFixture.fixture;

/** Run in OrbitTest's GL context with PZ's actual action overrides and Bob clips. */
final class HandItemsTest {
    private record Sample(String clip,int flags) {}
    private static void wardrobe(SkinningData skin,IsoPlayer player)throws Exception{
        var slot=new ModelSlotRenderData();
        slot.character=player;
        slot.modelSlot=fixture(zombie.core.skinnedmodel.ModelManager.ModelSlot.class);
        var oldBody=new ModelInstanceRenderData();
        var nextBody=new ModelInstanceRenderData();
        var accessory=new ModelInstanceRenderData();
        var bystander=new ModelInstanceRenderData();
        for(var data:List.of(oldBody,nextBody,accessory,bystander)){
            data.modelInstance=new ModelInstance();
            data.modelInstance.character=player;
            data.model=fixture(Model.class);
            data.model.tag=skin;
        }
        bystander.modelInstance.character=fixture(IsoPlayer.class);
        accessory.modelInstance.parent=oldBody.modelInstance;
        slot.modelSlot.model=nextBody.modelInstance;
        slot.modelData.add(nextBody);
        var ready=(ModelInstanceRenderDataList)field(ModelSlotRenderData.class,"readyModelData").get(slot);
        ready.add(bystander);ready.add(accessory);ready.add(oldBody);
        check(Main.body(slot,slot.getModelData())==oldBody,"old body while loading");
        accessory.modelInstance.parentBoneName="Bip01_R_Calf";
        var gun=new ModelInstanceRenderData();
        gun.modelInstance=new ModelInstance();
        gun.modelInstance.parent=oldBody.modelInstance;
        gun.modelInstance.parentBoneName="Bip01_Prop1";
        ready.add(gun);
        var ids=BodyBinding.of(skin);
        var stale=new ModelInstance();
        check(Main.heldRoot(ready,oldBody.modelInstance,stale,1,ids)==gun.modelInstance,"replaced gun lost");
        gun.modelInstance.parentBoneName=null;
        gun.modelInstance.parentBone=ids.get("Bip01_Prop1");
        check(Main.heldRoot(ready,oldBody.modelInstance,null,1,ids)==gun.modelInstance,"numeric gun mount lost");
        ready.remove(gun);
        check(Main.heldRoot(ready,oldBody.modelInstance,null,1,ids)==null,"holster classified as gun");
        ready.remove(oldBody);
        check(Main.body(slot,slot.getModelData())==null,"accessory or other player used as body");
        field(ModelSlotRenderData.class,"ready").setBoolean(slot,true);
        check(Main.body(slot,slot.getModelData())==nextBody,"new body after rebuild");
    }
    @SuppressWarnings("unchecked")
    static void run(Path media,Object uploads)throws Exception{
        var player=fixture(IsoPlayer.class);
        var actions=new Stack<BaseAction>();
        field(IsoGameCharacter.class,"characterActions").set(player,actions);
        var primary=field(IsoGameCharacter.class,"primaryHandItem");
        var secondary=field(IsoGameCharacter.class,"secondaryHandItem");
        var axe=fixture(HandWeapon.class);
        var spoon=fixture(HandWeapon.class);
        var food=fixture(Food.class);
        var bag=fixture(InventoryContainer.class);
        var eat=fixture(BaseAction.class);
        int shared=RIGHT|LEFT|SHARED|SHAFT;
        primary.set(player,axe);secondary.set(player,axe);
        check(equipment(player)==shared,"initial axe");
        actions.add(eat);
        actions.add(fixture(BaseAction.class));
        eat.setOverrideHandModels(null,null,false);
        check(equipment(player)==ACTION,"empty action inherited equipment");
        eat.setOverrideHandModelsString("Spoon","Bowl",false);
        check(equipment(player)==(ACTION|RIGHT|LEFT),"string action models");
        eat.setOverrideHandModels(spoon,food,false);
        check(equipment(player)==(ACTION|RIGHT|LEFT),"utensil treated as melee weapon");
        var gun=fixture(HandWeapon.class);gun.setRanged(true);
        eat.setOverrideHandModels(gun,null,false);
        check(equipment(player)==(ACTION|RIGHT),"reload inherited aim");
        eat.setOverrideHandModelsString("Pistol",null,false);
        check(equipment(player)==(ACTION|RIGHT),"swapping gun model during reload");
        actions.clear();
        check(equipment(player)==shared,"axe not restored");
        player.overrideSecondaryHandModel="Bag";
        check(equipment(player)==(ACTION|LEFT),"partial override");
        player.forceNullOverride=true;
        player.overrideSecondaryHandModel=null;
        check(equipment(player)==ACTION,"null override");
        player.forceNullOverride=false;
        Avatars.self.player=player;
        var vp=pzaview.Main.class;
        var ctor=Class.forName("pzaview.Main$Capture").getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        var bind=call(ctor.getDeclaringClass(),"bind",ModelInstance.class,Matrix4f.class,FloatBuffer.class);
        var poses=(Map<SceneData,Object>)field(vp,"poses").get(null);
        var submit=call(uploads.getClass(),"put",ModelDraws.class);
        var begin=call(Class.forName("viewpoint.render.FrameStream"),"frameStarted");
        var body=new ModelInstance();body.character=player;
        var left=new ModelInstance();left.parent=body;left.parentBoneName="Bip01_Prop2";
        var right=new ModelInstance();right.parent=body;right.parentBoneName="Bip01_Prop1";
        int checks=0;
        for(String name:new String[]{"FemaleBody.x","MaleBody.x"}){
            var skin=skeleton(media.resolve("models_X/Skinned").resolve(name));
            wardrobe(skin,player);
            var ids=BodyBinding.of(skin);
            int n=skin.numBones();
            var bones=BufferUtils.createFloatBuffer(n*16);
            var temp=BufferUtils.createFloatBuffer(16);
            var world=new Matrix4f[n];
            var stock=new Rig(Avatars.self.asset.pack,ids,null);
            for(var sample:new Sample[]{new Sample("IdleEating1Hand",ACTION|LEFT),new Sample("IdleEating1H_Small",ACTION|LEFT),
                    new Sample("IdleEatingFromBowl",ACTION|RIGHT|LEFT),new Sample("IdleEatingFromPlate",ACTION|RIGHT|LEFT),
                    new Sample("DrinkFromBottle",ACTION|RIGHT),new Sample("DrinkFromTeacup",ACTION|LEFT),
                    new Sample("Idle_Bag",LEFT),new Sample("IdlePlasticBag",RIGHT),new Sample("IdleAim_Bag",LEFT),
                    new Sample("Walk_Bag",LEFT|RIGHT),new Sample("IdleSneak_Bag",LEFT),new Sample("Run_Bag",RIGHT)}){
                boolean inAction=(sample.flags&ACTION)!=0;
                boolean l=(sample.flags&LEFT)!=0,r=(sample.flags&RIGHT)!=0;
                Map<String,AnimationClip> clips=get(IdleMotionTest.read(media.resolve("anims_X/Bob/Bob_"+sample.clip+".x"),skin),"clips");
                var clip=clips.values().iterator().next();
                float duration=0;
                for(var k:clip.getKeyframes())duration=Math.max(duration,k.time);
                for(int f=0;f<=12;f++){
                    if(inAction){
                        actions.add(eat);
                        eat.setOverrideHandModels(r?(l?spoon:food):null,l?food:null,false);
                    }else{
                        primary.set(player,r?bag:null);
                        secondary.set(player,l?(r?food:bag):null);
                    }
                    player.primaryHandModel=r?right:null;
                    player.secondaryHandModel=l?left:null;
                    check(equipment(player)==sample.flags,sample.clip+" wrong equipment");
                    for(int j=0;j<n;j++){
                        var local=sample(clip.getBoneFramesAt(j),duration*f/12);
                        int parent=skin.getParentBoneIdx(j);
                        world[j]=parent<0?local:world[parent].mul(local,new Matrix4f());
                        skin.boneOffset.get(j).store(temp.clear());
                        world[j].mul(new Matrix4f(temp.flip()).transpose(),new Matrix4f()).transpose().get(j*16,bones);
                    }
                    var scene=new SceneData();
                    var capture=ctor.newInstance(body,Set.of(body),ids,n,false,player.primaryHandModel,player.secondaryHandModel,player);
                    poses.put(scene,capture);
                    var placed=new Matrix4f().translation(.8f,1,-1.2f).scale(-1.5f,1.5f,1.5f).rotateY(f*.47f);
                    var draws=new ModelDraws();
                    int base=draws.palette(bones,n);
                    draws.add(null,body,null,placed,base,base,0,ModelDraws.SELF);
                    var model=new Matrix4f[2];
                    for(int s=0;s<2;s++)if((sample.flags&(1<<s))!=0){
                        var owner=s==0?left:right;
                        var m=model[s]=new Matrix4f(world[ids.get(s==0?"Bip01_Prop2":"Bip01_Prop1")])
                            .translate(.012f,.04f,-.008f).rotateX(.27f);
                        bind.invoke(capture,owner,new Matrix4f(m).transpose(),bones);
                        draws.add(null,owner,null,new Matrix4f(placed).mul(m).translateLocal(.13f,-.03f,.02f),-1,-1,0,ModelDraws.SELF);
                    }
                    // The game thread can already be holding the axe when this frame is drawn.
                    actions.clear();primary.set(player,axe);secondary.set(player,axe);
                    player.primaryHandModel=player.secondaryHandModel=null;
                    check(equipment(player)==shared,"restoring original equipment");
                    Avatars.self.motion.enabled=true;
                    Avatars.self.motion.slot=MotionSet.STAND;
                    begin.invoke(null);
                    pzaview.Main.prepare(null,scene);
                    field(vp,"pendingUpload").set(null,uploads);
                    pzaview.Main.beforeUpload(uploads,draws);
                    try{submit.invoke(uploads,draws);}
                    finally{pzaview.Main.afterUpload();pzaview.Main.endPrepare();}
                    var rig=Avatars.self.view;
                    check(rig.equipment==sample.flags,"crossed action frames "+sample.clip);
                    stock.equipment=sample.flags;
                    stock.update(bones,System.nanoTime());
                    int row=1;
                    for(int s=0;s<2;s++){
                        int wrist=rig.hands.wrist[s];
                        if(inAction)check(rig.pose[wrist].equals(stock.pose[wrist],.00002f),"base overrode "+sample.clip);
                        if(model[s]==null)continue;
                        var anchor=model[s].invert().transformPosition(stock.humanoid.originalGrip[s],new Vector3f());
                        var grip=rig.pose[wrist].transformPosition(rig.hands.palm[s],new Vector3f());
                        float error=OrbitTest.read(uploads,row++).transformPosition(anchor).distance(placed.transformPosition(grip));
                        check(error<.00002f,sample.clip+" hand "+s+" frame "+f+" detached "+error);
                        checks++;
                    }
                }
            }
        }
        System.out.println("PASS: "+checks+" GPU checks for meals, utensils, drinks, bags, independent props and action overrides");
    }
}
