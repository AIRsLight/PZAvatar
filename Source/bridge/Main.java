package bridge;

import java.nio.file.*;
import java.nio.FloatBuffer;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.skinnedmodel.model.*;
import me.zed_0xff.zombie_buddy.Patch;
import bridge.Avatars.Actor;

public final class Main {
    private static final Lighting localLights=new Lighting(),viewLights=new Lighting().deferred(new Vector3f(),0,1,0,0);
    private static final Lighting portraitLights=new Lighting().portrait(),depthLights=new Lighting().depthOnly();
    private static long display;
    private record Glass(Actor actor,Rig rig,Matrix4f placement,boolean first,float red,float green,float blue,float sky) {}
    private static final java.util.Map<Integer,Glass> pending=new java.util.LinkedHashMap<>();
    private static final Matrix4f portraitWorld=new Matrix4f();
    private static PortraitFrame portraitFrame=new PortraitFrame();
    private static boolean failed;
    private static final Matrix4f isoPlacement=new Matrix4f(),clip=new Matrix4f(),world=new Matrix4f();

    public static void main(String[] args){
        failed=false;
        System.out.println("[PZA] v0.8.3 PZ Avatar ready");
        Avatars.open(Path.of(System.getProperty("user.home"),"Zomboid","AvatarBridge"),new ModAvatars(ModAvatars::game));
    }
    public static boolean enabled(){return enabled(-1);}
    public static boolean enabled(int id){
        Actor a=Avatars.actor(id);
        return !failed && a!=null && !a.failed;
    }
    public static void fail(Throwable e){
        if(!failed){
            failed=true;
            System.err.println("[PZA] Reverting to vanilla player");
            e.printStackTrace();
        }
    }
    public static void fail(int id,Throwable e){
        Actor a=Avatars.actor(id);
        if(a!=null && !a.failed){
            a.failed=true;
            System.err.println("[PZA] Restoring player "+id+" after rendering error");
            e.printStackTrace();
        }
    }
    public static int player(ModelSlotRenderData slot){
        if(failed || slot==null || !(slot.character instanceof IsoPlayer p))return -2;
        Actor a=Avatars.forPlayer(p);
        return a==null?-2:a.id;
    }
    public static boolean local(ModelSlotRenderData slot){return player(slot)==-1;}
    public static IsoPlayer viewPlayer(){
        Actor a=Avatars.self;
        IsoPlayer local=IsoPlayer.players[0];
        if(a!=null && local!=null && a.player!=local)a.player=local;
        return local;
    }

    // During an outfit rebuild the slot may already point at the next body.
    // Select the root from the list the current pass will actually draw.
    public static ModelInstanceRenderData body(ModelSlotRenderData slot,ModelInstanceRenderDataList items){
        return body(slot,items,slot.character instanceof IsoPlayer p?Avatars.forPlayer(p):null);
    }
    private static ModelInstanceRenderData body(ModelSlotRenderData slot,ModelInstanceRenderDataList items,Actor actor){
        ModelInstanceRenderData root=null;
        for(int i=0;i<items.size();i++){
            var data=items.get(i);
            var m=data.modelInstance;
            if(m==null || m.parent!=null || data.model==null || !(data.model.tag instanceof SkinningData skin))continue;
            if(m.character!=null && m.character!=slot.character)continue;
            if(skin.boneIndices==null || !skin.boneIndices.containsKey("Bip01_Pelvis") ||
               !skin.boneIndices.containsKey("Bip01_Head") || skin.numBones()<1 || skin.numBones()>512 ||
               actor!=null && !actor.asset.pack.fits(skin.boneIndices,skin.numBones()))continue;
            if(slot.modelSlot!=null && m==slot.modelSlot.model)return data;
            if(root==null)root=data;
        }
        return root;
    }

    @Patch(className="zombie.core.skinnedmodel.model.Model",methodName="DrawSolid")
    public static class Body {
        @Patch.OnEnter(skipOn=true)
        public static boolean enter(@Patch.Argument(0) ModelSlotRenderData slot,@Patch.Argument(1) ModelInstanceRenderData data) {
            return Main.draw(slot,data);
        }
        @Patch.OnExit(onThrowable=Throwable.class)
        public static void exit(@Patch.Argument(1) ModelInstanceRenderData data){Main.finishItem(data);}
    }
    public static boolean held(ModelInstance model,ModelInstance primary,ModelInstance secondary){
        for(int depth=0;model!=null && depth<32;depth++,model=model.parent)
            if(model==primary || model==secondary)return true;
        return false;
    }
    public static int propSide(ModelInstance item,Map<String,Integer> ids){
        if(item==null)return -1;
        String name=item.parentBoneName;
        if(name==null || name.isBlank())name=item.attachmentNameParent;
        if("Bip01_Prop1".equals(name))return 1;
        if("Bip01_Prop2".equals(name))return 0;
        if(ids!=null && item.parentBone>=0 && (name==null || name.isBlank())){
            if(ids.getOrDefault("Bip01_Prop1",-1)==item.parentBone)return 1;
            if(ids.getOrDefault("Bip01_Prop2",-1)==item.parentBone)return 0;
        }
        return -1;
    }
    // Timed actions can replace the equipped model before the renderer consumes
    // the previous slot. The actual prop parent in this list is authoritative.
    public static ModelInstance heldRoot(ModelInstanceRenderDataList items,ModelInstance body,
            ModelInstance equipped,int side,Map<String,Integer> ids){
        ModelInstance root=null;
        for(int i=0;i<items.size();i++){
            var item=items.get(i).modelInstance;
            if(item==null || item==body)continue;
            if(item==equipped)return item;
            if(item.parent==body && propSide(item,ids)==side)root=item;
        }
        return root!=null?root:equipped;
    }
    public static int handSide(ModelInstance item,ModelInstance primary,ModelInstance secondary,Map<String,Integer> ids){
        for(int n=0;item!=null && n<32;n++,item=item.parent){
            if(item!=primary && item!=secondary)continue;
            if("Bip01_L_Hand".equals(item.parentBoneName)||"Bip01_Prop2".equals(item.parentBoneName))return 0;
            if("Bip01_R_Hand".equals(item.parentBoneName)||"Bip01_Prop1".equals(item.parentBoneName))return 1;
            if(ids!=null && item.parentBone>=0){
                if(ids.getOrDefault("Bip01_L_Hand",-1)==item.parentBone)return 0;
                if(ids.getOrDefault("Bip01_R_Hand",-1)==item.parentBone)return 1;
                if(ids.getOrDefault("Bip01_Prop2",-1)==item.parentBone)return 0;
                if(ids.getOrDefault("Bip01_Prop1",-1)==item.parentBone)return 1;
            }
            return item==primary?1:0;
        }
        return -1;
    }
    public static boolean viewGrip(int id,int side,Vector3f out){
        Actor actor=Avatars.actor(id);
        if(actor==null || actor.view==null || side<0 || side>1)return false;
        out.set(actor.view.humanoid.gripDelta[side]);
        return true;
    }
    public static boolean viewItem(int id,int side,Matrix4f out){
        Actor actor=Avatars.actor(id);
        if(actor==null || actor.view==null || side<0 || side>1)return false;
        out.set(actor.view.humanoid.item[side]);
        return true;
    }
    public static boolean viewMount(int id,int side,Matrix4f local,Matrix4f out){
        Actor actor=Avatars.actor(id);
        if(actor==null || actor.view==null || side<0 || side>1)return false;
        var h=actor.view.humanoid;
        out.set(h.item[side]).mul(h.stockHand[side]).mul(local);
        return out.isFinite() && Math.abs(out.determinant3x3())>1e-9f;
    }
    public record GripFrame(int equipment,Matrix4f prop,Matrix4f support,boolean furniture) {
        public GripFrame(zombie.characters.IsoGameCharacter p){this(Hands.equipment(p),null,null,onFurniture(p));}
        public boolean leftAction(){return (equipment&(Hands.ACTION|Hands.LEFT))==(Hands.ACTION|Hands.LEFT);}
    }
    private static boolean onFurniture(zombie.characters.IsoGameCharacter p){
        return p!=null && p.isSittingOnFurniture() && p.getVehicle()==null && !p.isSitOnGround();
    }
    public static boolean prepose(int id,Map<String,Integer> indices,FloatBuffer palette,Matrix4f location,
                                  double x,double y,double z,Vector3f eye,GripFrame grip){
        Actor a=Avatars.actor(id);
        if(failed || a==null || a.failed)return false;
        synchronized(a){
            if(!prepareView(a,indices,palette,location,x,y,z,grip))return false;
            location.transformPosition(a.view.eye(eye));
            return eye.isFinite();
        }
    }
    private static ModelInstanceRenderData moved;
    private static final Matrix4f savedItem=new Matrix4f();
    private static final Matrix4f itemPose=new Matrix4f();
    static void placeItem(ModelInstanceRenderData data,Vector3f offset,float scale){
        placeItem(data,itemPose.translation(offset),scale);
    }
    static void placeItem(ModelInstanceRenderData data,Matrix4f matrix,float scale){
        if(moved!=null || data.xfrm==null || !Float.isFinite(scale))return;
        moved=data;savedItem.set(data.xfrm);
        // PZ stores the rigid transform transposed for the character shader.
        itemPose.set(matrix).setTranslation(matrix.m30()*scale,matrix.m31()*scale,matrix.m32()*scale);
        data.xfrm.transpose().mulLocal(itemPose).transpose();
        if(data.properties!=null)data.properties.SetMatrix4("transform",data.xfrm);
    }
    public static void finishItem(ModelInstanceRenderData data){
        if(moved==null || moved!=data)return;
        moved=null;
        data.xfrm.set(savedItem);
        if(data.properties!=null)data.properties.SetMatrix4("transform",data.xfrm);
    }
    public static boolean draw(ModelSlotRenderData slot,ModelInstanceRenderData data){
        if(failed || slot.modelSlot==null || slot.alpha<.01f || !(slot.character instanceof IsoPlayer p))return false;
        Avatars.releaseGraphics();
        Actor a=Avatars.forPlayer(p);
        if(a==null)return false;
        try{
            long now=System.nanoTime();
            Rig recent=a.lastIso>=a.lastView?a.iso:a.view;
            if(now-Math.max(a.lastIso,a.lastView)>=750000000L)recent=null;
            var items=slot.getModelData();
            var body=body(slot,items,a);
            // A view change can leave only a partial skeleton in the slot for
            // one pass. Its root can draw the last pose, never drive a new rig.
            boolean reuse=body==null;
            if(reuse && recent!=null){
                for(var row:items){
                    var owner=row.modelInstance;
                    if(owner!=null && owner==slot.modelSlot.model && owner.parent==null && owner.character==p &&
                       row.model!=null && row.model.tag instanceof SkinningData){body=row;break;}
                }
            }
            if(body==null)return false;
            if(data!=body){
                var ids=recent==null?null:recent.indices;
                int side=handSide(data.modelInstance,p.primaryHandModel,p.secondaryHandModel,ids);
                if(side<0){
                    var root=data.modelInstance;
                    for(int n=0;root!=null && n<32;n++,root=root.parent)if(root.parent==body.modelInstance){
                        side=propSide(root,ids);break;
                    }
                }
                if(side>=0){
                    if(recent!=null)placeItem(data,recent.humanoid.item[side],slot.finalScale);
                    return false;
                }
                if(recent!=null)return true;
                return body.matrixPalette!=null && body.model.tag instanceof SkinningData skin &&
                    body.matrixPalette.limit()>=skin.numBones()*16;
            }
            synchronized(a){
                a.advance(now);
                isoPlacement.scaling(-1.5f,1.5f,1.5f).rotateY(slot.animPlayerAngle+(float)Math.PI);
                if(!reuse && data.matrixPalette!=null && data.model.tag instanceof SkinningData skin && data.matrixPalette.limit()>=skin.numBones()*16){
                    var indices=BodyBinding.of(skin);
                    if(a.iso==null || a.iso.indices!=indices)a.iso=new Rig(a.asset.pack,indices,a.visual());
                    a.iso.equipment=Hands.equipment(p);
                    a.iso.furniture=onFurniture(p);
                    a.iso.blood=a.blood;
                    a.iso.motion=a.allows(Avatars.ANIMATION)?a.motion:null;
                    a.iso.update(data.matrixPalette,now,isoPlacement,-slot.x,slot.z*2.4494896,-slot.y);
                    a.lastIso=now;
                    recent=a.iso;
                }else if(recent==null)return false;
                Core core=Core.getInstance();
                core.projectionMatrixStack.peek().mul(core.modelViewMatrixStack.peek(),clip);
                world.scaling(slot.finalScale);
                a.effects.update(recent,isoPlacement,world,-slot.x,slot.z*2.4494896,-slot.y,now);
                a.asset.renderer.draw(recent,clip,world,false,false,data.modelInstance.targetDepth,
                    slot.alpha,slot.ambientR,slot.ambientG,slot.ambientB,slot.outside?1:0,clip,localLights.local(slot));
            }
            return true;
        }catch(RuntimeException|LinkageError e){fail(a.id,e);return false;}
    }
    public static boolean inventory(Map<String,Integer> ids,FloatBuffer palette,Matrix4f projection,float scale){
        Actor a=Avatars.self;
        if(failed || a==null || a.failed || palette==null || !projection.isFinite() || !Float.isFinite(scale) || scale<=0 ||
            !a.asset.pack.fits(ids,palette.limit()/16))return false;
        synchronized(a){
            if(a.portrait==null || a.portrait.indices!=ids){
                a.portrait=new Rig(a.asset.pack,ids,a.fx);portraitFrame=new PortraitFrame();
            }
            long now=System.nanoTime();
            a.advance(now);
            a.portrait.equipment=Hands.equipment(a.player);
            a.portrait.blood=a.blood;
            a.portrait.motion=a.motion;
            a.portrait.update(palette,now);
            Matrix4f framed=portraitFrame.fit(a.portrait,projection,portraitWorld.scaling(scale),now);
            a.asset.renderer.draw(a.portrait,framed,portraitWorld,false,false,.5f,1,1,1,1,0,framed,portraitLights);
            return true;
        }
    }
    public static void sun(Vector3f camera,float x,float y,float z,float power){
        viewLights.deferred(camera,x,y,z,power);
    }
    public static void nextDisplay(){display++;pending.clear();Avatars.releaseGraphics();}
    public static void clearView(){pending.clear();}
    public static void glass(Matrix4f projection,Vector3f camera){
        try{
            for(Glass item:pending.values()){
                Actor a=item.actor;
                if(a!=Avatars.actor(a.id) || a.failed || a.view!=item.rig)continue;
                synchronized(a){
                    viewLights.eye.set(camera);
                    a.asset.renderer.glass(item.rig,projection,item.placement,item.first,
                            item.red,item.green,item.blue,item.sky,viewLights);
                }
            }
        }finally{pending.clear();}
    }
    private static boolean prepareView(Actor a,Map<String,Integer> indices,FloatBuffer palette,Matrix4f placement,
                                    double ox,double oy,double oz,GripFrame grip){
        if(palette==null || !a.asset.pack.fits(indices,palette.limit()/16))return false;
        if(a.view==null || a.view.indices!=indices){
            a.view=new Rig(a.asset.pack,indices,a.visual());a.viewFrame=-1;
        }
        if(display==0 || a.viewFrame!=display){
            long now=System.nanoTime();
            a.advance(now);
            a.view.equipment=grip==null?Hands.equipment(a.player):grip.equipment();
            a.view.furniture=grip==null?onFurniture(a.player):grip.furniture();
            a.view.blood=a.blood;
            a.view.motion=a.allows(Avatars.ANIMATION)?a.motion:null;
            a.view.update(palette,now,placement,ox,oy,oz,grip);
            a.lastView=now;
            a.viewFrame=display;
        }
        return true;
    }
    public static boolean shadow(int id,Map<String,Integer> indices,FloatBuffer palette,Matrix4f placement,
                                 Matrix4f lightClip,double ox,double oy,double oz){
        Actor a=Avatars.actor(id);
        if(failed || a==null || a.failed || !lightClip.isFinite() || !placement.isFinite())return false;
        synchronized(a){
            if(!prepareView(a,indices,palette,placement,ox,oy,oz,null))return false;
            a.asset.renderer.draw(a.view,lightClip,placement,false,false,.5f,1,1,1,1,1,lightClip,depthLights);
        }
        return true;
    }
    public static Vector3f renderView(Map<String,Integer> indices,FloatBuffer palette,Matrix4f placement,
            Matrix4f projection,Vector3f camera,boolean first,float r,float g,float b,boolean outside){
        return renderFrame(-1,indices,palette,placement,projection,projection,camera,first,r,g,b,outside?1:0,0,0,0);
    }
    public static Vector3f renderFrame(int id,Map<String,Integer> indices,FloatBuffer palette,Matrix4f placement,
            Matrix4f projection,Matrix4f plain,Vector3f camera,boolean first,float r,float g,float b,float sky,
            double ox,double oy,double oz){
        Actor a=Avatars.actor(id);
        if(failed || a==null || a.failed)return null;
        synchronized(a){
            if(!prepareView(a,indices,palette,placement,ox,oy,oz,null))return null;
            Vector3f eye=placement.transformPosition(a.view.eye(new Vector3f()));
            first&=id==-1;
            if(first){
                Vector3f shift=camera.sub(eye,new Vector3f());
                if(!shift.isFinite() || shift.length()>1.2f)return null;
                placement.translateLocal(shift.x,shift.y,shift.z);
            }
            viewLights.eye.set(camera);
            a.effects.update(a.view,placement,placement,ox,oy,oz,System.nanoTime());
            a.asset.renderer.draw(a.view,projection,placement,true,first,.5f,1,r,g,b,sky,plain,viewLights);
            if(a.asset.renderer.hasGlass() || a.effects.count>0)pending.put(id,new Glass(a,a.view,new Matrix4f(placement),first,r,g,b,sky));
            else pending.remove(id);
            return placement.transformPosition(a.view.eye(eye));
        }
    }
}
