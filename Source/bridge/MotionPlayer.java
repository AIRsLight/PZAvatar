package bridge;

import static bridge.MotionSet.*;
import java.util.Locale;
import zombie.characters.IsoPlayer;

/** One playback clock per character, shared by all cameras and shadow cascades. */
final class MotionPlayer {
    final MotionSet set;
    final MotionBlend selected,locomotion;
    boolean enabled,combat,blocked,seated,grounded=true;
    int action,slot,emote;
    long last,start,airSince,landSince;
    float phase,stride,side,forward,speed,stepScale=1;
    float dirX,dirZ=-1;
    private float x,y;
    private boolean moving;
    MotionPlayer(MotionSet set){this.set=set;selected=new MotionBlend(set);locomotion=new MotionBlend(set);}
    int count(){return set==null?0:set.samples.size();}
    Clip manual(){return action>0?set.samples.get(action-1):null;}
    void resolve(Animation fx,long now){
        if(set==null || fx==null)return;
        locomotion.reset();
        if(useBase() && slot==PRONE){
            // Never normalize the tail of a stand/crouch transition into a seated pose.
            for(int i=0;i<fx.basePose.size;i++){
                int id=fx.basePose.active[i];
                if(set.prone[id] && fx.basePose.weights[id]>.015f)
                    locomotion.add(id,fx.basePose.progress[id],fx.basePose.weights[id]);
            }
        }else if(useBase() && fx.basePose.size>0 && slot!=LAND && slot!=FALL && slot!=JUMP){
            // A stock velocity tree may have an idle sample but no moving samples in the SDK.
            // Do not normalize a residual standing weight into a full-body stand while moving.
            boolean valid=!moving;
            for(int i=0;i<fx.basePose.size;i++){
                int id=fx.basePose.active[i];
                if(set.prone[id]){valid=false;break;}
                Clip clip=set.samples.get(id-1);
                if(clip!=set.base[STAND] && clip!=set.base[CROUCH] && set.striding[id] && fx.basePose.weights[id]>.015f)
                    valid=true;
            }
            if(valid)locomotion.take(fx.basePose,1);
        }
        int v=Math.round(fx.get("VRCEmote"));
        int next=v>0 && v<set.emote.length?set.emote[v]:0;
        boolean changed=emote!=v;
        if(changed){emote=v;start=now;}
        selected.reset();
        if(next>0){
            var clip=set.samples.get(next-1);
            double progress=clip.duration()>0?(now-start)*1e-9/clip.duration():0;
            // The SDK's repeating VRCEmote states may reference non-looping proxy exports.
            if(clip.loop() || v==2 || v==4 || v==5 || v==10 || v==13)
                progress-=Math.floor(progress);
            selected.add(next,(float)progress,1);
            selected.rank=4;
        }
        // A custom Action controller may replace the standard SDK clips.
        if(fx.overlay.primary>0 && (next==0 || fx.overlay.rank>=4 && !standard(fx.overlay.primary)))
            selected.take(fx.overlay,fx.overlay.rank);
        if(selected.primary==0 && automatic() && fx.automatic.primary>0 &&
            (slot!=PRONE || set.prone[fx.automatic.primary]))
            selected.take(fx.automatic,fx.automatic.rank);
        action=selected.primary;
        phase=action==0?0:selected.progress[action];
    }
    private boolean standard(int id){
        for(int k:set.emote)if(k==id)return true;
        if(set.samples.get(id-1).title().startsWith("proxy_"))return true;
        return false;
    }
    int pulse(int value){
        if(set==null || value<1 || value>=set.emote.length || set.emote[value]==0)return 250;
        return Math.max(250,Math.round(set.samples.get(set.emote[value]-1).duration()*1000));
    }
    void advance(IsoPlayer p,long now){
        if(set==null)return;
        float dt=(now-last)*1e-9f;
        boolean fresh=last==0 || dt>.4f || dt<0;
        if(fresh)dt=0;
        last=now;
        if(p!=null){
            float px=p.getX(),py=p.getY();
            if(dt>.0001f){
                float dx=(px-x)/dt,dy=(py-y)/dt;
                float fx=p.getForwardDirectionX(),fy=p.getForwardDirectionY();
                if(Math.abs(dx)+Math.abs(dy)>40)dx=dy=0;
                float k=1-(float)Math.exp(-dt*15);
                side+=k*(dy*fx-dx*fy-side);
                forward+=k*(dx*fx+dy*fy-forward);
            }else side=forward=0;
            x=px;y=py;
            String state=p.getCurrentActionContextStateName();
            state=state==null?"":state.toLowerCase(Locale.ROOT);
            boolean jump=state.contains("jump") || state.contains("vault");
            combat=p.isAttacking() || p.isAiming() || state.contains("attack") || state.contains("swipe")
                || state.contains("shove") || state.contains("stomp") || state.contains("aim");
            var posture=Builtins.Posture.of(p);
            boolean ground=posture==Builtins.Posture.GROUND;
            seated=posture==Builtins.Posture.SEAT;
            blocked=p.isDead() || p.isAsleep() || p.isOnFloor() && !ground && !seated ||
                (p.isClimbing() || state.contains("climb")) && !jump ||
                state.contains("hit") || state.contains("bump") || state.contains("action") ||
                state.contains("reload") || state.contains("emote") || state.contains("grapple");

            boolean moving=p.isMoving() || p.isPlayerMoving() || p.isWalking() ||
                side*side+forward*forward>(this.moving?.018f:.055f);
            if(ground)groundSit(now);
            else choose(now,dt,moving,p.isRunning(),p.isSprinting(),p.isSneaking(),jump||p.isFalling());
        }else if(enabled)choose(now,dt,false,false,false,false,false);
    }
    void groundSit(long now){
        moving=false;grounded=true;
        speed=side=forward=0;
        airSince=landSince=0;
        if(slot!=PRONE){slot=PRONE;slotSince=now;}
    }
    void choose(long now,float dt,boolean move,boolean run,boolean sprint,boolean crouch,boolean air){
        if(air && grounded)airSince=now;
        if(!air && !grounded)landSince=now;
        grounded=!air;
        int target;
        speed=(float)Math.sqrt(side*side+forward*forward);
        if(air)target=now-airSince<300_000_000L?JUMP:FALL;
        else if(landSince!=0 && now-landSince<180_000_000L && !move)target=LAND;
        else if(!move)target=crouch?CROUCH:STAND;
        else if(crouch)target=SNEAK;
        else if(Math.abs(side)>Math.abs(forward)*1.12f)target=side>0?(run?RUN_RIGHT:RIGHT):(run?RUN_LEFT:LEFT);
        else if(forward<-.10f)target=run?RUN_BACK:BACK;
        else target=sprint?SPRINT:run?RUN:WALK;
        if(move){
            if(!moving)stride=0;
            if(speed>.12f){dirX=side/speed;dirZ=-forward/speed;}
            else if(!moving){dirX=0;dirZ=-1;}
        }
        moving=move;
        if(target!=slot){slot=target;slotSince=now;}
        Clip clip=set.base[slot];
        float cycle=clip!=null && clip.duration()>0?clip.duration():sprint?.55f:run?.68f:crouch?1.12f:1f;
        float nominal=sprint?5:run?3.6f:crouch?1:1.65f;
        float factor=speed>.15f?Math.max(.45f,Math.min(1.45f,speed/nominal)):1;
        if(clip==null && move)cycle/=(float)Math.sqrt(factor);
        stepScale+=(1-(float)Math.exp(-dt*9))*((float)Math.sqrt(factor)-stepScale);
        stride=(stride+dt/cycle)%1;
    }
    long slotSince;
    float clock(){
        if(action!=0)return phase;
        Clip clip=set.base[slot];
        return moving && slot!=JUMP && slot!=FALL?stride:
            clip==null || clip.duration()==0?0:(last-slotSince)*1e-9f/clip.duration();
    }
    private boolean automatic(){return set!=null && enabled && !blocked && !combat;}
    boolean useBase(){return automatic() && !seated;}
}
