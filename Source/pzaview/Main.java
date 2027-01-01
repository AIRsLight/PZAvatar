package pzaview;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import static org.lwjgl.opengl.GL33.*;
import java.nio.FloatBuffer;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import me.zed_0xff.zombie_buddy.Patch;
import bridge.ViewpointSupport;
import viewpoint.core.Frame;
import viewpoint.platform.GlProgram;
import viewpoint.render.FrameContext;
import viewpoint.render.ModelDraws;
import viewpoint.render.SceneData;
import zombie.core.skinnedmodel.model.*;
import zombie.core.skinnedmodel.advancedanimation.AnimatedModel;
import zombie.ui.UI3DModel;

public final class Main {
    private record Mount(int side,Matrix4f local) {}
    private static final class Capture {
        final ModelInstance body,primary,secondary;
        final Set<ModelInstance> parts;
        final Map<String,Integer> indices;
        final int count;
        final boolean first;
        final Map<ModelInstance,Mount> mounts=new IdentityHashMap<>();
        Capture(ModelInstance body,Set<ModelInstance> parts,Map<String,Integer> indices,int count,
                boolean first,ModelInstance primary,ModelInstance secondary){
            this.body=body;this.parts=parts;this.indices=indices;this.count=count;
            this.first=first;this.primary=primary;this.secondary=secondary;
        }
        void bind(ModelInstance owner,Matrix4f model,FloatBuffer bones){
            int side=hand(owner);
            if(side<0 || model==null || bones==null || !model.isFinite())return;
            int index=indices.getOrDefault(side==1?"Bip01_R_Hand":"Bip01_L_Hand",-1);
            if(index<0 || index>=count || (index+1)*16>bones.limit())return;
            var frame=new Matrix4f().setTransposed(bones.duplicate().position(16*index));
            if(!frame.isFinite() || Math.abs(frame.determinant3x3())<1e-7f)return;
            // Both values are captured before camera interpolation. PZ supplies
            // the rigid object matrix transposed, including the mesh attachment.
            var local=frame.invert().mul(new Matrix4f(model).transpose());
            if(local.isFinite() && Math.abs(local.determinant3x3())>1e-9f)mounts.put(owner,new Mount(side,local));
        }
        boolean owns(ModelInstance owner) {
            if(owner==null || bridge.Main.held(owner,primary,secondary))return false;
            for(int depth=0;owner!=null && depth<32;depth++,owner=owner.parent)
                if(owner==body || parts.contains(owner))return true;
            return false;
        }
        int hand(ModelInstance owner){
            Mount mount=mounts.get(owner);
            return mount==null?bridge.Main.handSide(owner,primary,secondary,indices):mount.side;
        }
    }
    private static final Map<SceneData,Capture> poses=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<SceneData,Map<Integer,Capture>> others=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Integer,Boolean> visible=new HashMap<>();
    private static final Map<Integer,Capture> replaced=new HashMap<>();
    private static SceneData replacedScene;
    private static boolean inGlass,glassWarning;
    private static Map<Integer,Capture> remotePass=Map.of(),remoteShadow=Map.of();
    private static int remoteOwner(Map<Integer,Capture> map,ModelInstance model){
        if(model!=null)for(var e:map.entrySet())if(e.getValue().owns(model) && bridge.Main.enabled(e.getKey()))return e.getKey();
        return -2;
    }
    private record HeldMove(float[] values,int base,Matrix4f current,Matrix4f previous,Matrix4f target,Matrix4f history){
        void apply(boolean show){
            (show?target:current).get(values,base);
            (show?history:previous).get(values,base+36);
        }
    }
    private static final List<HeldMove> heldMoves=new ArrayList<>(),heldShadows=new ArrayList<>(),uploadMoves=new ArrayList<>();
    private record Prior(long frame,Matrix4f matrix) {}
    private static final Map<ModelInstance,Prior> lastMove=new WeakHashMap<>(),lastDepthMove=new WeakHashMap<>();
    private static long drawFrame;
    private static void moveItems(ModelDraws draws,ModelInstance[] owners,int player,Capture c,
                                  Matrix4f original,Matrix4f placed,List<HeldMove> changes) throws IllegalAccessException{
        if(c.primary==null && c.secondary==null)return;
        float[] v=(float[])Fields.values.get(draws);
        Matrix4f delta=new Matrix4f(),inverse=original.invert(new Matrix4f());
        ModelInstance[] fallback=facingScene==null?null:(ModelInstance[])Fields.instances.get(facingScene.models);
        for(int i=0;i<draws.count();i++){
            ModelInstance owner=owners[i];
            if(owner==null && fallback!=null && i<facingScene.models.count())owner=fallback[i];
            int side=c.hand(owner);
            if(side<0)continue;
            int at=i*STRIDE;
            Matrix4f live=new Matrix4f().set(v,at),old=new Matrix4f().set(v,at+36);
            Matrix4f target=new Matrix4f();
            Mount mount=c.mounts.get(owner);
            if(mount!=null && bridge.Main.viewMount(player,side,mount.local,target)){
                target.mulLocal(placed);
                if(!target.isFinite() || Math.abs(live.determinant3x3())<1e-9f)continue;
                delta.set(target).mul(live.invert(new Matrix4f()));
            }else{
                if(!bridge.Main.viewItem(player,side,delta))continue;
                delta.mulLocal(placed).mul(inverse);
                target.set(live).mulLocal(delta);
            }
            if(!delta.isFinite())continue;
            Matrix4f then=delta;
            if(changes==uploadMoves){
                var cache=colourUpload?lastMove:lastDepthMove;
                var prior=cache.put(owner,new Prior(drawFrame,new Matrix4f(delta)));
                if(prior!=null && prior.frame==drawFrame-1)then=prior.matrix;
            }
            Matrix4f history=new Matrix4f(old).mulLocal(then);
            var change=new HeldMove(v,at,live,old,target,history);
            changes.add(change);
            change.apply(true);
        }
    }
    private static void resetItems(List<HeldMove> moves){
        for(int n=moves.size()-1;n>=0;n--)moves.get(n).apply(false);
    }
    private static final class Fields {
        static final Field instances=field(ModelDraws.class,"instances");
        static final Field values=field(ModelDraws.class,"values");
        static final Field base=field(ModelDraws.class,"palette");
        static final Field original=field(ModelDraws.class,"shadowPalette");
        static final Field bones=field(ModelDraws.class,"palettes");
        static final Field plain=field(FrameContext.class,"plainViewProjection");
        static Field field(Class<?> type,String name){
            try{
                Field f=type.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
        }
    }
    private static final int STRIDE=68,LIGHT=20;
    private static FrameContext active;
    private static Capture current;
    private static boolean attempted,showing;
    private static final Matrix4f world=new Matrix4f();
    private static final Vector3f camera=new Vector3f();
    private static FloatBuffer palette;
    private static boolean logged,loggedFirst;
    private static int missed;
    private static Capture previous;
    private static long lastGood;
    private static final Matrix4f lastWorld=new Matrix4f();
    private static double previousX,previousY,previousZ;
    private static FloatBuffer lastPose;
    private static final float[] lastLight=new float[4];

    public static void clearSession(){
        afterUpload();
        restoreBatch();
        end();
        glassEnd();
        Inventory.clearSession();
        poses.clear();others.clear();lastMove.clear();lastDepthMove.clear();
        previous=caster=null;remoteShadow=Map.of();
        pendingUpload=frameUpload=worldRecords=eyeRecords=modelBatches=null;
        shadowDraws=null;shadowProgram=null;facingScene=null;
        lastGood=0;
        bridge.Main.clearView();
    }

    public static void checkApi() throws ReflectiveOperationException {
        // Confirm the private fields we use before registering any advice.
        Objects.requireNonNull(Fields.plain);
        Objects.requireNonNull(ShadowFields.take);
        Objects.requireNonNull(UploadFields.fill);
        for(Class<?> hook:Main.class.getDeclaredClasses()){
            Patch patch=hook.getAnnotation(Patch.class);
            if(patch==null)continue;
            Class<?> target=Class.forName(patch.className(),false,Main.class.getClassLoader());
            var methods=Arrays.stream(target.getDeclaredMethods()).filter(m->patch.methodName().equals(m.getName())).toList();
            if(methods.size()!=1)throw new NoSuchMethodException(patch.className()+"."+patch.methodName());
            Method method=methods.get(0);
            for(var advice:hook.getDeclaredMethods())for(var param:advice.getParameters()){
                var arg=param.getAnnotation(Patch.Argument.class);
                if(arg!=null && (arg.value()>=method.getParameterCount() || method.getParameterTypes()[arg.value()]!=param.getType()))
                    throw new NoSuchMethodException("Viewpoint argument mismatch: "+method);
                if(param.isAnnotationPresent(Patch.Return.class) && method.getReturnType()!=param.getType())
                    throw new NoSuchMethodException("Viewpoint return type mismatch: "+method);
            }
        }
    }
    @Patch(className="zombie.ui.UI3DModel",methodName="setCharacter")
    public static class BindInventory {
        @Patch.OnExit public static void exit(@Patch.This UI3DModel widget){
            if(ViewpointSupport.active())Main.bindInventory(widget);
        }
    }
    public static void bindInventory(UI3DModel widget){Inventory.bind(widget);}

    @Patch(className="zombie.core.skinnedmodel.advancedanimation.AnimatedModel",methodName="Render")
    public static class DrawInventory {
        @Patch.OnEnter(skipOn=true) public static boolean enter(@Patch.This AnimatedModel model){
            return ViewpointSupport.active() && Main.drawInventory(model);
        }
    }
    public static boolean drawInventory(AnimatedModel model){return Inventory.draw(model);}

    @Patch(className="viewpoint.render.ModelPass",methodName="prepare")
    public static class Display {
        @Patch.OnEnter public static void enter(@Patch.This Object pass,@Patch.Argument(0) SceneData scene){
            if(ViewpointSupport.active())Main.prepare(pass,scene);
        }
        @Patch.OnExit(onThrowable=Throwable.class) public static void exit(){if(ViewpointSupport.active())Main.endPrepare();}
    }
    @Patch(className="viewpoint.render.ModelUploads",methodName="put")
    public static class Upload {
        @Patch.OnEnter public static void enter(@Patch.This Object uploads,@Patch.Argument(0) ModelDraws draws){
            if(ViewpointSupport.active())Main.beforeUpload(uploads,draws);
        }
        @Patch.OnExit(onThrowable=Throwable.class) public static void exit(){if(ViewpointSupport.active())Main.afterUpload();}
    }
    @Patch(className="viewpoint.render.ModelBatches",methodName="inOrder")
    public static class Cast {
        @Patch.OnEnter public static void enter(@Patch.This Object batches,@Patch.AllArguments Object[] args,
                @Patch.Argument(value=1,readOnly=false) int count){
            if(ViewpointSupport.active())count=Main.filterBatch(batches,args,count);
        }
        @Patch.OnExit(onThrowable=Throwable.class) public static void exit(){if(ViewpointSupport.active())Main.restoreBatch();}
    }
    private static Object modelBatches;
    private static ModelDraws shadowDraws;
    private static GlProgram shadowProgram;
    private static final class ShadowFields {
        static final Class<?> pass=type("viewpoint.render.ModelPass");
        static final Field draws=Fields.field(pass,"draws"), batches=Fields.field(pass,"batches"), shadow=Fields.field(pass,"shadow");
        static final Field uploads=Fields.field(pass,"uploads");
        static final Method take=method();
        static Class<?> type(String name){
            try{return Class.forName(name);}catch(ClassNotFoundException e){throw new IllegalStateException(e);}
        }
        static Method method(){
            try{
                var m=type("viewpoint.render.ModelBatches$Filter").getDeclaredMethod("take",int.class);
                m.setAccessible(true);
                return m;
            }catch(Exception e){throw new IllegalStateException(e);}
        }
    }
    private static SceneData facingScene;
    private static Capture caster;
    private static boolean loggedShadow,shadowWarning;
    private static int[] savedOrder=new int[64],activeOrder;
    private static int savedCount;
    private static final FloatBuffer shadowUniform=BufferUtils.createFloatBuffer(16);
    private static final Matrix4f shadowClip=new Matrix4f(),casterWorld=new Matrix4f();
    private static FloatBuffer casterPose;
    private static Object pendingUpload,frameUpload,worldRecords,eyeRecords;
    private static boolean colourUpload;
    private static final class UploadFields {
        static final Class<?> type=ShadowFields.type("viewpoint.render.ModelUploads");
        static final Field records=Fields.field(type,"records");
        static final Method fill=fill();
        static Method fill(){
            try{
                Method m=type.getDeclaredMethod("fill",float[].class,int.class);
                m.setAccessible(true);
                return m;
            }catch(Exception e){throw new IllegalStateException(e);}
        }
    }
    // ModelPass.shown runs after the SSBO has been written. Correct the interpolated
    // rows during put(), then give the CPU snapshot back to Viewpoint unchanged.
    public static void beforeUpload(Object uploads,ModelDraws draws){
        if(uploads==null || pendingUpload!=uploads || facingScene==null)return;
        shadowDraws=draws;frameUpload=uploads;
        try{stageItems(draws,null);}catch(Exception|LinkageError e){afterUpload();shadowError(e);}
    }
    public static void endPrepare(){pendingUpload=null;}
    public static void afterUpload(){
        resetItems(uploadMoves);uploadMoves.clear();
    }
    private static void stageItems(ModelDraws draws,FrameContext colour) throws IllegalAccessException{
        colourUpload=colour!=null;
        var owners=(ModelInstance[])Fields.instances.get(draws);
        var fallback=(ModelInstance[])Fields.instances.get(facingScene.models);
        if(caster!=null)stageActor(draws,owners,fallback,-1,caster,colour);
        for(var entry:remoteShadow.entrySet())stageActor(draws,owners,fallback,entry.getKey(),entry.getValue(),colour);
    }
    private static void stageActor(ModelDraws draws,ModelInstance[] owners,ModelInstance[] fallback,int id,Capture c,
                                   FrameContext colour) throws IllegalAccessException{
        if((c.primary==null && c.secondary==null) || !bridge.Main.enabled(id) || c.count<1 || c.count>512)return;
        int row=find(owners,c.body,draws.count());
        if(row<0)row=find(fallback,c.body,Math.min(draws.count(),facingScene.models.count()));
        if(row<0 || ((draws.flags(row)&ModelDraws.SELF)!=0)!=(id<0))return;
        int base=((int[])Fields.original.get(draws))[row];
        if(base<0)base=((int[])Fields.base.get(draws))[row];
        if(base<0)return;
        if(casterPose==null || casterPose.capacity()<c.count*16)casterPose=BufferUtils.createFloatBuffer(c.count*16);
        expand((float[])Fields.bones.get(draws),base,c.count,casterPose);
        Matrix4f original=new Matrix4f().set((float[])Fields.values.get(draws),row*STRIDE);
        if(!original.isFinite() || Math.abs(original.determinant3x3())<1e-6f)return;
        Vector3f eye=new Vector3f();
        if(!bridge.Main.prepose(id,c.indices,casterPose,original,facingScene.originX,facingScene.originY,facingScene.originZ,eye))return;
        Matrix4f placed=new Matrix4f(original);
        if(colour!=null && id==-1 && c.first){
            eye.negate().add(colour.eyeX,colour.eyeY,colour.eyeZ);
            if(!eye.isFinite() || eye.lengthSquared()>1.44f)return;
            placed.translateLocal(eye.x,eye.y,eye.z);
        }
        moveItems(draws,owners,id,c,original,placed,uploadMoves);
    }
    private static void colourRecords(FrameContext ctx){
        if(frameUpload==null || facingScene!=ctx.scene || caster==null || !caster.first ||
           caster.primary==null && caster.secondary==null)return;
        try{
            if(eyeRecords==null){
                stageItems(shadowDraws,ctx);
                if(uploadMoves.isEmpty())return;
                worldRecords=UploadFields.records.get(frameUpload);
                eyeRecords=UploadFields.fill.invoke(frameUpload,Fields.values.get(shadowDraws),shadowDraws.count()*STRIDE);
            }
            if(eyeRecords!=null)UploadFields.records.set(frameUpload,eyeRecords);
        }catch(Exception|LinkageError e){shadowError(e);}
        finally{afterUpload();}
    }
    private static void worldRecords(){
        if(worldRecords!=null && frameUpload!=null)try{UploadFields.records.set(frameUpload,worldRecords);}
        catch(Exception|LinkageError e){shadowError(e);}
    }
    public static void prepare(Object pass,SceneData scene){
        pendingUpload=frameUpload=worldRecords=eyeRecords=null;drawFrame++;
        heldMoves.clear();
        modelBatches=null;
        replaced.clear();replacedScene=null;inGlass=false;
        bridge.Main.nextDisplay();
        facingScene=scene;
        caster=scene==null?null:poses.get(scene);
        if(caster==null && recent())caster=previous;
        remoteShadow=scene==null?Map.of():others.getOrDefault(scene,Map.of());
        if(pass==null || ((caster==null || !bridge.Main.enabled()) && remoteShadow.isEmpty()))return;
        try{
            shadowDraws=(ModelDraws)ShadowFields.draws.get(pass);
            shadowProgram=(GlProgram)ShadowFields.shadow.get(pass);
            modelBatches=ShadowFields.batches.get(pass);
            pendingUpload=ShadowFields.uploads.get(pass);
        }catch(Exception|LinkageError e){shadowError(e);}
    }
    private static void shadowError(Throwable e){
        if(!shadowWarning){
            shadowWarning=true;
            System.err.println("[PZA] Retaining game shadows: "+e);
        }
    }
    public static int filterBatch(Object batches,Object[] args,int count){
        if(batches!=modelBatches || facingScene==null || ((caster==null || !bridge.Main.enabled()) && remoteShadow.isEmpty()) ||
                count<=0 || shadowProgram==null || shadowProgram.id()<=0 ||
                glGetInteger(GL_CURRENT_PROGRAM)!=shadowProgram.id())return count;
        try{
            return shadowBatch(shadowDraws,(int[])args[0],count,args[2]);
        }catch(Exception|LinkageError e){
            restoreBatch();
            shadowError(e);
            return count;
        }
    }
    static int shadowBatch(ModelDraws draws,int[] order,int count,Object filter) throws ReflectiveOperationException{
        if(order==null || count>order.length || activeOrder!=null)return count;
        ModelInstance[] owners=(ModelInstance[])Fields.instances.get(draws);
        ModelInstance[] originals=(ModelInstance[])Fields.instances.get(facingScene.models);
        Map<Integer,Boolean> depthDone=new HashMap<>();
        int removed=0;
        for(int i=0;i<count;i++){
            int id=order[i];
            boolean mine=(draws.flags(id)&ModelDraws.SELF)!=0;
            ModelInstance owner=owners[id];
            if(owner==null && id<facingScene.models.count())owner=originals[id];
            int player=mine?-1:remoteOwner(remoteShadow,owner);
            Capture c=mine?caster:remoteShadow.get(player);
            if(c==null || !c.owns(owner) || !(boolean)ShadowFields.take.invoke(filter,id))continue;
            if(!depthDone.containsKey(player))depthDone.put(player,depth(draws,owners,player,c));
            if(!depthDone.get(player))continue;
            if(removed==0){
                if(!loggedShadow){
                    loggedShadow=true;
                    System.out.println("[PZA] Avatar shadow pass active");
                }
                if(savedOrder.length<count)savedOrder=new int[count];
                System.arraycopy(order,0,savedOrder,0,count);
                savedCount=count;
                activeOrder=order;
            }
            order[i]=-1;
            removed++;
        }
        if(removed==0)return count;
        int n=0;
        for(int i=0;i<count;i++)if(order[i]>=0)order[n++]=order[i];
        return n;
    }
    public static void restoreBatch(){
        resetItems(heldShadows);heldShadows.clear();
        if(activeOrder==null)return;
        System.arraycopy(savedOrder,0,activeOrder,0,savedCount);
        activeOrder=null;
    }
    private static boolean depth(ModelDraws draws,ModelInstance[] owners,int player,Capture caster) throws IllegalAccessException{
        int id=find(owners,caster.body,draws.count());
        if(id<0)id=find((ModelInstance[])Fields.instances.get(facingScene.models),caster.body,draws.count());
        if(id<0 || ((draws.flags(id)&ModelDraws.SELF)!=0)!=(player<0) || caster.count<1 || caster.count>512)return false;
        int full=((int[])Fields.original.get(draws))[id];
        if(full<0 && !caster.first)full=((int[])Fields.base.get(draws))[id];
        if(full<0)return false;
        int program=glGetInteger(GL_CURRENT_PROGRAM);
        if(program<=0)return false;
        int loc=glGetUniformLocation(program,"uViewProjection");
        if(loc<0)return false;
        glGetUniformfv(program,loc,shadowUniform);
        shadowClip.set(shadowUniform);
        casterWorld.set((float[])Fields.values.get(draws),id*STRIDE);
        if(!casterWorld.isFinite() || Math.abs(casterWorld.determinant3x3())<1e-6f)return false;
        if(casterPose==null || casterPose.capacity()<caster.count*16)casterPose=BufferUtils.createFloatBuffer(caster.count*16);
        expand((float[])Fields.bones.get(draws),full,caster.count,casterPose);
        boolean success=bridge.Main.shadow(player,caster.indices,casterPose,casterWorld,shadowClip,
                facingScene.originX,facingScene.originY,facingScene.originZ);
        if(success)moveItems(draws,owners,player,caster,casterWorld,casterWorld,heldShadows);
        return success;
    }
    private static void light(SceneData scene,float exposure){
        float daylight=active.sun?Math.max(0,scene.sunStrength)*Math.max(0,Math.min(exposure,1)):0;
        bridge.Main.sun(camera,scene.sunX,scene.sunY,scene.sunZ,daylight);
    }

    @Patch(className="viewpoint.models.ModelCapture",methodName="capture")
    public static class Snapshot {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Frame frame,@Patch.Argument(1) ModelSlotRenderData slot,
                                @Patch.Argument(3) boolean self,@Patch.Argument(4) boolean first,
                                @Patch.Return boolean ok) {
            if(ok && ViewpointSupport.active())Main.capture(frame,slot,self && first);
        }
    }

    public static void capture(Frame frame,ModelSlotRenderData slot,boolean first) {
        int id=bridge.Main.player(slot);
        if(id==-2 || slot.modelSlot==null)return;
        try {
            var body=slot.modelSlot.model;
            if(body==null || body.model==null || !(body.model.tag instanceof SkinningData skin))return;
            var parts=Collections.newSetFromMap(new IdentityHashMap<ModelInstance,Boolean>());
            for(ModelInstanceRenderData data:slot.modelData)
                if(data.modelInstance!=null && !bridge.Main.held(data.modelInstance,
                    slot.character.primaryHandModel,slot.character.secondaryHandModel))parts.add(data.modelInstance);
            if(!parts.contains(body))return;
            Capture capture=new Capture(body,parts,bridge.BodyBinding.of(skin),skin.numBones(),id<0 && first,
                slot.character.primaryHandModel,slot.character.secondaryHandModel);
            if(capture.primary!=null || capture.secondary!=null){
                FloatBuffer source=null;
                for(var data:slot.modelData)if(data.modelInstance==body){source=data.matrixPalette;break;}
                if(source!=null)for(var data:slot.modelData)
                    if(data.model!=null && data.model.isStatic)capture.bind(data.modelInstance,data.xfrm,source);
            }
            if(id<0)poses.put(frame.scene,capture);
            else others.computeIfAbsent(frame.scene,k->new java.util.concurrent.ConcurrentHashMap<>()).put(id,capture);
        } catch(RuntimeException | LinkageError e){bridge.Main.fail(id,e);}
    }

    @Patch(className="viewpoint.render.ModelPass",methodName="gbuffer")
    public static class Pass {
        @Patch.OnEnter public static void enter(@Patch.Argument(0) FrameContext context){if(ViewpointSupport.active())Main.begin(context);}
        @Patch.OnExit(onThrowable=Throwable.class) public static void exit(){if(ViewpointSupport.active())Main.end();}
    }
    public static void begin(FrameContext context){
        heldMoves.clear();
        colourRecords(context);
        active=context;
        inGlass=false;replaced.clear();replacedScene=context.scene;
        visible.clear();
        remotePass=others.getOrDefault(context.scene,Map.of());
        showing=attempted=false;
        current=bridge.Main.enabled()?poses.get(context.scene):null;
        if(current==null && bridge.Main.enabled() && recent())current=previous;
    }
    public static void end(){worldRecords();resetItems(heldMoves);showing=attempted=false;active=null;current=null;remotePass=Map.of();visible.clear();}

    @Patch(className="viewpoint.render.ModelPass",methodName="glass")
    public static class Glass {
        @Patch.OnEnter public static void enter(@Patch.Argument(0) FrameContext context){if(ViewpointSupport.active())Main.glassBegin(context);}
        @Patch.OnExit(onThrowable=Throwable.class) public static void exit(){if(ViewpointSupport.active())Main.glassEnd();}
    }
    public static void glassBegin(FrameContext context){
        if(replacedScene==null || context.scene!=replacedScene || replaced.isEmpty())return;
        colourRecords(context);
        active=context;inGlass=true;
        try{
            for(HeldMove move:heldMoves)move.apply(true);
            bridge.Main.glass(context.viewProjection,camera.set(context.eyeX,context.eyeY,context.eyeZ));
        }catch(RuntimeException|LinkageError e){
            if(!glassWarning){
                glassWarning=true;
                System.err.println("[PZA] Viewpoint transparency skipped: "+e);
            }
        }
    }
    public static void glassEnd(){
        worldRecords();
        if(inGlass)resetItems(heldMoves);
        heldMoves.clear();
        inGlass=false;active=null;replaced.clear();replacedScene=null;
    }

    @Patch(className="viewpoint.render.ModelPass",methodName="shown")
    public static class Visibility {
        @Patch.OnEnter(skipOn=true)
        public static boolean enter(@Patch.Argument(0) ModelDraws draws,@Patch.Argument(1) int index){
            return ViewpointSupport.active() && Main.hidden(draws,index);
        }
    }

    static boolean recent(){return previous!=null && System.nanoTime()-lastGood<750000000L;}
    public static boolean hidden(ModelDraws draws,int index){
        if(active==null || (!inGlass && current==null && remotePass.isEmpty()))return false;
        int player=-1;
        try {
            var instances=(ModelInstance[])Fields.instances.get(draws);
            var owner=instances[index];
            if(owner==null)owner=((ModelInstance[])Fields.instances.get(active.scene.models))[index];
            if(inGlass){
                if((draws.flags(index)&ModelDraws.SELF)==0)return remoteOwner(replaced,owner)>=0;
                Capture saved=replaced.get(-1);
                return saved!=null && saved.owns(owner);
            }
            if((draws.flags(index)&ModelDraws.SELF)==0){
                player=remoteOwner(remotePass,owner);
                boolean hand=false;
                if(player<0)for(var entry:remotePass.entrySet()){
                    if(entry.getValue().hand(owner)>=0 && bridge.Main.enabled(entry.getKey())){
                        player=entry.getKey();hand=true;break;
                    }
                }
                if(player<0)return false;
                if(!visible.containsKey(player)){
                    boolean shown=draw(draws,instances,remotePass.get(player),player);
                    visible.put(player,shown);
                    if(shown)replaced.put(player,remotePass.get(player));
                }
                return !hand && visible.get(player);
            }
            if(current==null)return false;
            boolean hand=current.hand(owner)>=0;
            if(!hand && !current.owns(owner)){
                if(!recent() || previous==current || !previous.owns(owner))return false;
                current=previous;
            }
            // This callback runs after Viewpoint has cleared velocity and enabled character stencil.
            if(!attempted){
                attempted=true;
                showing=draw(draws,instances,current,-1);
                if(!showing && recent() && previous.body==current.body)showing=hold(current);
                if(showing)replaced.put(-1,current);
                if(!showing && ++missed==1)System.out.println("[PZA] No usable display pose, keeping original model");
            }
            return !hand && showing;
        } catch(Exception | LinkageError e){bridge.Main.fail(player,e);return false;}
    }
    private static boolean hold(Capture c) throws IllegalAccessException {
        SceneData scene=active.scene;
        camera.set(active.eyeX,active.eyeY,active.eyeZ);
        light(scene,lastLight[3]);
        world.set(lastWorld).translateLocal((float)(previousX-scene.originX),(float)(previousY-scene.originY),(float)(previousZ-scene.originZ));
        return bridge.Main.renderFrame(-1,previous.indices,lastPose,world,active.viewProjection,
            (Matrix4f)Fields.plain.get(active),camera.set(active.eyeX,active.eyeY,active.eyeZ),c.first,
            lastLight[0],lastLight[1],lastLight[2],lastLight[3],scene.originX,scene.originY,scene.originZ)!=null;
    }

    static void expand(float[] data,int base,int count,FloatBuffer out){
        if(base<0 || count<=0 || ((long)base+count)*12>data.length)throw new IllegalArgumentException("Palette bounds");
        out.clear();
        for(int i=0;i<count;i++)out.put(data,(base+i)*12,12).put(0).put(0).put(0).put(1);
        out.flip();
    }

    static int find(ModelInstance[] owners,ModelInstance body,int limit){
        for(int i=0;i<Math.min(limit,owners.length);i++)if(owners[i]==body)return i;
        return -1;
    }

    private static boolean draw(ModelDraws draws,ModelInstance[] owners,Capture c,int player) throws IllegalAccessException {
        int index=find(owners,c.body,draws.count());
        if(index<0)index=find((ModelInstance[])Fields.instances.get(active.scene.models),c.body,draws.count());
        if(index<0 || ((draws.flags(index)&ModelDraws.SELF)!=0)!=(player<0))return false;
        float[] values=(float[])Fields.values.get(draws);
        int at=STRIDE*index, light=at+LIGHT;
        world.set(values,at);
        int base=((int[])Fields.base.get(draws))[index];
        int full=((int[])Fields.original.get(draws))[index];
        if(c.first && full>=0)base=full; // The colour palette may have a collapsed head.
        if(base<0 || !world.isFinite() || Math.abs(world.determinant3x3())<1e-6f || c.count<1 || c.count>512)return false;
        if(palette==null || palette.capacity()<c.count*16)palette=BufferUtils.createFloatBuffer(c.count*16);
        expand((float[])Fields.bones.get(draws),base,c.count,palette);
        camera.set(active.eyeX,active.eyeY,active.eyeZ);
        SceneData scene=active.scene;
        light(scene,values[light+3]);
        Matrix4f original=new Matrix4f(world);
        Vector3f actual=bridge.Main.renderFrame(player,c.indices,palette,world,active.viewProjection,
            (Matrix4f)Fields.plain.get(active),camera,c.first,values[light],values[light+1],
            values[light+2],values[light+3],scene.originX,scene.originY,scene.originZ);
        if(actual!=null)moveItems(draws,owners,player,c,original,world,heldMoves);
        if(player>=0)return actual!=null;
        if(actual!=null){
            previous=c;
            lastGood=System.nanoTime();
            lastWorld.set(original);
            previousX=scene.originX;previousY=scene.originY;previousZ=scene.originZ;
            if(lastPose==null || lastPose.capacity()<palette.limit())lastPose=BufferUtils.createFloatBuffer(palette.limit());
            lastPose.clear().put(palette.duplicate()).flip();
            System.arraycopy(values,light,lastLight,0,4);
        }
        if(actual!=null && (c.first?!loggedFirst:!logged)){
            if(c.first)loggedFirst=true;else logged=true;
            System.out.println("[PZA] Display pose, first="+c.first+" bones="+c.count+" eye="+actual+" camera="+camera);
        }
        return actual!=null;
    }
}
