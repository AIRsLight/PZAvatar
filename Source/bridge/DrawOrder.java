package bridge;

import java.nio.ByteBuffer;
import java.util.Arrays;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class DrawOrder {
    static final class Item implements Comparable<Item>{
        final int mesh,slot,layer,order;
        final Pack.Part source;
        Pack.Part effective;
        int pivot=-1;
        final Vector3f center=new Vector3f();
        float depth;
        Item(int m,int j,Pack.Mesh geometry){
            mesh=m;slot=j;source=geometry.parts()[j];
            layer=geometry.layer();order=geometry.order();
        }
        void measure(ByteBuffer vertices){
            ByteBuffer indices=source.indices();
            int stride=4*Math.max(1,indices.remaining()/4/128),samples=0;
            for(int at=0;at<indices.remaining();at+=stride){
                int index=indices.getInt(at)*64;
                center.add(vertices.getFloat(index),vertices.getFloat(index+4),vertices.getFloat(index+8));
                samples++;
            }
            if(samples>0)center.div(samples);
            float min=Float.MAX_VALUE;
            for(int at=0;at<indices.remaining();at+=stride){
                int index=indices.getInt(at)*64;
                float dist=center.distanceSquared(vertices.getFloat(index),vertices.getFloat(index+4),vertices.getFloat(index+8));
                if(dist<min){min=dist;pivot=vertices.getInt(index+32);}
            }
        }
        @Override public int compareTo(Item other){
            boolean glass=effective.mode()>=Pack.BLEND,glassB=other.effective.mode()>=Pack.BLEND;
            if(glass!=glassB)return glass?1:-1;
            int k=Integer.compare(layer,other.layer);
            if(k==0)k=Integer.compare(order,other.order);
            if(k==0)k=Integer.compare(effective.queue(),other.effective.queue());
            if(k==0 && glass)k=Float.compare(other.depth,depth);
            if(k==0)k=Integer.compare(mesh,other.mesh);
            if(k==0)k=Integer.compare(slot,other.slot);
            return k;
        }
    }

    final Item[] all,active;
    int count;
    boolean glass;
    private final Vector3f point=new Vector3f();
    DrawOrder(Pack p){
        int n=0;
        for(var mesh:p.meshes)n+=mesh.parts().length;
        active=new Item[n];all=new Item[n];
        n=0;
        for(int m=0;m<p.meshes.length;m++)for(int j=0;j<p.meshes[m].parts().length;j++)
            all[n++]=new Item(m,j,p.meshes[m]);
    }
    void prepare(Rig rig,Matrix4f clipWorld,boolean glassPass,boolean deferred,boolean shadow){
        Animation fx=rig.fx;
        count=0;glass=false;
        for(Item t:all){
            if(!t.source.indices().hasRemaining() || fx!=null && !fx.visible[t.mesh])continue;
            int change=fx==null?-1:fx.swap(t.mesh,t.slot);
            if(change==-2)continue;
            t.effective=change<0?t.source:rig.pack.swaps[change];
            boolean transparent=t.effective.mode()>=Pack.BLEND;
            if(transparent)glass=true;
            if(glassPass && !transparent || transparent && (deferred || shadow) && !glassPass &&
                 (!t.effective.writeDepth() || t.effective.mode()==Pack.ADD))continue;
            if(transparent){
                if(t.pivot<0)t.measure(rig.pack.meshes[t.mesh].vertices());
                rig.pose[t.pivot].transformPosition(t.center,point);
                if(Math.abs(clipWorld.m33())<.00001f || Math.abs(clipWorld.m23())>.00001f)
                    t.depth=clipWorld.m03()*point.x+clipWorld.m13()*point.y+clipWorld.m23()*point.z+clipWorld.m33();
                else t.depth=clipWorld.m02()*point.x+clipWorld.m12()*point.y+clipWorld.m22()*point.z+clipWorld.m32();
            }
            active[count++]=t;
        }
        Arrays.sort(active,0,count);
    }
}
