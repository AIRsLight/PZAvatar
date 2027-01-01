package bridge;

import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Retain normalized sample times and weights for the winning controller layer. */
final class MotionBlend {
    final MotionSet set;
    final float[] weights,progress;
    final int[] active;
    int size,primary,rank;
    float total;
    MotionBlend(MotionSet set){
        this.set=set;
        int n=set==null?1:set.samples.size()+1;
        active=new int[n];weights=new float[n];progress=new float[n];
    }
    void reset(){
        for(int i=0;i<size;i++)weights[active[i]]=0;
        size=primary=rank=0;total=0;
    }
    void add(int id,float t,float weight){
        if(id<=0 || !(weight>.00001f) || !Float.isFinite(t) || !Float.isFinite(weight))return;
        if(weights[id]==0)active[size++]=id;
        if(weight>=weights[id])progress[id]=t;
        weights[id]+=weight;total+=weight;
        if(weights[id]>weights[primary])primary=id;
    }
    void take(MotionBlend layer,int priority){
        if(layer.size==0 || priority<rank || layer.total<.015f)return;
        reset();rank=priority;
        for(int i=0;i<layer.size;i++){
            int id=layer.active[i];add(id,layer.progress[id],layer.weights[id]);
        }
    }
    int sample(Quaternionf[] pose,Vector3f hips,Quaternionf[] other,Vector3f offset,Quaternionf scratch){
        float sum=0;
        for(int i=0;i<size;i++){
            int id=active[i];
            var clip=set.samples.get(id-1);
            float w=weights[id]/(sum+weights[id]);
            if(i==0)clip.sample(progress[id],pose,hips,scratch);
            else{
                clip.sample(progress[id],other,offset,scratch);
                hips.lerp(offset,w);
                for(int j=0;j<pose.length;j++)pose[j].slerp(other[j],w);
            }
            sum+=weights[id];
        }
        return primary==0?0:set.samples.get(primary-1).fingers();
    }
}
