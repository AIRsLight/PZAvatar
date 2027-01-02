package bridge;

import java.nio.file.Path;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import static bridge.DisplayTest.check;

public final class InsideColliderTest {
    private static void projection(){
        var root=new Vector3f(-.05f,.8f,.02f);
        var axis=new Vector3f();
        var tangent=new Vector3f();
        float length=.15f;
        for(float distance:new float[]{0,.09f,.149f,.15f,.18f,.31f}){
            var center=root.add(distance,0,0,new Vector3f());
            for(float radius:new float[]{0,.012f,.08f,.15f,.8f}){
                for(int angle=0;angle<=180;angle+=3){
                    var tip=new Vector3f(length,0,0).rotateZ((float)Math.toRadians(angle)).add(root);
                    var original=new Vector3f(tip);
                    Rig.inside(tip,root,center,length,radius,axis,tangent);
                    check(tip.isFinite() && Math.abs(tip.distance(root)-length)<1e-5f,"bone length");
                    check(tip.distance(center)<=Math.max(radius,Math.abs(length-distance))+1e-5f,"target missed");
                    if(original.distance(center)<radius-1e-5f)check(original.distance(tip)<1e-5f,"unnecessary correction");
                }
            }
        }
    }
    private static int exercise(Pack p){
        var ids=new LinkedHashMap<String,Integer>();
        Rig.bind.keySet().stream().sorted().forEach(k->ids.put(k,ids.size()));
        var rig=new Rig(p,ids);
        var targets=new ArrayList<Pack.Link>();
        for(var link:p.links){
            if(link==null || link.limit()!=0 || link.contacts().length!=1)continue;
            var shape=p.shapes[link.contacts()[0]];
            if(!shape.inside() || shape.kind()!=0)continue;
            int bone=shape.bone();
            while(bone>=0 && rig.driver[bone]<0 && p.links[bone]==null)bone=rig.copy[bone];
            if(bone>=0 && rig.driver[bone]>=0)targets.add(link);
        }
        if(targets.isEmpty())return 0;
        var palette=BufferUtils.createFloatBuffer(16*ids.size());
        var center=new Vector3f();
        var root=new Vector3f();
        var tip=new Vector3f();
        int checks=0;
        long now=1_000_000_000L;
        for(int frame=0;frame<=120;frame++){
            for(var entry:ids.entrySet()){
                String key=entry.getKey();
                int side=key.contains("_L_")?1:-1;
                String prefix=side==1?"Bip01_L_":"Bip01_R_";
                var pose=new Matrix4f();
                if(key.endsWith("UpperArm") || key.endsWith("Forearm") || key.endsWith("Hand")){
                    var shoulder=Rig.bind.get(prefix+"UpperArm");
                    var elbow=Rig.bind.get(prefix+"Forearm");
                    float swing=frame<1?0:frame<25?1.4f:(float)Math.cos(frame*.08f);
                    pose.translate(shoulder).rotateZ(-side*swing).translate(-shoulder.x,-shoulder.y,-shoulder.z);
                    if(!key.endsWith("UpperArm"))
                        pose.translate(elbow).rotateY(side*(float)(1+Math.sin(frame*.12f))).translate(-elbow.x,-elbow.y,-elbow.z);
                }
                pose.transpose().get(entry.getValue()*16,palette);
            }
            now+=frame==70?350_000_000L:frame%2==0?11_111_111L:33_333_333L;
            rig.update(palette,now);
            for(var link:targets){
                int i=link.bone(),id=link.contacts()[0];
                if(rig.fx!=null && (!rig.fx.springs[i] || !rig.fx.colliders[id]))continue;
                var shape=p.shapes[id];
                rig.pose[shape.bone()].transformPosition(shape.start(),center);
                rig.pose[i].transformPosition(p.nodes[i].rest(),root);
                rig.pose[i].transformPosition(link.tip(),tip);
                float closest=Math.abs(tip.distance(root)-center.distance(root));
                check(tip.distance(center)<=Math.max(closest,shape.radius()-link.radius())+.0002f,
                    "inside target lost on "+p.name+" node "+i+" frame "+frame);
                checks++;
            }
        }
        System.out.println("PASS "+p.name+" "+targets.size()+" inside targets, "+checks+" poses");
        return checks;
    }
    public static void main(String[] args)throws Exception{
        projection();
        int checks=0;
        for(String path:args)checks+=exercise(Pack.load(Path.of(path)));
        System.out.println("PASS inside sphere projection, "+args.length+" avatars, "+checks+" active joint checks");
    }
}
