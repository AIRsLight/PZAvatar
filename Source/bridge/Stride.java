package bridge;

import static bridge.MotionSet.*;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Last resort when neither the Avatar nor the game supplies moving legs. */
final class Stride {
    private final Vector3f[] rest=new Vector3f[BODY];
    private final Vector3f hip=new Vector3f(),knee=new Vector3f(),foot=new Vector3f();
    private final Vector3f axis=new Vector3f(),pole=new Vector3f(),src=new Vector3f(),dst=new Vector3f();
    private final float length;
    Stride(Pack pack,MotionSet set){
        for(int i=0;i<BODY;i++)if(set.map[i]>=0)rest[i]=pack.nodes[set.map[i]].rest();
        length=.5f*(rest[14].distance(rest[15])+rest[15].distance(rest[16])+
                     rest[17].distance(rest[18])+rest[18].distance(rest[19]));
    }
    void animate(MotionPlayer m,Quaternionf[] q,Vector3f pelvis){
        boolean crouch=m.slot==SNEAK;
        boolean run=m.slot==RUN || m.slot==RUN_BACK || m.slot==RUN_LEFT || m.slot==RUN_RIGHT || m.slot==SPRINT;
        boolean fast=m.slot==SPRINT;
        float t=m.stride;
        float w=(float)(Math.PI*2*t);
        float sway=(float)Math.sin(w), pump=(float)Math.cos(w);
        float drop=crouch?.29f:fast?.102f:run?.087f:.064f;
        float bounce=run?.035f:.018f;
        float reach=(fast?.46f:run?.38f:crouch?.22f:.293f)*m.stepScale;
        float lift=fast?.35f:run?.26f:crouch?.094f:.116f;
        float lateral=Math.abs(m.dirX);
        float direction=m.dirZ<0?1:-1;
        float twist=direction*pump*(run?.145f:.09f);
        float lean=fast?.24f:run?.14f:crouch?.18f:.04f;
        pelvis.set(length*.034f*sway, length*(-drop-bounce*(float)Math.cos(w*2)),0);
        q[0].rotationY(twist).rotateZ(.022f*sway);
        for(int i=1;i<=5;i++){
            float bend=i>3?.33f:1;
            q[i].identity().rotateY(-twist*bend).rotateX(-lean*bend);
        }
        for(int side=0;side<2;side++){
            int s=side==0?1:-1;
            int leg=14+side*3,arm=6+side*4;
            float u=t+.5f*side;
            u-=(float)Math.floor(u);
            float contact=fast?.32f:run?.39f:.58f;
            float f=u<contact?u/contact:(u-contact)/(1-contact);
            float swing=u<contact?0:(float)Math.sin(Math.PI*f);
            float travel=u<contact?1-2*f:2*f*f*(3-2*f)-1;
            float step=length*reach*travel;
            q[0].transform(hip.set(rest[leg]).sub(rest[0])).add(rest[0]).add(pelvis);
            foot.set(rest[leg+2]);
            foot.x+=step*m.dirX*.65f+s*length*lateral*.085f;
            if(lateral>.25f){
                float middle=(rest[16].x+rest[19].x)*.5f;
                foot.x=middle+s*Math.max(.053f*length,s*(foot.x-middle));
            }
            foot.z+=step*m.dirZ;
            foot.y+=length*lift*swing*swing;
            solve(leg,q,s);
            q[leg+2].rotationX(-(run?.7f:.25f)*swing*(1.55f-f)).rotateLocalY(-.28f*m.dirX);

            float swingArm=-s*pump*(run?.53f:.36f)*direction;
            float bend=run?.86f:crouch?.25f:.03f;
            for(int j=arm;j<=arm+3;j++){
                float angle=j==arm?0:swingArm+(j>=arm+2?bend:0);
                q[j].rotateLocalX(angle).rotateLocalY(-twist);
            }
        }
    }
    private void solve(int i,Quaternionf[] q,int sign){
        float a=rest[i].distance(rest[i+1]),b=rest[i+1].distance(rest[i+2]);
        if(Math.min(a,b)<.001f)return;
        foot.sub(hip,axis);
        float d=axis.length();
        if(d<.001f)return;
        axis.div(d);
        d=Math.max(Math.abs(a-b)+.00001f,Math.min(d,a+b-.00001f));
        foot.set(hip).fma(d,axis);
        pole.set(.1f*sign,0,-1);
        pole.fma(-pole.dot(axis),axis);
        if(pole.lengthSquared()<.000001f)return;
        float reach=(a*a-b*b+d*d)/(2*d);
        knee.set(hip).fma(reach,axis).fma((float)Math.sqrt(Math.max(0,a*a-reach*reach)),pole.normalize());
        q[i].rotationTo(rest[i+1].sub(rest[i],src).normalize(),knee.sub(hip,dst).normalize());
        q[i+1].rotationTo(rest[i+2].sub(rest[i+1],src).normalize(),foot.sub(knee,dst).normalize());
    }
}
