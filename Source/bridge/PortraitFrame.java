package bridge;

import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Fit the current skinned silhouette when the inventory viewport or direction changes. */
final class PortraitFrame {
    private final Matrix4f source=new Matrix4f(),camera=new Matrix4f(),clip=new Matrix4f();
    private final Vector3f vertex=new Vector3f(),posed=new Vector3f(),temp=new Vector3f();
    private Rig last;
    private long settle;
    Matrix4f fit(Rig rig,Matrix4f projection,Matrix4f world,long now){
        projection.mul(world,camera);
        boolean changed=last!=rig || !camera.equals(source,.0001f);
        if(!changed && (settle==0 || now<settle))return clip;
        // Allow a newly bound widget to transition from its initial pose to idle.
        settle=changed?now+550000000L:0;
        last=rig;
        source.set(camera);
        float x0=Float.MAX_VALUE,y0=Float.MAX_VALUE,x1=-Float.MAX_VALUE,y1=-Float.MAX_VALUE;
        for(Pack.Mesh mesh:rig.pack.meshes){
            var v=mesh.vertices();
            int step=64*Math.max(1,(v.limit()/64)/64000);
            for(int at=0;at<v.limit();at+=step){
                vertex.set(v.getFloat(at),v.getFloat(at+4),v.getFloat(at+8));
                posed.zero();
                for(int k=0;k<4;k++){
                    float weight=v.getFloat(at+48+4*k);
                    if(weight==0)continue;
                    int id=v.getInt(at+32+4*k);
                    posed.fma(weight,rig.pose[id].transformPosition(vertex,temp));
                }
                camera.transformPosition(posed);
                x0=Math.min(x0,posed.x); x1=Math.max(x1,posed.x);
                y0=Math.min(y0,posed.y); y1=Math.max(y1,posed.y);
            }
        }
        float size=Math.max(x1-x0,y1-y0);
        if(!Float.isFinite(size)||size<.01f)return clip.set(projection);
        float scale=Math.min(1,1.82f/size);
        return clip.scaling(scale,scale,1).translate(-.5f*(x0+x1),-.5f*(y0+y1),0).mul(projection);
    }
}
