package bridge;

import java.nio.file.Path;
import java.util.Map;
import java.util.Locale;
import org.lwjgl.BufferUtils;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import zombie.core.skinnedmodel.model.jassimp.JAssImpImporter;
import zombie.core.skinnedmodel.animation.AnimationClip;
import static bridge.IdleMotionTest.*;

public final class GripTest {
    private static void lengths(Rig r,int wrist){
        for(int j=0;j<2;j++){
            int parent=r.copy[wrist];
            while(parent>=0 && r.driver[parent]<0)parent=r.copy[parent];
            if(parent<0)throw new AssertionError("Missing arm joint");
            var a=r.pack.nodes[wrist].rest();
            var b=r.pack.nodes[parent].rest();
            float length=r.pose[wrist].transformPosition(a,new Vector3f()).distance(r.pose[parent].transformPosition(b,new Vector3f()));
            if(!(Math.abs(length-a.distance(b))<.00002f))throw new AssertionError("Stretched arm "+r.pack.name);
            wrist=parent;
        }
    }
    public static void main(String[] args)throws Exception{
        JAssImpImporter.Init();
        var media=Path.of(args[0],"media");
        Pack[] packs=new Pack[args.length-1];
        for(int i=1;i<args.length;i++)packs[i-1]=Pack.load(Path.of(args[i]));
        int checks=0;
        for(String body:new String[]{"FemaleBody.x","MaleBody.x"}){
            var skin=skeleton(media.resolve("models_X/Skinned").resolve(body));
            int n=skin.numBones(),prop=skin.boneIndices.get("Bip01_Prop1");
            var palette=BufferUtils.createFloatBuffer(n*16);
            var tmp=BufferUtils.createFloatBuffer(16);
            var worlds=new Matrix4f[n];
            for(String name:new String[]{"Idle","IdleAim1Hand","IdleAimBat","IdleBat","IdleNoAimBat",
                    "IdleAimBat_Up45","IdleAimBat_Up75","IdleAimBat_Down","IdleAimBat_Down75",
                    "IdleToAim_Bat","AimToIdle_Bat","WalkAimBat","WalkNoAimBat","AttackBat01_Hit",
                    "AttackFloorBat","AttackBat_Miss","IdleNoAim1Hand",
                    "Idle1HandExt01","Idle1HandExt02","Idle1HandExt03","Idle1HandExt04","Idle1HandExt05"}){
                boolean shared=name.contains("Bat");
                Map<String,AnimationClip> clips=get(read(media.resolve("anims_X/Bob/Bob_"+name+".x"),skin),"clips");
                var clip=clips.values().iterator().next();
                float length=0,peak=0;
                for(var k:clip.getKeyframes())length=Math.max(length,k.time);
                var rigs=new Rig[packs.length];
                for(int i=0;i<rigs.length;i++){
                    rigs[i]=new Rig(packs[i],BodyBinding.of(skin),null);
                    rigs[i].equipment=Hands.SHAFT|Hands.RIGHT|(shared?Hands.SHARED|Hands.LEFT:0);
                }
                for(int f=0;f<=40;f++){
                    for(int j=0;j<n;j++){
                        var local=sample(clip.getBoneFramesAt(j),length*f/40);
                        int parent=skin.getParentBoneIdx(j);
                        var world=worlds[j]=parent<0?local:worlds[parent].mul(local,new Matrix4f());
                        skin.boneOffset.get(j).store(tmp.clear());
                        world.mul(new Matrix4f(tmp.flip()).transpose(),new Matrix4f()).transpose().get(j*16,palette);
                    }
                    for(var r:rigs){
                        r.update(palette,1_000_000_000L+16_666_667L*f);
                        var shaft=r.humanoid.item[1].mul(worlds[prop],new Matrix4f()).invert();
                        float main=0;
                        for(int s=1;s>=(shared?0:1);s--){
                            lengths(r,r.hands.wrist[s]);
                            var palm=r.pose[r.hands.wrist[s]].transformPosition(r.hands.palm[s],new Vector3f());
                            var pos=shaft.transformPosition(palm);
                            float error=(float)Math.sqrt(pos.x*pos.x+pos.z*pos.z);
                            if(name.equals("AttackBat_Miss") && s==1){
                                if(f==20 && !(error>.15f))throw new AssertionError("Missing release "+r.pack.name);
                                continue;
                            }
                            if(!(error<(s==1?.0001f:.012f)))
                                throw new AssertionError(body+" "+name+" "+r.pack.name+" frame "+f+" side "+s+" gap "+error);
                            if(s==1)main=pos.y;
                            if(s==1 && !shared && Math.abs(pos.y)>.023f)
                                throw new AssertionError("primary hand slid off grip "+r.pack.name);
                            if(s==0 && !name.equals("AttackBat_Miss") && Math.abs(pos.y-main)<.025f)
                                throw new AssertionError("overlapping grips "+r.pack.name);
                            peak=Math.max(peak,error);checks++;
                        }
                    }
                }
                System.out.printf(Locale.ROOT,"GRIP %s %s max axis gap %.7f%n",body,name,peak);
            }
        }
        System.out.println("PASS: "+checks+" grip centres on native animation frames");
    }
}
