package bridge;

import java.nio.file.Path;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;

/** Verify rigid objects attached by the MA Bone Proxy build pass. */
public final class AttachmentTest {
    static Vector3f center(Pack.Mesh mesh,Rig rig){
        var v=mesh.vertices();
        Vector3f result=new Vector3f(),point=new Vector3f(),moved=new Vector3f();
        for(int at=0;at<v.limit();at+=64){
            point.set(v.getFloat(at),v.getFloat(at+4),v.getFloat(at+8));
            for(int j=0;j<4;j++){
                int id=v.getInt(at+32+j*4);
                float w=v.getFloat(at+48+j*4);
                if(w>0)result.fma(w,rig.pose[id].transformPosition(point,moved));
            }
        }
        return result.div(v.limit()/64f);
    }
    static void test(Path file)throws Exception{
        Pack p=Pack.load(file);
        var ids=new TreeMap<String,Integer>();
        Rig.bind.keySet().stream().sorted().forEach(k->ids.put(k,ids.size()));
        var data=BufferUtils.createFloatBuffer(ids.size()*16);
        var rig=new Rig(p,ids);
        var map=new HashMap<String,Integer>();
        for(int i=0;i<p.nodes.length;i++)map.putIfAbsent(p.nodes[i].driver(),i);
        float peak=0;
        for(int i=0;i<=120;i++){
            float t=(float)(Math.PI*i/60);
            for(var entry:ids.entrySet()){
                String key=entry.getKey();
                boolean left=key.contains("_L_");
                float sign=left?1:-1;
                String prefix=left?"Bip01_L_":"Bip01_R_";
                Matrix4f m=new Matrix4f().translation(.02f*(float)Math.sin(t),0,0);
                if(key.endsWith("Arm")||key.endsWith("Forearm")||key.endsWith("Hand")){
                    m=RigMatrixTest.turn(m,Rig.bind.get(prefix+"UpperArm"),sign*1.25f*(float)Math.cos(t),0,0);
                    if(!key.endsWith("UpperArm"))m=RigMatrixTest.turn(m,Rig.bind.get(prefix+"Forearm"),0,sign*.68f*(1+(float)Math.sin(t)),0);
                    if(key.endsWith("Hand"))m=RigMatrixTest.turn(m,Rig.bind.get(key),0,.2f*(float)Math.cos(t),sign*t);
                }
                RigMatrixTest.put(ids,data,key,m);
            }
            if(rig.fx!=null)rig.fx.evaluate(1/60f);
            rig.update(data,1000000000L+i*16666667L);
            for(String side:List.of("Left","Right")){
                String label="Probe"+side+"Hand";
                var mesh=Arrays.stream(p.meshes).filter(x->x.name().equals(label) || x.name().contains("$"+label+"$")).findFirst().orElseThrow();
                int hand=map.get("Bip01_"+side.charAt(0)+"_Hand");
                Vector3f h=rig.pose[hand].transformPosition(p.nodes[hand].rest(),new Vector3f());
                peak=Math.max(peak,center(mesh,rig).distance(h));
            }
        }
        if(!(peak<.000005f))throw new AssertionError("Accessory detached "+peak);
        System.out.printf(Locale.ROOT,"PASS: %s MA left/right probes, 242 checks, peak %.9f%n",file.getFileName(),peak);
    }
    public static void main(String[] args)throws Exception{
        for(String s:args)test(Path.of(s));
    }
}
