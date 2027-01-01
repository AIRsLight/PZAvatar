package bridge;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import static bridge.MotionSet.*;

/** Short, original silent movements for SDK installations that contain only single-frame proxies. */
final class DefaultEmotes {
    private static final float TAU=(float)(Math.PI*2);
    private final Pack p;
    private final MotionSet set;
    private final Quaternionf[] pose=new Quaternionf[COUNT];
    private final Quaternionf temp=new Quaternionf();
    private final Vector3f hip=new Vector3f();
    DefaultEmotes(Pack pack,MotionSet motions){
        p=pack;set=motions;
        for(int j=0;j<COUNT;j++)pose[j]=new Quaternionf();
    }
    void complete(){
        if(set.base[STAND]==null)return;
        for(int i=1;i<=5;i++)if(set.emote[i]==0){
            float duration=switch(i){case 1->2.4f;case 2->1.25f;case 3->2.2f;case 4->1.6f;default->4;};
            int frames=Math.round(duration*30)+1;
            float[] data=new float[STRIDE*frames];
            for(int f=0;f<frames;f++){
                set.base[STAND].sample(0,pose,hip,temp);
                animate(i,f/(frames-1f));
                int k=f*STRIDE;
                data[k++]=hip.x;data[k++]=hip.y;data[k++]=hip.z;
                for(var q:pose){data[k++]=q.x;data[k++]=q.y;data[k++]=q.z;data[k++]=q.w;}
            }
            set.samples.add(new Clip("SDK fallback "+i,i==2 || i==4 || i==5,false,0,frames,duration,data));
            set.emote[i]=set.samples.size();
        }
    }
    private Vector3f rest(int id){return p.nodes[set.map[id]].rest();}
    private Vector3f pivot(int id){
        int parent=set.parents[id];
        if(parent<0)return new Vector3f(rest(id)).add(hip);
        return pose[parent].transform(rest(id).sub(rest(parent),new Vector3f())).add(pivot(parent));
    }
    private void clap(int side,float distance){
        int j=side==0?7:11,sign=side==0?1:-1;
        Vector3f shoulder=pivot(j);
        Vector3f first=rest(j+1).sub(rest(j),new Vector3f()),second=rest(j+2).sub(rest(j+1),new Vector3f());
        float a=first.length(),b=second.length();
        if(Math.min(a,b)<.004f)return;
        Vector3f end=new Vector3f(sign*distance,shoulder.y-.035f,shoulder.z-.69f*(a+b));
        Vector3f axis=end.sub(shoulder,new Vector3f());
        float d=Math.min(a+b-.00001f,axis.length());
        if(d<Math.abs(a-b)+.001f)return;
        axis.normalize();
        end.set(shoulder).fma(d,axis);
        Vector3f outward=new Vector3f(sign*.65f,-1,0);
        outward.fma(-axis.dot(outward),axis).normalize();
        float along=(a*a-b*b+d*d)/(2*d);
        Vector3f elbow=shoulder.fma(along,axis,new Vector3f()).fma((float)Math.sqrt(Math.max(0,a*a-along*along)),outward);
        pose[j].rotationTo(first.normalize(),elbow.sub(shoulder,new Vector3f()).normalize());
        pose[j+1].rotationTo(second.normalize(),end.sub(elbow).normalize());
        pose[j+2].rotationZ(sign*1.5707963f).rotateLocalX(-.72f).rotateLocalY(sign*3.1415926f);
    }
    private void animate(int id,float phase){
        float c=phase*TAU,up=Math.max(0,Math.min(1,Math.min(phase,1-phase)*6));
        up=up*up*(3-2*up);
        if(id==1){
            float wave=.33f*(float)Math.sin(c*3);
            pose[11].slerp(temp.rotationZ(-.13f).rotateLocalY(-.62f),up);
            pose[12].slerp(temp.rotationZ(-1.46f+wave).rotateLocalY(-.54f),up);
            pose[13].slerp(temp.rotationZ(-1.56f+1.25f*wave).rotateLocalX(.48f),up);
        }else if(id==2){
            float distance=.009f+.042f*(1+(float)Math.cos(c*2));
            clap(0,distance);clap(1,distance);
        }else if(id==3){
            for(int j=11;j<=13;j++)pose[j].slerp(temp.rotationY(-1.51f).rotateLocalX(.03f),up);
        }else if(id==4){
            for(int s=0;s<2;s++){
                int sign=s==0?1:-1;
                for(int i=7+s*4;i<10+s*4;i++)
                    pose[i].rotationZ(sign*(1.01f+.29f*(float)Math.sin(2*c))).rotateLocalY(sign*.26f);
            }
        }else{
            float sway=(float)Math.sin(2*c);
            hip.x+=.027f*sway;
            hip.y-=.012f*(1+(float)Math.cos(4*c));
            for(int j=0;j<6;j++)pose[j].rotateLocalY(.23f*sway).rotateLocalZ((j==0?.07f:-.12f)*sway);
            for(int s=0;s<2;s++){
                int sign=s==0?1:-1,arm=7+s*4,leg=14+s*3;
                float reach=.5f+.5f*sign*sway;
                pose[arm].rotationZ(sign*(-1.08f+1.34f*reach)).rotateLocalY(.27f*sign);
                for(int j=arm+1;j<=arm+2;j++)pose[j].rotationZ(sign*(-.52f+1.6f*reach)).rotateLocalY(.87f*sign);
                float lift=.32f*(1-reach);
                pose[leg].rotateLocalZ(-.12f*sway).rotateLocalX(lift);
                pose[leg+1].rotateLocalZ(-.12f*sway).rotateLocalX(-lift*.93f);
            }
        }
    }
}
