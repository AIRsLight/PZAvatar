package bridge;

import java.util.*;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import zombie.characters.IsoGameCharacter;
import zombie.characters.CharacterTimedActions.BaseAction;
import zombie.inventory.types.HandWeapon;

/** All axes and pivots are in the same bind space as the baked vertices. */
final class Hands {
    static final int LEFT=1, RIGHT=2, SHARED=4, SHAFT=8, ACTION=16, PISTOL=32;
    private static boolean named(String model){return model!=null && !model.isBlank();}
    static int equipment(IsoGameCharacter p){
        if(p==null)return 0;
        var actions=p.getCharacterActions();
        BaseAction action=null;
        if(actions!=null)synchronized(actions){
            if(!actions.isEmpty())action=actions.firstElement();
        }
        // A timed action replaces both slots, including deliberately empty hands.
        // A spoon or fork may itself be a HandWeapon in the inventory.
        boolean right=named(p.overridePrimaryHandModel),left=named(p.overrideSecondaryHandModel);
        if(action!=null && action.overrideHandModels){
            right|=action.getPrimaryHandItem()!=null || named(action.getPrimaryHandMdl());
            left|=action.getSecondaryHandItem()!=null || named(action.getSecondaryHandMdl());
            return ACTION|(right?RIGHT:0)|(left?LEFT:0);
        }
        boolean hidden=p.isHideWeaponModel() || p.forceNullOverride;
        boolean hideR=hidden || p.isHideEquippedHandR(),hideL=hidden || p.isHideEquippedHandL();
        var main=hideR?null:p.getPrimaryHandItem();
        var off=hideL?null:p.getSecondaryHandItem();
        boolean shared=main!=null && main==off;
        if(right || left || p.forceNullOverride){
            // A partial model override must not recreate the other half of a shared prop.
            return ACTION|(right || !shared && main!=null?RIGHT:0)|(left || !shared && off!=null?LEFT:0);
        }
        int type=0;
        if(main instanceof HandWeapon w){
            if(!w.isRanged())type=SHAFT;
            else if(off==null && p.secondaryHandModel==null && !hideL && p.isAiming())type=PISTOL;
        }
        return (main!=null || !hideR && p.primaryHandModel!=null?RIGHT:0) |
            (off!=null || !hideL && p.secondaryHandModel!=null?LEFT:0) |
            (shared?SHARED:0) | type;
    }
    static final class Digit {
        final int node,side;
        final Vector3f pivot;
        final Quaternionf open,closed;
        final Matrix4f local=new Matrix4f();
        Digit(int node,int side,Vector3f pivot,Quaternionf open,Quaternionf closed){
            this.node=node;this.side=side;this.pivot=pivot;this.open=open;this.closed=closed;
        }
    }
    final Digit[] digits;
    final int[] wrist=new int[2];
    final int[][] ids={new int[15],new int[15]};
    final Vector3f[] palm={new Vector3f(),new Vector3f()},inward={new Vector3f(),new Vector3f()};
    final Vector3f[] stock={new Vector3f(),new Vector3f()};
    final float[] weight={-1,-1};
    final float[] width={.032f,.032f};
    private final Pack p;
    private final Quaternionf q=new Quaternionf();
    private long last;
    private final List<Digit> joints=new ArrayList<>(30);

    Hands(Pack p,Map<String,Integer> primary,Map<String,Vector3f> bind,int[] mapped){
        this.p=p;
        digits=new Digit[p.nodes.length];
        for(int s=0;s<2;s++){
            Arrays.fill(ids[s],-1);
            String prefix=s==0?"Bip01_L_":"Bip01_R_";
            int hand=wrist[s]=primary.getOrDefault(prefix+"Hand",-1);
            if(hand<0)continue;
            // The PZ four-finger pivot is at the outside of the fist.
            Vector3f origin=bind.get(prefix+"Hand");
            Vector3f toFinger=new Vector3f(bind.get(prefix+"Finger1")).sub(origin);
            stock[s].set(origin).fma(.78f,toFinger).add(0,-.024f,.004f);
            if(mapped!=null)System.arraycopy(mapped,15*s,ids[s],0,15);
            identify(hand,ids[s]);
            fit(s,hand);
        }
    }

    private static int finger(String name){
        String n=name.toLowerCase(Locale.ROOT);
        if(n.contains("thumb")||n.contains("親指"))return 0;
        if(n.contains("index")||n.contains("pointer")||n.contains("人差"))return 1;
        if(n.contains("middle")||n.contains("中指"))return 2;
        if(n.contains("ring")||n.contains("薬指"))return 3;
        if(n.contains("little")||n.contains("pinky")||n.contains("pinkie")||n.contains("小指"))return 4;
        return -1;
    }
    private boolean near(int id,int parent,float limit){
        if(id<=parent || id>=p.nodes.length || parent<0 || p.links[id]!=null ||
            !p.nodes[id].driver().isEmpty() || p.nodes[id].rest().distance(p.nodes[parent].rest())>limit)return false;
        for(int j=p.nodes[id].parent(),d=0;j>=0 && d<5;j=p.nodes[j].parent(),d++){
            if(j==parent)return true;
            if(!p.nodes[j].driver().isEmpty())break;
        }
        return false;
    }
    private void identify(int hand,int[] chain){
        for(int f=0;f<5;f++){
            int parent=hand;
            for(int k=0;k<3;k++){
                int index=f*3+k;
                float limit=k==0?.115f:.060f;
                int best=chain[index];
                if(!near(best,parent,limit)){
                    best=-1;
                    int score=0;
                    for(int id=parent+1;id<p.nodes.length;id++){
                        var n=p.nodes[id];
                        if(n.parent()!=parent || finger(n.name())!=f || !near(id,parent,limit))continue;
                        String label=n.name().toLowerCase(Locale.ROOT);
                        int quality=label.contains(k==0?"proximal":k==1?"intermediate":"distal")?3:1;
                        if(label.contains("end")||label.contains("twist")||label.contains("collider"))continue;
                        if(quality>score){score=quality;best=id;}
                    }
                }
                chain[index]=best;
                if(best<0){Arrays.fill(chain,index,(f+1)*3,-1);break;}
                parent=best;
            }
        }
    }
    private Vector3f pos(int i){return p.nodes[i].rest();}
    private void fit(int s,int hand){
        int[] chain=ids[s];
        Vector3f origin=pos(hand);
        Vector3f center=new Vector3f();
        int count=0,first=-1,last=-1;
        for(int i=3;i<15;i+=3)if(chain[i]>=0){
            if(first<0)first=chain[i];
            last=chain[i];
            center.add(pos(last));count++;
        }
        var normal=inward[s].set(0,-1,0);
        palm[s].set(origin);
        if(count<2)return;
        center.div(count);
        var forward=new Vector3f(center).sub(origin);
        float length=forward.length();
        if(length<.009f || length>.105f)return;
        forward.normalize();
        var across=new Vector3f(pos(last)).sub(pos(first));
        across.fma(-across.dot(forward),forward);
        if(across.lengthSquared()<1e-6f)return;
        width[s]=Math.min(.065f,Math.max(.018f,across.length()*1.32f));
        across.normalize();
        forward.cross(across,normal).mul(s==0?1:-1).normalize();
        // A cylinder is centred just inside the flexed knuckles, along the finger row.
        palm[s].fma(.88f*length,forward).fma(Math.min(.021f,.45f*length),normal);
        var axis=new Vector3f(forward).cross(normal).normalize();
        for(int i=0;i<15;i++){
            int id=chain[i];
            if(id<0)continue;
            int f=i/3,k=i%3;
            Quaternionf loose=new Quaternionf(),firm=new Quaternionf();
            if(f==0){
                if(k==0 && chain[1]>=0){
                    var direction=new Vector3f(pos(chain[1])).sub(pos(id));
                    if(direction.lengthSquared()<1e-9f)continue;
                    direction.normalize();
                    var target=new Vector3f(forward).mul(.81f).fma(.61f,normal).fma(-.19f,across).normalize();
                    firm.rotationTo(direction,target);
                    loose.slerp(firm,.24f);
                }else{
                    Vector3f bend=new Vector3f(forward).cross(across).normalize();
                    loose.rotationAxis(rad(7),bend);
                    firm.rotationAxis(rad(k==1?38:36),bend);
                }
            }else{
                float open=k==0?7+f*2.5f:k==1?12+f*3:5+f*1.5f;
                float fit=Math.max(0,Math.min(1,(length-.03f)/.023f));
                float closed=k==0?35+12*fit+f*1.7f:k==1?58+11*fit+f*1.8f:39+5*fit+f;
                loose.rotationAxis(rad(open),axis);
                firm.rotationAxis(rad(closed),axis);
            }
            digits[id]=new Digit(id,s,pos(id),loose,firm);
            joints.add(digits[id]);
        }
    }
    private static float rad(float deg){return deg*((float)Math.PI/180);}
    void update(int equipment,long now,float assist){
        float dt=(now-last)*1e-9f;
        float alpha=last==0 || dt<0 || dt>.25f?1:1-(float)Math.exp(-dt*28);
        last=now;
        for(int s=0;s<2;s++){
            float target=(equipment&(1<<s))==0?0:1;
            if(s==0 && (equipment&PISTOL)!=0)target=.78f*assist;
            weight[s]=weight[s]<0?target:weight[s]+(target-weight[s])*alpha;
        }
        for(Digit d:joints){
            d.open.slerp(d.closed,weight[d.side],q);
            d.local.rotationAround(q,d.pivot.x,d.pivot.y,d.pivot.z);
        }
    }
}
