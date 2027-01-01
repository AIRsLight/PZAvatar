package bridge;

import java.nio.*;
import java.nio.file.Path;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import jassimp.*;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.core.skinnedmodel.model.jassimp.*;
import zombie.core.skinnedmodel.animation.AnimationClip;
import zombie.core.skinnedmodel.animation.Keyframe;

/** Uses the local game's importer. No character meshes or game animations ship in this test. */
public final class IdleMotionTest {
    static ImportedSkeleton read(Path path,SkinningData bind)throws Exception{
        var p=ProcessedAiSceneParams.create();
        p.scene=Jassimp.importFile(path.toString(),EnumSet.of(AiPostProcessSteps.MAKE_LEFT_HANDED,
            AiPostProcessSteps.TRIANGULATE,AiPostProcessSteps.FLIP_UVS,AiPostProcessSteps.FLIP_WINDING_ORDER));
        p.mode=bind==null?JAssImpImporter.LoadMode.Normal:JAssImpImporter.LoadMode.AnimationOnly;
        p.skinnedTo=bind;p.animBonesScaleModifier=1;
        var mesh=p.scene.getMeshes().stream().max(Comparator.comparingInt(m->m.getBones().size())).orElse(null);
        return ImportedSkeleton.process(ImportedSkeletonParams.create(p,mesh));
    }
    @SuppressWarnings("unchecked")
    static <T> T get(ImportedSkeleton s,String name)throws Exception{
        var f=s.getClass().getDeclaredField(name);f.setAccessible(true);return (T)f.get(s);
    }
    static SkinningData skeleton(Path path)throws Exception{
        var f=read(path,null);
        return new SkinningData(get(f,"clips"),get(f,"bindPose"),get(f,"invBindPose"),get(f,"skinOffsetMatrices"),
            get(f,"skeletonHierarchy"),get(f,"boneIndices"));
    }
    private static Quaternionf rotation(Keyframe k){
        var q=k.rotation;return new Quaternionf(q.x,q.y,q.z,q.w).normalize();
    }
    private static Vector3f translation(Keyframe k){var p=k.position;return new Vector3f(p.x,p.y,p.z);}
    static Matrix4f sample(Keyframe[] keys,float time){
        if(keys==null || keys.length==0)return new Matrix4f();
        int j=0;
        while(j+1<keys.length && keys[j+1].time<time)j++;
        var a=keys[j];var b=keys[Math.min(j+1,keys.length-1)];
        float w=b.time==a.time?0:Math.max(0,Math.min(1,(time-a.time)/(b.time-a.time)));
        return new Matrix4f().translation(translation(a).lerp(translation(b),w)).rotate(rotation(a).slerp(rotation(b),w));
    }
    private static Vector3f joint(Rig rig,int bone){
        for(int i=0;i<rig.driver.length;i++)if(rig.driver[i]==bone)
            return rig.pose[i].transformPosition(rig.pack.nodes[i].rest(),new Vector3f());
        throw new AssertionError("missing bone "+bone);
    }
    private static Vector3f joint(Matrix4f[] poses,int bone){return poses[bone].getTranslation(new Vector3f());}
    private static void checkMotion(SkinningData skin,Path file,Pack[] packs)throws Exception{
        Map<String,AnimationClip> clips=get(read(file,skin),"clips");
        var clip=clips.values().iterator().next();
        float end=0;
        for(var k:clip.getKeyframes())end=Math.max(end,k.time);
        if(end<=0)throw new AssertionError("empty animation");
        int n=skin.numBones(),checks=0;
        var ids=BodyBinding.of(skin);
        if(ids!=BodyBinding.of(skin))throw new AssertionError("recreated binding");
        var rigs=Arrays.stream(packs).map(p->new Rig(p,ids,null)).toArray(Rig[]::new);
        var palette=BufferUtils.createFloatBuffer(n*16);
        var tmp=BufferUtils.createFloatBuffer(16);
        var world=new Matrix4f[n];
        float peak=0;
        double angle=0;
        for(int i=0;i<=40;i++){
            for(int j=0;j<n;j++){
                var local=sample(clip.getBoneFramesAt(j),end*i/40);
                int parent=skin.getParentBoneIdx(j);
                world[j]=parent<0?local:world[parent].mul(local,new Matrix4f());
                skin.boneOffset.get(j).store(tmp.clear());
                var skinMatrix=world[j].mul(new Matrix4f(tmp.flip()).transpose(),new Matrix4f());
                skinMatrix.transpose().get(j*16,palette);
            }
            for(var rig:rigs)rig.update(palette,1_000_000_000L+i*16_666_667L);
            for(int side=0;side<2;side++){
                String prefix=side==0?"Bip01_L_":"Bip01_R_";
                int shoulder=ids.get(prefix+"UpperArm"),elbow=ids.get(prefix+"Forearm"),wrist=ids.get(prefix+"Hand");
                var s=joint(world,shoulder);var e=joint(world,elbow);var w=joint(world,wrist);
                var upper=e.sub(s,new Vector3f()).normalize();
                var lower=w.sub(e,new Vector3f()).normalize();
                angle+=Math.toDegrees(Math.atan2(w.z-s.z,s.y-w.y))/82.;
                for(var rig:rigs){
                    var a=joint(rig,shoulder);var b=joint(rig,elbow);var c=joint(rig,wrist);
                    float u=b.sub(a,new Vector3f()).normalize().distance(upper);
                    float l=c.sub(b,new Vector3f()).normalize().distance(lower);
                    float grip=rig.humanoid.wristDelta[side].add(w,new Vector3f()).distance(c);
                    peak=Math.max(peak,Math.max(u,l));
                    if(!(u<.001f && l<.001f && grip<.00002f))
                        throw new AssertionError(rig.pack.name+" frame "+i+" "+prefix+" upper "+u+" lower "+l+" grip "+grip);
                    checks+=3;
                }
            }
        }
        System.out.printf(Locale.ROOT,"PASS: %s, %d direction/grip checks, max direction error %.7f, mean native shoulder-wrist angle %.2f deg%n",file.getFileName(),checks,peak,angle);
    }
    public static void main(String[] args)throws Exception{
        JAssImpImporter.Init();
        Path media=Path.of(args[0],"media");
        Pack[] packs=new Pack[args.length-1];
        for(int i=1;i<args.length;i++)packs[i-1]=Pack.load(Path.of(args[i]));
        if(packs.length==0)throw new AssertionError("pack required");
        for(String body:new String[]{"FemaleBody.x","MaleBody.x"}){
            var skin=skeleton(media.resolve("models_X/Skinned").resolve(body));
            System.out.println("Checking "+body+" ("+skin.numBones()+" bones)");
            for(String motion:new String[]{"Bob_Idle.x","Bob_Idle_HeavyBreathing.x"})
                checkMotion(skin,media.resolve("anims_X/Bob").resolve(motion),packs);
        }
    }
}
