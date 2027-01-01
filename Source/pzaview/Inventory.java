package pzaview;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.WeakHashMap;
import org.joml.Matrix4f;
import se.krka.kahlua.vm.KahluaTable;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.skinnedmodel.advancedanimation.AnimatedModel;
import zombie.core.skinnedmodel.advancedanimation.AnimatedModel.AnimatedModelInstanceRenderData;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.ui.UI3DModel;

/** Only the UI model explicitly bound by Viewpoint's inventory is eligible. */
final class Inventory {
    private static final Map<AnimatedModel,Boolean> targets=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Matrix4f projection=new Matrix4f();
    private static boolean logged,warning;
    static void clearSession(){targets.clear();}
    private static final class Access {
        static final Field animated=field(UI3DModel.class,"animatedModel");
        static final Field states=field(AnimatedModel.class,"stateInfos");
        static final Field ready=field(AnimatedModel.class,"ready");
        static final Field current=field(AnimatedModel.StateInfo.class,"instData");
        static final Field cached=field(AnimatedModel.StateInfo.class,"readyData");
        static Field field(Class<?> type,String key){
            try{
                Field f=type.getDeclaredField(key);
                f.setAccessible(true);
                return f;
            }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
        }
    }
    static boolean isAvatar(KahluaTable table){
        for(int i=0;table!=null && i<12;i++,table=table.getMetatable()){
            Object name=table.rawget("Type");
            if(name!=null)return "ViewpointInvAvatar".equals(name);
        }
        return false;
    }
    private static void report(Throwable e){
        if(!warning){
            warning=true;
            System.err.println("[PZA] Inventory preview unavailable, using the original widget: "+e);
        }
    }
    static void bind(UI3DModel widget){
        try{
            AnimatedModel model=(AnimatedModel)Access.animated.get(widget);
            if(isAvatar(widget.getTable()) && model.getCharacter() instanceof IsoPlayer p
                    && p.isLocalPlayer() && p.getPlayerNum()==0){
                targets.put(model,true);
            }else targets.remove(model);
        }catch(Exception|LinkageError e){report(e);}
    }
    static AnimatedModelInstanceRenderData body(List<?> draws){
        for(Object item:draws){
            if(!(item instanceof AnimatedModelInstanceRenderData row) || row.parent!=null || row.modelInstance==null)continue;
            var model=row.modelInstance.model;
            if(model==null || !(model.tag instanceof SkinningData skin) || row.matrixPalette==null)continue;
            if(skin.numBones()>0 && row.matrixPalette.limit()>=16*skin.numBones()
                    && skin.boneIndices.containsKey("Bip01_Head") && skin.boneIndices.containsKey("Bip01_Pelvis"))return row;
        }
        return null;
    }
    static boolean draw(AnimatedModel model){
        if(!bridge.Main.enabled() || !targets.containsKey(model))return false;
        try{
            if(!(model.getCharacter() instanceof IsoPlayer p) || !p.isLocalPlayer() || p.getPlayerNum()!=0)return false;
            var states=(AnimatedModel.StateInfo[])Access.states.get(model);
            var state=states[SpriteRenderer.instance.getRenderStateIndex()];
            Field list=Access.ready.getBoolean(model)?Access.current:Access.cached;
            var row=body((List<?>)list.get(state));
            if(row==null)return false;
            var skin=(SkinningData)row.modelInstance.model.tag;
            Core core=Core.getInstance();
            core.projectionMatrixStack.peek().mul(core.modelViewMatrixStack.peek(),projection);
            boolean shown=bridge.Main.inventory(bridge.BodyBinding.of(skin),row.matrixPalette,projection,model.getScale());
            if(shown && !logged){
                logged=true;
                System.out.println("[PZA] ViewpointInvAvatar preview active, bones="+skin.numBones());
            }
            return shown;
        }catch(Exception|LinkageError e){report(e);return false;}
    }
}
