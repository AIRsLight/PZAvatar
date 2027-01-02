package pzaview;

import java.util.Locale;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import zombie.core.skinnedmodel.animation.AnimationClip;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.animation.AnimationTrack;
import zombie.core.skinnedmodel.model.SkinningData;

/** Sample the two independent chains before PZ mixes the spine and camera pose. */
final class MealMount {
    private static boolean meal(String name){
        if(name==null)return false;
        String s=name.toLowerCase(Locale.ROOT);
        return s.startsWith("eat") || s.contains("_eat") || s.contains("idleeating") ||
            s.contains("sittingeating") || s.contains("drink");
    }

    static Matrix4f capture(AnimationPlayer player,bridge.BodyBinding binding){
        if(player==null || player.getMultiTrack()==null)return null;
        try{
            var skin=player.getSkinningData();
            if(skin==null || skin.boneIndices==null)return null;
            int hand=skin.boneIndices.getOrDefault("Bip01_L_Hand",-1);
            int prop=skin.boneIndices.getOrDefault("Bip01_Prop2",-1);
            if(hand<0 || prop<0 || hand>=skin.numBones() || prop>=skin.numBones())return null;
            AnimationTrack best=null;
            float weight=0;
            for(var track:player.getMultiTrack().getTracks()){
                var clip=track.getClip();
                if(clip==null || !(meal(track.getName()) || meal(clip.name)))continue;
                float w=track.getBlendWeight()*Math.min(track.getBoneWeight(hand),track.getBoneWeight(prop));
                if(w>weight){weight=w;best=track;}
            }
            if(best==null)return null;
            var clip=best.getClip();
            float t=best.getCurrentAnimationTime();
            if(!Float.isFinite(t))return null;
            var wrist=world(skin,clip,hand,t);
            var item=world(skin,clip,prop,t);
            if(wrist==null || item==null)return null;
            // The display multiplies by the skinned wrist (world * inverse bind).
            var socket=wrist.invert().mul(item);
            return binding.leftSocket(socket) && socket.isFinite() &&
                Math.abs(socket.determinant3x3())>1e-7f?socket:null;
        }catch(IndexOutOfBoundsException | NullPointerException | java.util.ConcurrentModificationException e){
            // A replaced track or partial mod clip may have no samples for this rig.
            return null;
        }
    }

    private static Matrix4f world(SkinningData skin,AnimationClip clip,int bone,float time){
        var result=new Matrix4f();
        var local=new Matrix4f();
        var q=new Quaternionf();var r=new Quaternionf();
        for(int depth=0;bone>=0;bone=skin.getParentBoneIdx(bone)){
            if(depth++>=skin.numBones() || bone>=skin.numBones())return null;
            var keys=clip.getBoneFramesAt(bone);
            if(keys==null || keys.length==0)return null;
            int lo=0,hi=keys.length-1;
            while(hi-lo>1){
                int mid=(hi+lo)>>>1;
                if(keys[mid].time<time)lo=mid;else hi=mid;
            }
            var a=keys[lo];var b=keys[hi];
            float f=b.time<=a.time?0:Math.max(0,Math.min(1,(time-a.time)/(b.time-a.time)));
            var p=a.position;var end=b.position;
            var from=a.rotation;var to=b.rotation;
            q.set(from.x,from.y,from.z,from.w).normalize();
            q.slerp(r.set(to.x,to.y,to.z,to.w).normalize(),f);
            local.translation(p.x+f*(end.x-p.x),p.y+f*(end.y-p.y),p.z+f*(end.z-p.z)).rotate(q);
            result.mulLocal(local);
        }
        return result;
    }
}
