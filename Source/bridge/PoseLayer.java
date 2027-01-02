package bridge;

import static bridge.MotionSet.*;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Compose the selected Unity pose with the original PZ pose at the avatar's own joints. */
final class PoseLayer {
    private final MotionSet set;
    private final Stride stride;
    private final Pack pack;
    private final Vector3f offset=new Vector3f();
    private final Quaternionf[] other=new Quaternionf[COUNT];
    private final Quaternionf[] target=new Quaternionf[COUNT],current=new Quaternionf[COUNT],from=new Quaternionf[COUNT];
    private final Matrix4f[] frame=new Matrix4f[BODY];
    final Matrix4f[] extra;
    private final Vector3f hips=new Vector3f(),pivot=new Vector3f(),lastHips=new Vector3f(),fromHips=new Vector3f();
    private final Quaternionf tmp=new Quaternionf(),turn=new Quaternionf();
    private long changed;
    private int mode=-1;
    private final Vector3f ankleDelta=new Vector3f(),lastDelta=new Vector3f();
    private long lastStep,observed;

    // Detect a frozen input separately from a missing SDK proxy. Relative ankle travel
    // ignores actor translation, camera motion and torso-only breathing at idle.
    private boolean hasGameStride(Matrix4f[] drive,long now){
        drive[set.map[16]].transformPosition(rest(16),ankleDelta);
        drive[set.map[19]].transformPosition(rest(19),pivot);
        ankleDelta.sub(pivot);
        if(observed==0 || now<observed || now-observed>400_000_000L){
            lastDelta.set(ankleDelta);
            lastStep=now;
        }else if(ankleDelta.distanceSquared(lastDelta)>.000025f){
            lastDelta.set(ankleDelta);
            lastStep=now;
        }
        observed=now;
        return now-lastStep<280_000_000L;
    }

    PoseLayer(Pack p){
        set=p.motions;pack=p;stride=new Stride(p,set);
        extra=new Matrix4f[p.nodes.length];
        for(int j=0;j<COUNT;j++){
            other[j]=new Quaternionf();target[j]=new Quaternionf();current[j]=new Quaternionf();from[j]=new Quaternionf();
            if(j<BODY)frame[j]=new Matrix4f();
        }
        if(set.map[2]>=0 && set.map[3]>=0)extra[set.map[3]]=new Matrix4f();
    }
    private Vector3f rest(int i){return pack.nodes[set.map[i]].rest();}
    private void stock(Matrix4f[] drive,int i){
        if(set.map[i]<0)return;
        if(extra[set.map[i]]!=null)target[i].set(target[set.parents[i]]);
        else drive[set.map[i]].getUnnormalizedRotation(target[i]).normalize();
    }
    private void captureStock(Rig rig,Matrix4f[] drive){
        drive[set.map[0]].transformPosition(rest(0),lastHips).sub(rest(0));
        for(int i=0;i<BODY;i++){
            stock(drive,i);
            current[i].set(target[i]);
        }
        for(int i=BODY;i<COUNT;i++){
            int id=set.map[i];
            if(id>=0 && rig.hands.digits[id]!=null)
                rig.hands.digits[id].local.getNormalizedRotation(current[i]);
        }
    }
    void apply(Rig rig,Matrix4f[] drive,long now){
        MotionPlayer state=rig.motion;
        boolean timed=(rig.equipment&Hands.ACTION)!=0;
        int action=state.action,slot=!timed && state.useBase()?state.slot:0;
        if(action==0 && movingSlot(slot) && state.locomotion.size==0 && set.base[slot]==null){
            // Leave the game's already retargeted full-body pose and foot contact intact.
            if(hasGameStride(drive,now))slot=0;
        }else observed=0;
        int requested=action>0?100+action:slot;
        boolean interrupt=action==0 && (timed || state.combat || state.blocked || state.seated);
        if(mode!=requested || interrupt){
            if(mode==0 && changed==0 && requested!=0)captureStock(rig,drive);
            changed=mode<0 || interrupt?0:now;
            for(int i=0;i<COUNT;i++)from[i].set(current[i]);
            fromHips.set(lastHips);mode=requested;
        }
        float t=changed==0?1:Math.max(0,Math.min(1,(now-changed)*1e-9f/.15f));
        t=t*t*(3-2*t);
        boolean custom=action>0;
        int fingers=0;
        boolean graph=!custom && slot>0 && state.locomotion.size>0;
        var clip=custom?state.manual():graph?set.samples.get(state.locomotion.primary-1):set.base[slot];
        boolean gait=action==0 && movingSlot(slot) && clip==null;
        if(gait)clip=set.base[STAND];
        if(clip==null && action==0 && t>=1 && !gait){
            if(set.map[3]>=0 && extra[set.map[3]]!=null)extra[set.map[3]].identity();
            mode=requested;changed=0;
            return;
        }
        if(custom)fingers=state.selected.sample(target,hips,other,offset,tmp);
        else if(graph)state.locomotion.sample(target,hips,other,offset,tmp);
        else if(clip!=null)clip.sample(!gait?state.clock():0,target,hips,tmp);
        else{
            hips.zero();
            for(int i=0;i<COUNT;i++)target[i].identity();
        }
        if(action==0){
            if(gait){
                if(clip==null)for(int i=6;i<14;i++)stock(drive,i);
                stride.animate(state,target,hips);
            }else if(clip==null){
                drive[set.map[0]].transformPosition(rest(0),hips).sub(rest(0));
                stock(drive,0);
                for(int i=14;i<BODY;i++)stock(drive,i);
                for(int i=1;i<14;i++)stock(drive,i);
            }
            if(slot!=PRONE){
                if((rig.equipment&Hands.LEFT)!=0)for(int i=6;i<10;i++)stock(drive,i);
                if((rig.equipment&Hands.RIGHT)!=0)for(int i=10;i<14;i++)stock(drive,i);
            }
        }
        lastHips.set(fromHips).lerp(hips,t);
        for(int i=0;i<BODY;i++){
            int node=set.map[i];
            if(node<0)continue;
            current[i].set(from[i]).slerp(target[i],t).normalize();
            Vector3f r=rest(i);
            int parent=set.parents[i];
            if(parent<0)pivot.set(r).add(lastHips);
            else frame[parent].transformPosition(r,pivot);
            frame[i].translation(pivot).rotate(current[i]).translate(-r.x,-r.y,-r.z);
        }
        float lift=0;
        if(action==0 && slot!=JUMP && slot!=FALL && slot!=PRONE && slot!=0 && !gait){
            float floor=Float.POSITIVE_INFINITY;
            for(int i=16;i<=19;i+=3)
                floor=Math.min(floor,frame[i].transformPosition(rest(i),pivot).y-rest(i).y);
            if(Math.abs(floor)<.25f)lift=-floor*t;
        }
        for(int i=0;i<BODY;i++){
            int id=set.map[i];if(id<0)continue;
            if(extra[id]!=null){
                int parent=set.parents[i];
                current[parent].conjugate(turn).mul(current[i]);
                var r=rest(i);
                extra[id].rotationAround(turn,r.x,r.y,r.z);
            }else drive[id].set(frame[i]).translateLocal(0,lift,0);
        }
        for(int j=BODY;j<COUNT;j++){
            int id=set.map[j];
            if(id<0 || rig.hands.digits[id]==null)continue;
            var local=rig.hands.digits[id].local;
            if((fingers&(j<35?1:2))!=0){
                target[set.parents[j]].conjugate(tmp).mul(target[j]);
            }else local.getNormalizedRotation(tmp);
            current[j].set(from[j]).slerp(tmp,t).normalize();
            var r=rest(j);
            local.rotationAround(current[j],r.x,r.y,r.z);
        }
    }
}
