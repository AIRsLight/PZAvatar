package bridge;

import static bridge.DisplayTest.check;
import static bridge.IdleMotionTest.*;
import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import zombie.core.skinnedmodel.animation.AnimationClip;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.core.skinnedmodel.model.jassimp.JAssImpImporter;
import zombie.characters.IsoPlayer;

/** Retarget seated lower-body clips, including the separate reading layer. */
public final class SeatMotionTest {
    static AnimationClip clip(Path media,SkinningData skin,String name)throws Exception{
        Map<String,AnimationClip> clips=get(IdleMotionTest.read(media.resolve("anims_X/Bob/Bob_"+name+".x"),skin),"clips");
        return clips.values().iterator().next();
    }
    static Matrix4f[] samplePose(SkinningData skin,AnimationClip lower,AnimationClip read,float progress,FloatBuffer pose){
        var world=new Matrix4f[skin.numBones()];
        var tmp=BufferUtils.createFloatBuffer(16);
        var ids=skin.boneIndices;
        for(int j=0;j<world.length;j++){
            int parent=skin.getParentBoneIdx(j);
            var local=sample(lower.getBoneFramesAt(j),lower.getDuration()*progress);
            if(read!=null){
                int i=j;
                while(i>=0 && i!=ids.get("Bip01_Spine1"))i=skin.getParentBoneIdx(i);
                boolean spine=j==ids.get("Bip01_Spine");
                if(spine || i>=0 || j==ids.get("Bip01_Prop1") || j==ids.get("Bip01_Prop2")){
                    var upper=sample(read.getBoneFramesAt(j),read.getDuration()*progress);
                    if(spine)local.lerp(upper,.5f);else local=upper;
                }
            }
            world[j]=parent<0?local:world[parent].mul(local,new Matrix4f());
            skin.boneOffset.get(j).store(tmp.clear());
            world[j].mul(new Matrix4f(tmp.flip()).transpose(),new Matrix4f()).transpose().get(j*16,pose);
        }
        return world;
    }
    static int node(Pack pack,String name){
        for(int i=0;i<pack.nodes.length;i++)if(pack.nodes[i].driver().equals(name))return i;
        throw new AssertionError("missing "+name);
    }
    static Vector3f joint(Rig rig,int id){
        return rig.pose[id].transformPosition(rig.pack.nodes[id].rest(),new Vector3f());
    }
    public static void main(String[] args)throws Exception{
        JAssImpImporter.Init();
        Path media=Path.of(args[0],"media");
        var player=pzaview.InventoryFixture.fixture(IsoPlayer.class);
        player.setSitOnGround(true);
        check(!new Main.GripFrame(player).furniture(),"ground sit treated as furniture");
        player.setSitOnGround(false);player.setSittingOnFurniture(true);
        check(new Main.GripFrame(player).furniture(),"furniture flag missing");
        int frames=0;
        float maxHip=0,maxFoot=0,maxLength=0,maxShift=0;
        for(String name:new String[]{"FemaleBody.x","MaleBody.x"}){
            var skin=skeleton(media.resolve("models_X/Skinned").resolve(name));
            var ids=BodyBinding.of(skin);
            var pose=BufferUtils.createFloatBuffer(16*skin.numBones());
            var book=clip(media,skin,"IdleReadBook");
            var clips=new ArrayList<AnimationClip>();
            for(String action:new String[]{"Seated_SitDown","Seated_SitDown_L","Seated_SitDown_R","SatChair",
                    "SatChair_2Hand","SatChair_rifle","Seated_StandUp","Seated_StandUp_L","Seated_StandUp_R"})
                clips.add(clip(media,skin,action));
            for(int k=1;k<args.length;k++){
                var p=Pack.load(Path.of(args[k]));
                var old=new Rig(p,ids,null);
                var rig=new Rig(p,ids,null);
                rig.furniture=true;
                long time=1000000000L;
                int[][] legs=new int[2][3];
                for(int side=0;side<2;side++){
                    String prefix=side==0?"Bip01_L_":"Bip01_R_";
                    legs[side]=new int[]{node(p,prefix+"Thigh"),node(p,prefix+"Calf"),node(p,prefix+"Foot")};
                }
                for(int i=0;i<clips.size();i++)for(int f=0;f<=16;f++){
                    var world=samplePose(skin,clips.get(i),i==3?book:null,f/16f,pose);
                    old.equipment=rig.equipment=i==3?Hands.ACTION|Hands.RIGHT:0;
                    old.update(pose,time);rig.update(pose,time);time+=16666667L;
                    float nativeHip=(world[ids.get("Bip01_L_Thigh")].m31()+world[ids.get("Bip01_R_Thigh")].m31())*.5f;
                    float hip=0,prior=0;
                    for(int[] leg:legs){
                        var thigh=joint(rig,leg[0]);
                        var knee=joint(rig,leg[1]);
                        var ankle=joint(rig,leg[2]);
                        if(i==3)check(Math.abs(thigh.y-knee.y)<.45f*thigh.distance(knee),"standing legs in reading pose");
                        hip+=thigh.y*.5f;prior+=joint(old,leg[0]).y*.5f;
                        maxFoot=Math.max(maxFoot,ankle.distance(joint(old,leg[2])));
                        maxLength=Math.max(maxLength,Math.abs(thigh.distance(knee)-p.nodes[leg[0]].rest().distance(p.nodes[leg[1]].rest())));
                        maxLength=Math.max(maxLength,Math.abs(knee.distance(ankle)-p.nodes[leg[1]].rest().distance(p.nodes[leg[2]].rest())));
                    }
                    if(i>=3 && i<=5){
                        maxHip=Math.max(maxHip,Math.abs(hip-nativeHip));
                        maxShift=Math.max(maxShift,Math.abs(prior-hip));
                    }
                    if(nativeHip>.47f)check(Math.abs(hip-prior)<.00001f,"standing pose shifted");
                    check(Math.abs(hip-prior)<=Math.abs(nativeHip-prior)+.00001f,"seat overshoot");
                    frames++;
                }
            }
        }
        System.out.printf(Locale.ROOT,"Chair %d frames: hip %.7f foot %.7f length %.7f max shift %.6f%n",
            frames,maxHip,maxFoot,maxLength,maxShift);
        check(frames>0 && maxHip<.00005f && maxFoot<.00005f && maxLength<.00005f,"seat alignment");
    }
}
