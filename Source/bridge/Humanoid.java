package bridge;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Transfer the game's rotations through the compiled avatar's own pivots. */
final class Humanoid {
    private record Joint(int node,int parent,int palette,Vector3f rest,Vector3f bind,Quaternionf correction) {}
    private final Joint[] order;
    private final int pelvis;
    private final int[] feet=new int[2],hands=new int[2];
    private final Vector3f center=new Vector3f();
    private final Vector3f point=new Vector3f(),pivot=new Vector3f(),delta=new Vector3f();
    private final Quaternionf turn=new Quaternionf();
    private final Matrix4f input=new Matrix4f();
    private final Pack pack;
    final Vector3f[] originalWrist={new Vector3f(),new Vector3f()};
    final Vector3f[] wristDelta={new Vector3f(),new Vector3f()};
    final Vector3f[] originalGrip={new Vector3f(),new Vector3f()};
    final Vector3f[] gripDelta={new Vector3f(),new Vector3f()};
    final Matrix4f[] item={new Matrix4f(),new Matrix4f()};
    final Matrix4f[] stockHand={new Matrix4f(),new Matrix4f()};
    private final Quaternionf[] before={new Quaternionf(),new Quaternionf()};
    private final Hands fingers;
    private final int upper,elbow;
    private final int prop;
    private final Matrix4f propBind;
    private final float singleGrip;
    private final Vector3f blade=new Vector3f(),stock=new Vector3f(),radial=new Vector3f();
    private final Vector3f a=new Vector3f(),b=new Vector3f(),c=new Vector3f(),axis=new Vector3f(),
        pole=new Vector3f(),destination=new Vector3f(),joint=new Vector3f(),goal=new Vector3f();

    Humanoid(Pack p,Map<String,Integer> primary,int[] driver,int[] copy,Map<String,Vector3f> pivots,Hands fingers,Map<String,Integer> ids){
        pack=p;
        this.fingers=fingers;
        prop=ids.getOrDefault("Bip01_Prop1",-1);
        propBind=ids instanceof BodyBinding b?b.propBind:new Matrix4f();
        singleGrip=Math.min(.022f,.35f*fingers.stock[1].distance(pivots.get("Bip01_R_Hand")));
        upper=primary.getOrDefault("Bip01_L_UpperArm",-1);
        elbow=primary.getOrDefault("Bip01_L_Forearm",-1);
        pelvis=primary.get("Bip01_Pelvis");
        int left=primary.getOrDefault("Bip01_L_Thigh",-1),right=primary.getOrDefault("Bip01_R_Thigh",-1);
        if(left>=0 && right>=0)center.set(p.nodes[left].rest()).lerp(p.nodes[right].rest(),.5f);
        else center.set(p.nodes[pelvis].rest());
        for(int s=0;s<2;s++){
            String prefix=s==0?"Bip01_L_":"Bip01_R_";
            hands[s]=primary.getOrDefault(prefix+"Hand",-1);
            feet[s]=primary.getOrDefault(prefix+"Foot",-1);
        }
        var joints=new ArrayList<Joint>();
        for(int i=0;i<driver.length;i++)if(driver[i]>=0){
            int parent=copy[i];
            while(parent>=0 && driver[parent]<0)parent=copy[parent];
            var node=p.nodes[i];
            String key=node.driver();
            Vector3f bind=pivots.get(key);
            var correction=new Quaternionf();
            // Align limb directions only. Torso, collar, neck and hip spacing belong to the avatar.
            if(key.endsWith("_UpperArm")||key.endsWith("_Forearm")||key.endsWith("_Thigh")||key.endsWith("_Calf")){
                String next=Rig.next.get(key);
                Integer end=primary.get(next);
                if(end!=null){
                    Vector3f from=p.nodes[end].rest().sub(node.rest(),new Vector3f());
                    Vector3f to=pivots.get(next).sub(bind,new Vector3f());
                    if(from.lengthSquared()>1e-8f && to.lengthSquared()>1e-8f)
                        correction.rotationTo(from.normalize(),to.normalize());
                }
            }
            joints.add(new Joint(i,parent,driver[i],node.rest(),bind,correction));
        }
        order=joints.toArray(Joint[]::new);
    }

    void solve(FloatBuffer palette,Matrix4f[] drive){
        FloatBuffer read=palette.duplicate();
        float contact=Float.POSITIVE_INFINITY,actual=Float.POSITIVE_INFINITY;
        for(Joint j:order){
            int base=j.palette*16;
            if(base<0 || base+16>read.limit())throw new IllegalArgumentException("Short palette");
            input.setTransposed(read.position(base));
            if(!input.isFinite())throw new IllegalArgumentException("Invalid bone pose");
            int id=j.node;
            Matrix4f m=drive[id];
            if(id==hands[0] || id==hands[1]){
                int side=id==hands[0]?0:1;
                stockHand[side].set(input);
                input.transformPosition(j.bind,originalWrist[side]);
                input.transformPosition(fingers.palm[side].equals(pack.nodes[id].rest())?j.bind:fingers.stock[side],originalGrip[side]);
                if(Math.abs(input.determinant3x3())<1e-7f)before[side].identity();
                else input.getUnnormalizedRotation(before[side]).normalize().conjugate();
            }
            if(Math.abs(input.determinant3x3())<1e-7f){
                if(j.parent<0)m.identity();else m.set(drive[j.parent]);
                continue;
            }
            input.getUnnormalizedRotation(turn).normalize().mul(j.correction);
            if(id==pelvis || j.parent<0){
                var root=id==pelvis?center:j.rest;
                input.transformPosition(j.bind,pivot).sub(j.bind).add(root);
                m.translation(pivot).rotate(turn).translate(-root.x,-root.y,-root.z);
            }else{
                drive[j.parent].transformPosition(j.rest,pivot);
                m.translation(pivot).rotate(turn).translate(-j.rest.x,-j.rest.y,-j.rest.z);
            }
            if(!m.isFinite())throw new IllegalArgumentException("Invalid joint rotation");
            if(id==feet[0] || id==feet[1]){
                contact=Math.min(contact,input.transformPosition(j.bind,point).y-j.bind.y);
                actual=Math.min(actual,pivot.y-j.rest.y);
            }
        }
        // Match the lower ankle's vertical travel with a single translation, including during a stride.
        float lift=contact-actual;
        if(Float.isFinite(lift) && Math.abs(lift)<.18f)
            for(Joint j:order)drive[j.node].translateLocal(0,lift,0);
    }

    void alignShaft(FloatBuffer palette,int equipment){
        if((equipment&Hands.SHAFT)==0 || hands[1]<0 || prop<0 || (long)(prop+1)*16>palette.limit())return;
        input.setTransposed(palette.duplicate().position(16*prop)).mul(propBind);
        if(!input.isFinite() || Math.abs(input.determinant3x3())<1e-7f)return;
        input.getTranslation(stock);
        input.transformDirection(blade.set(0,1,0)).normalize();
        if((equipment&Hands.SHARED)==0){
            // A one-handed idle flourish rotates Prop1 independently of the
            // wrist. Keep a fixed point on the handle through the whole turn.
            if(stock.distanceSquared(originalGrip[1])<.25f)
                originalGrip[1].set(stock).fma(singleGrip,blade);
            return;
        }
        before[1].transform(blade,point);
        // In the stock hand's bind frame the shaft runs across the knuckles.
        if(Math.abs(point.z)<.72f)return;
        originalGrip[1].sub(stock,radial);
        float primary=blade.dot(radial);
        if(Math.abs(primary)>.48f || radial.fma(-primary,blade).lengthSquared()>.0016f)return;
        originalGrip[1].set(stock).fma(primary,blade);
        if(hands[0]<0)return;
        originalGrip[0].sub(stock,radial);
        float off=blade.dot(radial);
        if(radial.fma(-off,blade).lengthSquared()>.0064f)return;
        float spacing=.64f*(fingers.width[0]+fingers.width[1]);
        if(Math.abs(off-primary)<spacing)off=primary+(off<primary-.015f?-spacing:spacing);
        originalGrip[0].set(stock).fma(off,blade);
    }
    void grips(Matrix4f[] drive,int equipment){
        for(int i=1;i>=0;i--){
            int hand=hands[i];
            if(hand<0)continue;
            if(i==0 && (equipment&Hands.SHARED)!=0 && hands[1]>=0 && upper>=0 && elbow>=0)
                support(drive);
            drive[hand].transformPosition(pack.nodes[hand].rest(),delta).sub(originalWrist[i]);
            if(delta.isFinite() && delta.lengthSquared()<.25f)wristDelta[i].set(delta);
            else wristDelta[i].zero();
            var handle=drive[hand].transformPosition(fingers.palm[i],point);
            gripDelta[i].set(handle).sub(originalGrip[i]);
            drive[hand].getUnnormalizedRotation(turn).normalize().mul(before[i]);
            if(Math.abs(turn.w)>.9999999f)turn.identity();
            var source=originalGrip[i];
            item[i].translation(handle).rotate(turn).translate(-source.x,-source.y,-source.z);
            if(!item[i].isFinite() || gripDelta[i].lengthSquared()>4){
                item[i].translation(wristDelta[i]);gripDelta[i].set(wristDelta[i]);
            }
        }
    }

    // Keep the game's support-hand spacing without stretching either arm segment.
    private void support(Matrix4f[] drive){
        int hand=hands[0];
        drive[upper].transformPosition(pack.nodes[upper].rest(),a);
        drive[elbow].transformPosition(pack.nodes[elbow].rest(),b);
        drive[hand].transformPosition(pack.nodes[hand].rest(),c);
        float u=a.distance(b),v=b.distance(c);
        if(Math.min(u,v)<.002f)return;
        drive[hand].transformPosition(fingers.palm[0],point);
        item[1].transformPosition(originalGrip[0],goal);
        goal.sub(point).add(c);
        goal.sub(a,axis);
        float reach=axis.length();
        if(!Float.isFinite(reach) || reach<.001f)return;
        axis.div(reach);
        reach=Math.min(u+v-.00001f,Math.max(Math.abs(u-v)+.00001f,reach));
        destination.set(a).fma(reach,axis);
        b.sub(a,pole);
        pole.fma(-axis.dot(pole),axis);
        if(pole.lengthSquared()<1e-8f){
            pole.set(0,-1,0).fma(axis.y,axis);
            if(pole.lengthSquared()<1e-8f)pole.set(1,0,0);
        }
        float along=(u*u-v*v+reach*reach)/(2*reach);
        joint.set(a).fma(along,axis).fma((float)Math.sqrt(Math.max(0,u*u-along*along)),pole.normalize());
        redirect(drive[upper],a,b,a,joint);
        redirect(drive[elbow],b,c,joint,destination);
        destination.sub(c,delta);
        drive[hand].translateLocal(delta.x,delta.y,delta.z);
    }
    private void redirect(Matrix4f m,Vector3f from,Vector3f to,Vector3f start,Vector3f end){
        turn.rotationTo(to.sub(from,axis).normalize(),end.sub(start,pole).normalize());
        input.translation(start).rotate(turn).translate(-from.x,-from.y,-from.z);
        m.mulLocal(input);
    }
}
