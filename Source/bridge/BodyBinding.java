package bridge;

import java.nio.FloatBuffer;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import zombie.core.skinnedmodel.model.SkinningData;

/** Read the model's own inverse bind matrices once, before the render handoff. */
public final class BodyBinding extends AbstractMap<String,Integer> {
    private static final Map<SkinningData,BodyBinding> cache=new WeakHashMap<>();
    private final Map<String,Integer> ids;
    final Map<String,Vector3f> pivots=new HashMap<>(Rig.bind);
    final Matrix4f propBind=new Matrix4f();

    public static synchronized Map<String,Integer> of(SkinningData skin){
        if(skin.boneOffset==null || skin.boneOffset.isEmpty())return skin.boneIndices;
        BodyBinding found=cache.get(skin);
        if(found==null || found.ids!=skin.boneIndices){
            found=new BodyBinding(skin);
            cache.put(skin,found);
        }
        return found;
    }
    private BodyBinding(SkinningData skin){
        ids=skin.boneIndices;
        FloatBuffer values=BufferUtils.createFloatBuffer(16);
        var inverse=new Matrix4f();
        int prop=ids.getOrDefault("Bip01_Prop1",-1);
        if(prop>=0 && prop<skin.boneOffset.size() && skin.boneOffset.get(prop)!=null){
            skin.boneOffset.get(prop).store(values.clear());
            inverse.setTransposed(values.flip());
            if(inverse.isFinite() && Math.abs(inverse.determinant3x3())>1e-8f)inverse.invert(propBind);
        }
        for(var entry:Rig.bind.entrySet()){
            String name=entry.getKey();
            Integer index=ids.get(name);
            if(index==null || index<0 || index>=skin.boneOffset.size())continue;
            var offset=skin.boneOffset.get(index);
            if(offset==null)continue;
            offset.store(values.clear());
            inverse.setTransposed(values.flip());
            if(!inverse.isFinite() || Math.abs(inverse.determinant3x3())<1e-8f)continue;
            var pivot=inverse.invert().getTranslation(new Vector3f());
            // Unweighted prop bones sometimes carry an identity offset.
            if(pivot.isFinite() && pivot.lengthSquared()>1e-6f && pivot.distanceSquared(entry.getValue())<.04f)
                pivots.put(name,pivot);
        }
    }
    @Override public Integer get(Object key){return ids.get(key);}
    @Override public int size(){return ids.size();}
    @Override public Set<Entry<String,Integer>> entrySet(){return ids.entrySet();}
}
