package bridge;

import java.nio.FloatBuffer;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Quaternionf;

final class Rig {
    // Nominal PZ rest pivots, in the skinned model's left-handed coordinate system.
    static final Map<String,Vector3f> bind=new HashMap<>();
    static final Map<String,String> next=new HashMap<>();
    static {
        joint("Pelvis",0,.505f,.011f,"Spine");
        joint("Spine",0,.557f,.011f,"Spine1");
        joint("Spine1",0,.663f,.017f,"Neck");
        joint("Neck",0,.792f,.038f,"Head");
        joint("Head",0,.825f,.029f,null);
        for(int s:new int[]{1,-1}){
            String p=s==1?"L_":"R_";
            joint(p+"Clavicle",s*.016f,.768f,.038f,p+"UpperArm");
            joint(p+"UpperArm",s*.103f,.768f,.038f,p+"Forearm");
            joint(p+"Forearm",s*.238f,.753f,.051f,p+"Hand");
            joint(p+"Hand",s*.374f,.735f,.037f,null);
            joint(p+"Finger1",s*.455f,.712f,.038f,null);
            joint(p+"Thigh",s*.055f,.505f,.011f,p+"Calf");
            joint(p+"Calf",s*.083f,.270f,.023f,p+"Foot");
            joint(p+"Foot",s*.106f,.066f,.051f,null);
        }
    }
    private static void joint(String key,float x,float y,float z,String to){
        bind.put("Bip01_"+key,new Vector3f(x,y,z));
        if(to!=null)next.put("Bip01_"+key,"Bip01_"+to);
    }
    final Pack pack;
    final Animation fx;
    final boolean[] running;
    final Matrix4f[] pose;
    final Humanoid humanoid;
    final Hands hands;
    int equipment;
    boolean furniture;
    MotionPlayer motion;
    Effects effects;
    final PoseLayer layer;
    final boolean[] head;
    final int[] frontZone,backZone;
    final float spineZ;
    Blood blood;
    final Vector3f[] pos,prev;
    final int[] driver,copy;
    final int headId;
    final Map<String,Integer> indices;
    private final Matrix4f scratch=new Matrix4f();
    private final Vector3f a=new Vector3f(),b=new Vector3f(),c=new Vector3f(),d=new Vector3f(),
        e=new Vector3f(),g=new Vector3f(),h=new Vector3f(),normal=new Vector3f(),aim=new Vector3f();
    private final Quaternionf rotation=new Quaternionf();
    private long last;
    private final Matrix4f[] drive,lastDrive;
    private final Matrix4f from=new Matrix4f(),to=new Matrix4f(),previousModel=new Matrix4f();
    private final Matrix4f stepModel=new Matrix4f(),movement=new Matrix4f(),identity=new Matrix4f();
    private final Matrix4f simulatedModel=new Matrix4f();
    private final Vector3f[] tickPos,tickSpeed,tickRoot;
    private double carry;
    private static final double TICK=1.0/120.0;
    private final Vector3f axis=new Vector3f(),right=new Vector3f(),forward=new Vector3f(),temp=new Vector3f();
    private final Vector3f incoming=new Vector3f(),target=new Vector3f(),down=new Vector3f();
    private final Vector3f[] lastRoot;
    private final Vector3f[] baseDirection;
    private double lastX,lastY,lastZ;

    Rig(Pack p,Map<String,Integer> map) {
        this(p,map,p.fx==null?null:new Animation(p,true));
    }
    Rig(Pack p,Map<String,Integer> map,Animation animation) {
        fx=animation;
        running=new boolean[p.nodes.length];
        pack=p; indices=map;
        int n=p.nodes.length;
        pose=new Matrix4f[n];
        drive=new Matrix4f[n];lastDrive=new Matrix4f[n];lastRoot=new Vector3f[n];baseDirection=new Vector3f[n];
        driver=new int[n];copy=new int[n];head=new boolean[n];
        frontZone=new int[n];backZone=new int[n];
        pos=new Vector3f[n];prev=new Vector3f[n];
        tickPos=new Vector3f[n];tickSpeed=new Vector3f[n];tickRoot=new Vector3f[n];
        Map<String,Integer> primary=new HashMap<>();
        for(int i=0;i<n;i++) if(p.nodes[i].driver().startsWith("Bip01_"))primary.putIfAbsent(p.nodes[i].driver(),i);
        headId=primary.getOrDefault("Bip01_Head",-1);
        if(headId<0 || !primary.containsKey("Bip01_Pelvis"))throw new IllegalArgumentException("Missing Head or Pelvis");
        spineZ=p.nodes[primary.getOrDefault("Bip01_Spine1",primary.get("Bip01_Pelvis"))].rest().z;
        for(int i=0;i<n;i++){
            Pack.Node node=p.nodes[i];
            String key=node.driver();
            pose[i]=new Matrix4f();
            drive[i]=new Matrix4f();lastDrive[i]=new Matrix4f();lastRoot[i]=new Vector3f();baseDirection[i]=new Vector3f();
            pos[i]=new Vector3f(); prev[i]=new Vector3f();
            if(p.links[i]!=null){tickPos[i]=new Vector3f();tickSpeed[i]=new Vector3f();tickRoot[i]=new Vector3f();}
            driver[i]=-1; copy[i]=node.parent();
            if(key.startsWith("@"))copy[i]=Integer.parseInt(key.substring(1));
            else if(!key.isEmpty()){
                Integer id=map.get(key);
                if(id==null || !bind.containsKey(key))throw new IllegalArgumentException("Unknown bone "+key);
                if(primary.get(key)!=i)copy[i]=primary.get(key);
                else {
                    driver[i]=id;
                }
            }
            // A merged bone can follow a different driver while still living
            // under the avatar's head in the original transform hierarchy.
            head[i]=i==headId || (node.parent()>=0 && head[node.parent()]) || (copy[i]>=0 && head[copy[i]]);
            frontZone[i]=Blood.region(key,copy[i]>=0?frontZone[copy[i]]:-1);
            backZone[i]=Blood.rear(frontZone[i]);
        }
        var pivots=map instanceof BodyBinding b?b.pivots:bind;
        hands=new Hands(p,primary,pivots,p.motions==null?null:p.motions.fingers);
        layer=p.motions==null?null:new PoseLayer(p);
        humanoid=new Humanoid(p,primary,driver,copy,pivots,hands,map);
    }

    void update(FloatBuffer palette,long now){ update(palette,now,identity,0,0,0); }

    void update(FloatBuffer palette,long now,Matrix4f model,double ox,double oy,double oz){
        update(palette,now,model,ox,oy,oz,null);
    }
    void update(FloatBuffer palette,long now,Matrix4f model,double ox,double oy,double oz,Main.GripFrame grip){
        double seconds=(now-last)*1e-9;
        boolean reset=last==0 || seconds>.18f || seconds<0;
        last=now;
        humanoid.solve(palette,drive,furniture && (motion==null || motion.action==0));
        humanoid.alignHeld(palette,equipment,grip);
        hands.update(equipment,now,humanoid.assist());
        if(layer!=null && motion!=null)layer.apply(this,drive,now);
        boolean ownsArms=motion!=null && (motion.action!=0 || motion.useBase() && motion.slot==MotionSet.PRONE);
        humanoid.grips(drive,ownsArms?equipment&~(Hands.SHARED|Hands.PISTOL):equipment);
        // Express the previous frame in the current floating origin, before aligning the camera.
        from.set(previousModel).translateLocal((float)(lastX-ox),(float)(lastY-oy),(float)(lastZ-oz));
        to.set(model);
        if(from.getTranslation(a).distance(to.getTranslation(b))>1.4f ||
            Math.abs(to.determinant3x3())<.00001f || from.determinant3x3()*to.determinant3x3()<0)reset=true;
        if(reset){
            from.set(to); simulatedModel.set(to); carry=0; seconds=0;
        }else{
            simulatedModel.translateLocal((float)(lastX-ox),(float)(lastY-oy),(float)(lastZ-oz));
            for(int i=0;i<pose.length;i++)if(pack.links[i]!=null){
                pos[i].set(tickPos[i]);prev[i].set(tickSpeed[i]);lastRoot[i].set(tickRoot[i]);
            }
        }
        double backlog=carry;
        int ticks=(int)Math.floor((backlog+seconds+1e-8)/TICK);
        carry=backlog+seconds-ticks*TICK;
        if(Math.abs(carry)<1e-8)carry=0;
        // A fractional step only contributes to this display frame. Never integrate it twice.
        int steps=reset?1:Math.max(1,ticks+(carry>0?1:0));
        for(int step=1;step<=steps;step++){
            boolean save=reset || step<=ticks;
            float dt=reset?0:(float)(save?TICK:carry);
            float t=step==steps?1:(float)Math.min(1,(step*TICK-backlog)/Math.max(1e-9,seconds));
            if(t>=1)stepModel.set(to);
            else from.lerp(to,t,stepModel);
            if(Math.abs(stepModel.determinant3x3())<.0001f){
                reset=true; movement.identity(); down.set(0,-1,0);
            }else{
                stepModel.invert(movement);
                movement.transformDirection(down.set(0,-1,0)).normalize();
                movement.mul(simulatedModel);
            }
            for(int i=0;i<pose.length;i++){
                if(driver[i]>=0){
                    if(reset || step==steps)pose[i].set(drive[i]);
                    else lastDrive[i].lerp(drive[i],t,pose[i]);
                }else inherit(i);
                if(pack.links[i]!=null){
                    pack.links[i].tip().sub(pack.nodes[i].rest(),baseDirection[i]);
                    pose[i].transformDirection(baseDirection[i]).normalize();
                }
            }
            for(int i=0;i<pose.length;i++){
                if(driver[i]<0)inherit(i);
                if(pack.links[i]!=null){
                    boolean on=fx==null || fx.springs[i];
                    if(on)solve(i,reset || !running[i],dt);
                    else {
                        pose[i].transformPosition(pack.links[i].tip(),pos[i]);
                        prev[i].zero();
                    }
                    if(save)running[i]=on;
                }
            }
            if(save){
                simulatedModel.set(stepModel);
                for(int i=0;i<pose.length;i++)if(pack.links[i]!=null){
                    tickPos[i].set(pos[i]);tickSpeed[i].set(prev[i]);tickRoot[i].set(lastRoot[i]);
                }
            }
        }
        previousModel.set(to);
        for(int i=0;i<pose.length;i++)if(driver[i]>=0)lastDrive[i].set(drive[i]);
        lastX=ox;lastY=oy;lastZ=oz;
    }
    void inherit(int i){
        if(copy[i]>=0)pose[i].set(pose[copy[i]]);
        else pose[i].identity();
        if(hands.digits[i]!=null)pose[i].mul(hands.digits[i].local);
        else if(layer!=null && layer.extra[i]!=null)pose[i].mul(layer.extra[i]);
        if(fx!=null && fx.transform[i]!=null)pose[i].mul(fx.transform[i]);
    }
    Vector3f eye(Vector3f dst){return pose[headId].transformPosition(pack.eye,dst);}
    boolean headMesh(int mesh){
        return pack.fx!=null && head[pack.fx.meshes[mesh].node];
    }

    private void solve(int i,boolean reset,float dt){
        Pack.Link l=pack.links[i];
        Matrix4f m=pose[i];
        m.transformPosition(pack.nodes[i].rest(),a);
        m.transformPosition(l.tip(),b);
        float length=a.distance(b);
        if(length<1e-7f)return;
        b.sub(a,aim).normalize();
        Vector3f x=pos[i],velocity=prev[i];
        float imm=clamp(l.immobile(),0,1);
        if(reset || !x.isFinite() || x.distance(a)>Math.max(.55f,7*length)){
            x.set(b);velocity.zero();lastRoot[i].set(a);
        }else if(dt>0){
            movement.transformPosition(x,incoming);
            if(l.immobileType()==0){
                a.sub(lastRoot[i],temp).add(x);
                incoming.lerp(temp,imm);
            }else incoming.lerp(x,imm);
            movement.transformDirection(velocity,temp);
            velocity.lerp(temp,1-imm);
            float pull=clamp(l.pull(),0,1),spring=clamp(l.spring(),0,1);
            float stiff=l.integration()==1?clamp(l.stiffness(),0,1):0;
            float frequency=16f+46*pull+22*stiff;
            float damping=1.72f-1.08f*spring;
            float gravity=clamp(l.gravity(),-1,1);
            float fade=1-clamp(l.falloff(),0,1)*Math.abs(down.dot(aim));
            target.set(aim).lerp(baseDirection[i],.30f+.25f*stiff).fma(gravity*fade,down);
            if(target.lengthSquared()<1e-10f)target.set(aim);
            target.normalize(length).add(a);
            float omega2=frequency*frequency;
            target.sub(incoming,c);
            velocity.fma(dt*omega2,c).mul(1/(1+2*frequency*damping*dt+omega2*dt*dt));
            x.set(incoming).fma(dt,velocity);
        }else incoming.set(x);
        lastRoot[i].set(a);
        if(l.limit()!=0){
            m.transformDirection(l.axis(),axis).normalize();
            m.transformDirection(l.right(),right);
            right.fma(-axis.dot(right),axis);
            if(right.lengthSquared()<1e-10f){
                if(Math.abs(axis.x)<.9f)right.set(1,0,0);else right.set(0,0,1);
                right.fma(-axis.dot(right),axis);
            }
            right.normalize();
            right.cross(axis,forward).normalize();
        }
        // Contact correction separates geometry. Feeding its full displacement
        // back as velocity can launch a chain between adjacent colliders.
        target.set(velocity);
        boolean contact=false;
        for(int iter=0;iter<(l.contacts().length==0?1:4);iter++){
            temp.set(x);
            for(int id:l.contacts())if(fx==null || fx.colliders[id])collide(x,l.radius(),pack.shapes[id],length);
            contact|=temp.distanceSquared(x)>1e-14f;
            x.sub(a,normal);
            if(normal.lengthSquared()<1e-12f)normal.set(aim);
            normal.normalize();
            constrain(l);
            // Bound accumulated bending when several links are compressed by one moving capsule.
            if(l.limit()==1){
                float arc=(float)Math.toRadians(clamp(l.angle()+7f,12,110));
                float bias=normal.dot(baseDirection[i]);
                if(bias<Math.cos(arc)){
                    normal.fma(-bias,baseDirection[i]);
                    if(normal.lengthSquared()<1e-10f)normal.set(baseDirection[i]);
                    else normal.normalize((float)Math.sin(arc)).fma((float)Math.cos(arc),baseDirection[i]);
                }
            }
            x.set(a).fma(length,normal);
        }
        if(!reset && dt>0){
            x.sub(incoming,velocity).div(dt);
            if(contact)velocity.lerp(target,.75f);
            velocity.fma(-normal.dot(velocity),normal);
            float limit=Math.max(.12f,length*10);
            if(velocity.lengthSquared()>limit*limit)velocity.normalize(limit);
        }else if(reset)velocity.zero();
        rotation.rotationTo(aim,normal);
        scratch.translation(a).rotate(rotation).translate(-a.x,-a.y,-a.z);
        m.mulLocal(scratch);
    }

    private void constrain(Pack.Link l){
        if(l.limit()==0)return;
        float limit=(float)Math.toRadians(clamp(l.angle(),0,180));
        float dot=clamp(normal.dot(axis),-1,1);
        if(l.limit()==1){
            if(dot<(float)Math.cos(limit)){
                normal.fma(-dot,axis);
                if(normal.lengthSquared()<1e-10f)normal.set(axis);
                else normal.normalize((float)Math.sin(limit)).fma((float)Math.cos(limit),axis);
            }
            return;
        }
        float pitch=clamp((float)Math.atan2(forward.dot(normal),dot),-limit,limit);
        float sideways=0;
        if(l.limit()==3){
            float sideLimit=(float)Math.toRadians(clamp(l.angleZ(),0,90));
            sideways=clamp((float)Math.asin(clamp(right.dot(normal),-1,1)),-sideLimit,sideLimit);
        }
        normal.set(axis).mul((float)Math.cos(pitch)).fma((float)Math.sin(pitch),forward)
            .mul((float)Math.cos(sideways)).fma((float)Math.sin(sideways),right).normalize();
    }

    private void collide(Vector3f point,float radius,Pack.Shape shape,float length){
        Matrix4f m=pose[shape.bone()];
        m.transformPosition(shape.start(),d);
        m.transformPosition(shape.end(),e).sub(d);
        if(shape.kind()==2){
            if(e.lengthSquared()<1e-10f)return;
            e.normalize();
            if(shape.inside())e.negate();
            float distance=point.sub(d,g).dot(e);
            if(distance<radius)point.fma(radius-distance,e);
            return;
        }
        float u=clamp(point.sub(d,g).dot(e)/Math.max(1e-12f,e.lengthSquared()),0,1);
        d.fma(u,e);
        if(shape.inside()){
            inside(point,a,d,length,Math.max(0,shape.radius()-radius),g,h);
            return;
        }
        float r=shape.radius()+radius;
        float distance=point.sub(d,h).length();
        if(distance<r){
            if(distance<1e-8f)h.set(0,1,0);
            float push=clamp(r-distance,-length*.02f,length*.02f);
            point.fma(push,h.normalize());
        }
    }
    // An inside collider can be a moving joint target. Intersect its sphere
    // with the fixed-length tip sphere instead of capping the pull per tick.
    static void inside(Vector3f point,Vector3f root,Vector3f center,float length,float radius,
                       Vector3f direction,Vector3f radial){
        float distance=center.sub(root,direction).length();
        if(distance<1e-7f || radius>=distance+length)return;
        direction.div(distance);
        if(radius<=Math.abs(distance-length)){
            // Unreachable target. The closest possible endpoint lies on the axis.
            point.set(root).fma(length,direction);
            return;
        }
        point.sub(root,radial);
        if(radial.lengthSquared()<1e-14f)radial.set(direction);
        radial.normalize();
        float along=radial.dot(direction);
        float bound=clamp((length*length+distance*distance-radius*radius)/(2*length*distance),-1,1);
        if(along>=bound)return;
        radial.fma(-along,direction);
        if(radial.lengthSquared()<1e-12f){
            if(Math.abs(direction.x)<.9f)radial.set(1,0,0);else radial.set(0,1,0);
            radial.fma(-radial.dot(direction),direction);
        }
        point.set(root).fma(length*bound,direction).add(radial.normalize(length*(float)Math.sqrt(1-bound*bound)));
    }
    private static float clamp(float x,float lo,float hi){return Math.max(lo,Math.min(hi,x));}
}
