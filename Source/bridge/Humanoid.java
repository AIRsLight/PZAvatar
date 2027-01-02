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
    private final int[] thighs=new int[2],knees=new int[2];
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
    private final int[] upper=new int[2],elbow=new int[2];
    private final int prop;
    private final Matrix4f propBind;
    private final float singleGrip;
    private float supportWeight,transfer;
    private final Vector3f blade=new Vector3f(),stock=new Vector3f(),radial=new Vector3f();
    private final Vector3f a=new Vector3f(),b=new Vector3f(),c=new Vector3f(),axis=new Vector3f(),
        pole=new Vector3f(),destination=new Vector3f(),joint=new Vector3f(),goal=new Vector3f();

    Humanoid(Pack p,Map<String,Integer> primary,int[] driver,int[] copy,Map<String,Vector3f> pivots,Hands fingers,Map<String,Integer> ids){
        pack=p;
        this.fingers=fingers;
        prop=ids.getOrDefault("Bip01_Prop1",-1);
        propBind=ids instanceof BodyBinding b?b.propBind:new Matrix4f();
        singleGrip=Math.min(.022f,.35f*fingers.stock[1].distance(pivots.get("Bip01_R_Hand")));
        pelvis=primary.get("Bip01_Pelvis");
        int left=primary.getOrDefault("Bip01_L_Thigh",-1),right=primary.getOrDefault("Bip01_R_Thigh",-1);
        if(left>=0 && right>=0)center.set(p.nodes[left].rest()).lerp(p.nodes[right].rest(),.5f);
        else center.set(p.nodes[pelvis].rest());
        for(int s=0;s<2;s++){
            String prefix=s==0?"Bip01_L_":"Bip01_R_";
            upper[s]=primary.getOrDefault(prefix+"UpperArm",-1);
            elbow[s]=primary.getOrDefault(prefix+"Forearm",-1);
            hands[s]=primary.getOrDefault(prefix+"Hand",-1);
            thighs[s]=primary.getOrDefault(prefix+"Thigh",-1);
            knees[s]=primary.getOrDefault(prefix+"Calf",-1);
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

    void solve(FloatBuffer palette,Matrix4f[] drive,boolean furniture){
        FloatBuffer read=palette.duplicate();
        float contact=Float.POSITIVE_INFINITY,actual=Float.POSITIVE_INFINITY;
        float hipY=0,restY=0;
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
            if(furniture && (id==thighs[0] || id==thighs[1])){
                hipY+=input.transformPosition(j.bind,point).y*.5f;
                restY+=j.bind.y*.5f;
            }
        }
        // Match the lower ankle's vertical travel with a single translation, including during a stride.
        float lift=contact-actual;
        if(Float.isFinite(lift) && Math.abs(lift)<.18f)
            for(Joint j:order)drive[j.node].translateLocal(0,lift,0);
        if(furniture && restY>0 && thighs[0]>=0 && thighs[1]>=0)
            sit(drive,hipY,release(1-hipY/restY,.12f,.34f));
    }

    // While seated the chair supports the hips. Keep each foot on its original
    // target by bending the knee, without stretching either leg segment.
    private void sit(Matrix4f[] drive,float height,float weight){
        if(weight<=0)return;
        float dy=(height-drive[pelvis].transformPosition(center,point).y)*weight;
        if(!Float.isFinite(dy) || Math.abs(dy)>.18f || Math.abs(dy)<1e-6f)return;
        for(Joint j:order)drive[j.node].translateLocal(0,dy,0);
        for(int side=0;side<2;side++)if(knees[side]>=0 && feet[side]>=0){
            goal.set(0,-dy,0);
            reach(drive,thighs[side],knees[side],feet[side]);
        }
    }

    float assist(){return supportWeight;}
    void alignHeld(FloatBuffer palette,int equipment,Main.GripFrame grip){
        supportWeight=1;
        transfer=0;
        if((equipment&Hands.PISTOL)!=0){
            // The secondary slot is empty even in a two-handed pistol stance.
            // Follow the actual approach/release in the source animation.
            if(grip!=null && grip.support()!=null){
                grip.support().transformPosition(fingers.stock[0],point);
                stockHand[1].transformPosition(point,originalGrip[0]);
            }
            supportWeight=1-release(originalGrip[1].distance(originalGrip[0]),.055f,.123f);
            return;
        }
        if((equipment&Hands.SHAFT)==0 || hands[1]<0 || prop<0 || (long)(prop+1)*16>palette.limit())return;
        if(grip!=null && grip.prop()!=null)stockHand[1].mul(grip.prop(),input).mul(propBind);
        else input.setTransposed(palette.duplicate().position(16*prop)).mul(propBind);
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
        float direction=Math.abs(point.z);
        originalGrip[1].sub(stock,radial);
        float primary=blade.dot(radial);
        if(Math.abs(primary)>.48f)return;
        float angle=1-release(direction,.48f,.72f);
        float distance=radial.fma(-primary,blade).length();
        float contact=(1-release(distance,.04f,.105f))*(1-angle*release(distance,.02f,.05f));
        originalGrip[1].fma(-contact,radial);
        if(hands[0]<0)return;
        if(grip!=null && grip.support()!=null){
            grip.support().transformPosition(fingers.stock[0],point);
            stockHand[1].transformPosition(point);
        }else point.set(originalGrip[0]);
        point.sub(stock,radial);
        float off=blade.dot(radial);
        // The idle-to-aim motion slides the support hand down the handle in
        // an arc. Keep contact within that arc while the other hand is firm.
        float near=contact*(1-release(Math.abs(off-primary),.17f,.28f));
        supportWeight=1-release(radial.fma(-off,blade).length(),.055f+.07f*near,.125f+.07f*near);
        transfer=(1-contact)*supportWeight;
        float spacing=.64f*(fingers.width[0]+fingers.width[1]);
        // PZ overlaps the fists in some aim clips. Keep the support hand toward
        // the head of the tool and fade back to the native pose on release.
        off+=contact*Math.max(0,primary+spacing-off);
        originalGrip[0].set(stock).fma(off,blade);
    }
    private static float release(float v,float lo,float hi){
        float t=Math.max(0,Math.min(1,(v-lo)/(hi-lo)));
        return t*t*(3-2*t);
    }
    void grips(Matrix4f[] drive,int equipment){
        for(int i=1;i>=0;i--){
            int hand=hands[i];
            if(hand<0)continue;
            if(i==0 && (equipment&(Hands.SHARED|Hands.PISTOL))!=0 && hands[1]>=0 && upper[0]>=0 && elbow[0]>=0 && supportWeight>0)
                support(drive,(equipment&Hands.PISTOL)!=0);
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
    private void support(Matrix4f[] drive,boolean pistol){
        drive[hands[0]].transformPosition(fingers.palm[0],point);
        item[1].transformPosition(originalGrip[0],goal);
        if(pistol && upper[1]>=0){
            // Keep the supporting palm on its own side of the weapon. The
            // shoulders supply the side axis even during a steep camera pitch.
            drive[upper[0]].transformPosition(pack.nodes[upper[0]].rest(),a);
            drive[upper[1]].transformPosition(pack.nodes[upper[1]].rest(),b);
            float width=a.distance(b);
            if(width>.002f){
                a.sub(b,axis).div(width);
                drive[hands[1]].transformPosition(fingers.palm[1],c);
                float gap=Math.min(.17f*width,.34f*(fingers.width[0]+fingers.width[1]));
                goal.sub(c).fma(-axis.dot(goal),axis);
                if(goal.lengthSquared()>gap*gap*.36f)goal.normalize(.6f*gap);
                goal.add(c).fma(gap,axis);
            }
        }
        goal.sub(point);
        // In a follow-through the right hand can actually let go. Move the
        // tool with the remaining hand instead of reaching past the elbow.
        if(transfer>0){
            item[1].translateLocal(-transfer*goal.x,-transfer*goal.y,-transfer*goal.z);
            gripDelta[1].fma(-transfer,goal);
        }
        if(transfer>=supportWeight)return;
        goal.mul(supportWeight-transfer);
        if(!reach(drive,0))return;
        // If the support wrist cannot reach the target, bring the primary
        // wrist and the entire item back by the remaining distance.
        destination.sub(goal,goal);
        if(goal.lengthSquared()<1e-12f || upper[1]<0 || elbow[1]<0 || !reach(drive,1))return;
        item[1].translateLocal(delta.x,delta.y,delta.z);
        gripDelta[1].add(delta);
        wristDelta[1].add(delta);
    }
    private boolean reach(Matrix4f[] drive,int side){
        return reach(drive,upper[side],elbow[side],hands[side]);
    }
    private boolean reach(Matrix4f[] drive,int root,int mid,int tip){
        drive[root].transformPosition(pack.nodes[root].rest(),a);
        drive[mid].transformPosition(pack.nodes[mid].rest(),b);
        drive[tip].transformPosition(pack.nodes[tip].rest(),c);
        float u=a.distance(b),v=b.distance(c);
        if(Math.min(u,v)<.002f)return false;
        goal.add(c);
        goal.sub(a,axis);
        float reach=axis.length();
        if(!Float.isFinite(reach) || reach<.001f)return false;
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
        redirect(drive[root],a,b,a,joint);
        redirect(drive[mid],b,c,joint,destination);
        destination.sub(c,delta);
        drive[tip].translateLocal(delta.x,delta.y,delta.z);
        return true;
    }
    private void redirect(Matrix4f m,Vector3f from,Vector3f to,Vector3f start,Vector3f end){
        turn.rotationTo(to.sub(from,axis).normalize(),end.sub(start,pole).normalize());
        input.translation(start).rotate(turn).translate(-from.x,-from.y,-from.z);
        m.mulLocal(input);
    }
}
