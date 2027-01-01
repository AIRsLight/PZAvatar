package bridge;

import java.nio.FloatBuffer;
import java.nio.file.*;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.core.skinnedmodel.model.jassimp.JAssImpImporter;
import zombie.core.skinnedmodel.animation.AnimationClip;
import static bridge.MotionSet.*;

public final class NativeStrideTest {
    private static void require(boolean b,String why){if(!b)throw new AssertionError(why);}
    static final class Sequence {
        final SkinningData skin;
        final AnimationClip clip;
        final float end;
        final FloatBuffer bones,temp;
        final Matrix4f[] world;
        Sequence(SkinningData skin,Path file)throws Exception{
            this.skin=skin;
            Map<String,AnimationClip> clips=IdleMotionTest.get(IdleMotionTest.read(file,skin),"clips");
            clip=clips.values().iterator().next();
            float total=0;
            for(var k:clip.getKeyframes())total=Math.max(total,k.time);
            end=total;
            require(end>0,"No animation "+file);
            bones=BufferUtils.createFloatBuffer(skin.numBones()*16);
            temp=BufferUtils.createFloatBuffer(16);
            world=new Matrix4f[skin.numBones()];
        }
        FloatBuffer at(float phase){
            for(int i=0;i<world.length;i++){
                var joint=IdleMotionTest.sample(clip.getBoneFramesAt(i),phase*end);
                int parent=skin.getParentBoneIdx(i);
                world[i]=parent<0?joint:world[parent].mul(joint,new Matrix4f());
                skin.boneOffset.get(i).store(temp.clear());
                world[i].mul(new Matrix4f(temp.flip()).transpose(),new Matrix4f()).transpose().get(i*16,bones);
            }
            return bones;
        }
    }
    private static Pack load(Path dir,Path path)throws Exception{
        var p=Pack.load(path);
        var key=Avatars.fingerprint(path);
        var file=dir.resolve(path.getFileName().toString().replaceFirst("(?i)\\.pza6?$",".pzam"));
        if(!Files.exists(file))file=dir.resolve(key+".pzam");
        p.motions=MotionSet.read(p,file,key);
        require(p.motions!=null,"No motion file "+path);
        return p;
    }
    private static Vector3f pos(Rig r,int idx){
        int id=r.motion.set.map[idx];
        return r.pose[id].transformPosition(r.pack.nodes[id].rest(),new Vector3f());
    }
    private static int run(Sequence seq,int slot,Pack[] packs,int held){
        var ids=BodyBinding.of(seq.skin);
        int checks=0;
        var nativeRig=new Rig[packs.length];
        var base=new Rig[packs.length];
        float[] travel=new float[packs.length];
        for(int i=0;i<packs.length;i++){
            var p=packs[i];
            nativeRig[i]=new Rig(p,ids,null);
            var r=base[i]=new Rig(p,ids,null);
            nativeRig[i].equipment=r.equipment=held;
            var state=r.motion=new MotionPlayer(p.motions);
            state.enabled=true;
            state.side=slot==LEFT?-1.3f:slot==RIGHT?1.3f:0;
            state.forward=state.side!=0?0:slot==BACK?-1.5f:slot==RUN?3.5f:slot==SPRINT?5:1.5f;
        }
        for(int f=0;f<=48;f++){
            long now=1_000_000_000L+Math.round(1e9*seq.end*f/48);
            FloatBuffer pose=seq.at((slot==BACK?48-f:f)/48f);
            for(int i=0;i<packs.length;i++){
                var r=base[i];var stock=nativeRig[i];
                var m=r.motion;
                m.last=now;
                m.choose(now,seq.end/48,true,slot==RUN,slot==SPRINT,slot==SNEAK,false);
                require(m.slot==slot,"Wrong slot "+slot);
                stock.update(pose,now);
                r.update(pose,now);
                if(m.set.base[slot]!=null)continue;
                for(int j=0;j<BODY;j++){
                    int id=m.set.map[j];
                    if(id<0)continue;
                    if(!r.pose[id].equals(stock.pose[id],.00002f))
                        throw new AssertionError(packs[i].name+" "+slot+" frame="+f+" joint="+NAMES[j]);
                    checks++;
                }
                for(int side=0;side<2;side++){
                    float error=r.humanoid.gripDelta[side].distance(stock.humanoid.gripDelta[side]);
                    require(error<.00001f,"Grip drift "+error);
                }
                var diff=pos(r,16).sub(pos(r,19));
                travel[i]=Math.max(travel[i],Math.abs(diff.y)+Math.abs(diff.z));
            }
        }
        for(int i=0;i<packs.length;i++)if(packs[i].motions.base[slot]==null)
            require(travel[i]>.025f,"Frozen gait "+packs[i].name+" slot="+slot);
        return checks;
    }
    public static void main(String[] args)throws Exception{
        JAssImpImporter.Init();
        Path media=Path.of(args[0],"media"),motion=Path.of(args[1]);
        var packs=new Pack[args.length-2];
        for(int i=0;i<packs.length;i++)packs[i]=load(motion,Path.of(args[i+2]));
        var names=new String[]{"Walk","Run","Sprint","WalkSneak","WalkLowSneak","Strafe_Left","Strafe_Right","Walk"};
        int[] slots={WALK,RUN,SPRINT,SNEAK,SNEAK,LEFT,RIGHT,BACK};
        int n=0;
        for(String body:new String[]{"FemaleBody","MaleBody"}){
            var skin=IdleMotionTest.skeleton(media.resolve("models_X/Skinned/"+body+".x"));
            for(int i=0;i<names.length;i++){
                var seq=new Sequence(skin,media.resolve("anims_X/Bob/Bob_"+names[i]+".x"));
                n+=run(seq,slots[i],packs,i%2==0?0:Hands.RIGHT);
            }
        }
        require(n>0,"No native strides checked");
        System.out.println("PASS native locomotion, 2 skeletons x 8 cases x "+packs.length+" avatars, "+n+" joint checks and stable grips");
    }
}
