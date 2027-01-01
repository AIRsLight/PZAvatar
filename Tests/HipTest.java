package bridge;

import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.*;
import org.joml.Vector3f;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;

public final class HipTest {
    public static void main(String[] args) throws Exception {
        var pack=Pack.load(Path.of(args[0]));
        var ids=new HashMap<String,Integer>();
        Rig.bind.keySet().forEach(k->ids.put(k,ids.size()));
        Rig rig=new Rig(pack,ids);
        int hips=-1,left=-1,right=-1;
        for(int i=0;i<pack.nodes.length;i++)switch(pack.nodes[i].driver()){
            case "Bip01_Pelvis" -> hips=i;
            case "Bip01_L_Thigh" -> left=i;
            case "Bip01_R_Thigh" -> right=i;
        }
        if(hips<0 || left<0 || right<0)throw new AssertionError("Missing hip joints");
        Vector3f center=pack.nodes[left].rest().lerp(pack.nodes[right].rest(),.5f,new Vector3f());
        float span=pack.nodes[left].rest().distance(pack.nodes[right].rest());
        FloatBuffer fb=BufferUtils.createFloatBuffer(16*ids.size());
        float max=0;
        for(int frame=0;frame<=120;frame++){
            float swing=(float)Math.sin(frame*Math.PI/60)*.54f;
            for(var entry:ids.entrySet()){
                String k=entry.getKey();
                boolean l=k.contains("_L_");
                Vector3f pivot=Rig.bind.get(l?"Bip01_L_Thigh":"Bip01_R_Thigh");
                Matrix4f m=new Matrix4f();
                if(k.endsWith("Thigh") || k.endsWith("Calf") || k.endsWith("Foot"))
                    m.translate(pivot).rotateX((l?1:-1)*swing).translate(-pivot.x,-pivot.y,-pivot.z);
                m.transpose().get(entry.getValue()*16,fb);
            }
            rig.update(fb,1000000000L+frame*16666667L);
            Vector3f axis=rig.pose[hips].transformPosition(center,new Vector3f());
            Vector3f mid=rig.pose[left].transformPosition(pack.nodes[left].rest(),new Vector3f())
                .lerp(rig.pose[right].transformPosition(pack.nodes[right].rest(),new Vector3f()),.5f);
            max=Math.max(max,axis.distance(mid));
            float width=rig.pose[left].transformPosition(pack.nodes[left].rest(),new Vector3f())
                .distance(rig.pose[right].transformPosition(pack.nodes[right].rest(),new Vector3f()));
            if(Math.abs(width-span)>.000005f)throw new AssertionError("Hip width "+width+" vs "+span);
            if(!(max<.0001f))throw new AssertionError("Pelvis drift "+max);
            if(frame==0){
                Vector3f sample=center.add(0,-.09f,-.05f,new Vector3f());
                float gap=rig.pose[hips].transformPosition(sample,new Vector3f()).y-
                    .5f*(rig.pose[left].transformPosition(sample,new Vector3f()).y+rig.pose[right].transformPosition(sample,new Vector3f()).y);
                System.out.printf(Locale.ROOT,"Hem sample vertical gap %.6f%n",gap);
                if(Math.abs(gap)>.015f)throw new AssertionError("Hem spike "+gap);
            }
        }
        System.out.println("PASS: 121 stride poses, hip center drift "+max);
    }
}
