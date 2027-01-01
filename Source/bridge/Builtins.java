package bridge;

import java.util.Set;
import zombie.characters.IsoPlayer;

final class Builtins {
    private static final Set<String> NAMES=Set.of("IsLocal","Viseme","Voice","GestureLeft","GestureRight",
        "GestureLeftWeight","GestureRightWeight","AngularY","VelocityX","VelocityY","VelocityZ","VelocityMagnitude",
        "Upright","Grounded","Seated","AFK","TrackingType","VRMode","MuteSelf","InStation","Earmuffs",
        "IsOnFriendsList","AvatarVersion","ScaleModified","ScaleFactor","ScaleFactorInverse",
        "EyeHeightAsMeters","EyeHeightAsPercent","IsAnimatorEnabled","PreviewMode","IsInVR",
        "PZ_Aiming","PZ_Attacking","PZ_Sneaking","PZ_Running","PZ_Sprinting","PZ_Driving","PZ_Dead","PZ_Moving");
    static boolean is(String name){return NAMES.contains(name) || PlayerStatus.is(name);}
    static float motionRest(String name){
        return switch(name){
            case "Upright","Grounded" -> 1;
            case "VelocityX","VelocityY","VelocityZ","VelocityMagnitude","AngularY","Seated","InStation","AFK",
                 "PZ_Aiming","PZ_Attacking","PZ_Sneaking","PZ_Running","PZ_Sprinting","PZ_Driving","PZ_Moving" -> 0;
            default -> Float.NaN;
        };
    }
    private float x,y,z,lastAngle,side,vertical,forward,yaw;
    private long time;
    enum Posture {
        FREE,SEAT,GROUND;
        static Posture of(boolean vehicle,boolean furniture,boolean ground){
            return vehicle || furniture?SEAT:ground?GROUND:FREE;
        }
        static Posture of(IsoPlayer p){
            return of(p.getVehicle()!=null,p.isSittingOnFurniture(),p.isSitOnGround());
        }
        void apply(Animation a,boolean airborne,boolean floor,boolean sneak){
            a.input("Seated",this==SEAT?1:0);
            a.input("InStation",this==SEAT?1:0);
            a.input("Grounded",this==GROUND || !airborne?1:0);
            a.input("Upright",this==SEAT?.52f:this==GROUND || floor?.15f:sneak?.65f:1);
        }
    }
    static float clamp(float v,float lo,float hi){return Math.max(lo,Math.min(hi,v));}
    static void constants(Animation a){
        for(String k:NAMES)a.input(k,0);
        a.input("IsLocal",a.local?1:0);a.input("Grounded",1);a.input("Upright",1);
        a.input("TrackingType",3);a.input("AvatarVersion",3);a.input("ScaleFactor",1);a.input("ScaleFactorInverse",1);
        a.input("IsAnimatorEnabled",1);
        float h=a.graph.height>0?a.graph.height:1.6f;
        a.input("EyeHeightAsMeters",h);a.input("EyeHeightAsPercent",clamp((h-.2f)/4.8f,0,1));
    }
    void sample(Animation a,IsoPlayer p,long now){
        float dt=(float)((now-time)*1e-9);
        float px=p.getX(),py=p.getY(),pz=p.getZ();
        float fx=p.getForwardDirectionX(),fy=p.getForwardDirectionY();
        float angle=(float)Math.atan2(fy,fx);
        if(time==0 || dt>.4f || dt<0){
            side=vertical=forward=yaw=0;
        }else if(dt<.01f)return;
        else{
            float dx=(px-x)/dt,dy=(py-y)/dt;
            float turn=(float)Math.toDegrees(Math.IEEEremainder(angle-lastAngle,Math.PI*2))/dt;
            float blend=1-(float)Math.exp(-dt*13);
            if(Math.abs(dx)+Math.abs(dy)>40 || p.getVehicle()!=null)dx=dy=0;
            side+=(clamp(dy*fx-dx*fy,-12,12)-side)*blend;
            forward+=(clamp(dx*fx+dy*fy,-12,12)-forward)*blend;
            vertical+=(clamp((pz-z)*2.45f/dt,-12,12)-vertical)*blend;
            yaw+=(clamp(turn,-720,720)-yaw)*blend;
        }
        time=now;x=px;y=py;z=pz;lastAngle=angle;
        Posture posture=Posture.of(p);
        // Don't let the smoothed velocity select a crawling clip after sitting down.
        if(posture==Posture.GROUND)side=vertical=forward=yaw=0;
        a.input("VelocityX",side);a.input("VelocityY",vertical);a.input("VelocityZ",forward);
        a.input("VelocityMagnitude",(float)Math.sqrt(side*side+vertical*vertical+forward*forward));
        a.input("AngularY",yaw);
        posture.apply(a,p.isFalling()||p.isClimbing(),p.isOnFloor(),p.isSneaking());
        a.input("AFK",p.isAsleep()?1:0);a.input("MuteSelf",p.isVoiceMute?1:0);
        boolean speaking=p.isSpeaking() && !p.isVoiceMute;
        a.input("Voice",speaking?.65f:0);a.input("Viseme",speaking?10+(int)(now/145000000L%5):0);
        a.input("PZ_Aiming",p.isAiming()?1:0);a.input("PZ_Attacking",p.isAttacking()?1:0);
        a.input("PZ_Sneaking",p.isSneaking()?1:0);a.input("PZ_Running",p.isRunning()?1:0);
        a.input("PZ_Sprinting",p.isSprinting()?1:0);a.input("PZ_Driving",p.isDriving()?1:0);
        a.input("PZ_Dead",p.isDead()?1:0);a.input("PZ_Moving",p.isMoving()?1:0);
        if(a.status.active())a.status.sample(a.parameters,p.getStats(),p.getMoodles());
    }
}
