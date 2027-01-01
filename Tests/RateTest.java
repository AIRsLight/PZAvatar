package bridge;

import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.*;
import org.lwjgl.BufferUtils;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class RateTest {
    static Pack pack;
    static Map<String,Integer> ids=new TreeMap<>();
    static Vector3f[][] run(int fps,boolean rebase){
        var rig=new Rig(pack,ids);
        var samples=new Vector3f[25][pack.nodes.length];
        var m=new Matrix4f();
        var place=new Matrix4f();
        FloatBuffer data=BufferUtils.createFloatBuffer(16*ids.size());
        Vector3f anchor=Rig.bind.get("Bip01_Head");
        for(int i=0;i<=fps*4;i++){
            float seconds=(float)i/fps;
            float t=(float)Math.PI*seconds;
            float x=.15f*(float)Math.cos(t);
            float z=.07f*(float)Math.sin(1.5*t);
            float angle=.24f*(float)Math.sin(t);
            for(var entry:ids.entrySet()){
                m.identity();
                if(entry.getKey().endsWith("Head"))m.translate(anchor).rotateY(angle).translate(-anchor.x,-anchor.y,-anchor.z);
                m.transpose().get(entry.getValue()*16,data);
            }
            float origin=rebase && seconds>2?.25f:0;
            place.translation(x-origin,0,z).rotateY(.18f*(float)Math.sin(t));
            rig.update(data,1000000000L+Math.round(i*1e9/fps),place,origin,0,0);
            for(int n=0;n<pack.nodes.length;n++){
                if(!rig.pose[n].isFinite())throw new AssertionError("nonfinite pose");
                if(i*6%fps==0 && pack.links[n]!=null)samples[i*6/fps][n]=new Vector3f(rig.pos[n]);
            }
        }
        return samples;
    }
    public static void main(String[] args)throws Exception{
        pack=Pack.load(Path.of(args[0]));
        Rig.bind.keySet().stream().sorted().forEach(key->ids.put(key,ids.size()));
        var baseline=run(60,false);
        for(int fps:new int[]{30,60,120,144}){
            var candidate=run(fps,true);
            int total=0,worst=-1,at=-1;
            double sum=0,peak=0;
            for(int frame=0;frame<candidate.length;frame++)
                for(int i=0;i<pack.nodes.length;i++){
                    if(candidate[frame][i]==null)continue;
                    double error=candidate[frame][i].distance(baseline[frame][i]);
                    if(error>peak){worst=i;at=frame;}
                    sum+=error;peak=Math.max(peak,error);total++;
                }
            System.out.printf("fps %d | %d sampled tips | mean %.7f | peak %.7f model units%n",fps,total,sum/Math.max(total,1),peak);
            if(worst>=0)System.out.printf(Locale.ROOT,"  peak node %d %s t=%.4f contacts=%d%n",worst,pack.nodes[worst].name(),at/6f,pack.links[worst].contacts().length);
            if(!Double.isFinite(peak) || peak>.015 || (fps==60 && peak>.0005))throw new AssertionError("unstable positions");
        }
    }
}
