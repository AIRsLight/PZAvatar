package bridge;

import static bridge.DisplayTest.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import viewpoint.render.*;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.skinnedmodel.ModelManager;
import zombie.core.skinnedmodel.model.*;
import static pzaview.InventoryFixture.fixture;

/** A frozen Viewpoint scene can span several selections without a fresh slot capture. */
public final class AvatarSwitchTest {
    private static void returnToIso(IsoPlayer player,ModelInstance body,FloatBuffer bones)throws Exception{
        var slot=new ModelSlotRenderData();
        slot.character=player;
        slot.modelSlot=fixture(ModelManager.ModelSlot.class);
        slot.alpha=slot.finalScale=1;
        field(ModelSlotRenderData.class,"ready").setBoolean(slot,true);
        var good=new ModelInstanceRenderData();
        good.modelInstance=body;good.model=body.model;good.matrixPalette=bones;
        var bad=new ModelInstanceRenderData();
        bad.modelInstance=new ModelInstance();bad.modelInstance.character=player;
        bad.modelInstance.model=bad.model=fixture(Model.class);
        var skin=(SkinningData)body.model.tag;
        var ids=new HashMap<>(skin.boneIndices);
        ids.remove("Bip01_Spine1");
        bad.model.tag=new SkinningData(new HashMap<>(),skin.bindPose,skin.inverseBindPose,skin.boneOffset,skin.skeletonHierarchy,ids);
        bad.matrixPalette=bones;
        slot.modelSlot.model=bad.modelInstance;
        slot.modelData.add(bad);
        var selected=Avatars.self;
        var core=Core.getInstance();
        core.projectionMatrixStack.push(new Matrix4f().ortho(-.7f,.7f,-.7f,.7f,-5,5));
        core.modelViewMatrixStack.push(new Matrix4f().translation(0,-.5f,0));
        try{
            selected.lastView=System.nanoTime();
            glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
            check(Main.draw(slot,bad) && selected.iso==null,"did not reuse recent Viewpoint pose");
            read(0);
            int drawn=0;
            for(int j=0;j<SIZE*SIZE;j++)if(pixels.get(j*4+3)!=0)drawn++;
            check(drawn>1500,"empty transition frame");
            selected.lastView=System.nanoTime()-1000000000L;
            check(!Main.draw(slot,bad),"reused expired Viewpoint pose");
            check(Main.enabled() && Avatars.self==selected,"incomplete iso skeleton disabled the selected avatar");
            slot.modelData.add(good);
            check(Main.body(slot,slot.getModelData())==good,"preferred incomplete slot over full body");
            check(Main.draw(slot,good) && selected.iso!=null,"valid iso body did not resume");
            slot.modelData.remove(good);
            check(Main.draw(slot,bad) && Main.enabled(),"lost last usable iso pose");
            slot.modelData.add(good);
            check(Main.draw(slot,good) && Main.enabled(),"iso did not recover");
        }finally{
            core.modelViewMatrixStack.pop();core.projectionMatrixStack.pop();
        }
    }
    static void select(int index)throws Exception{
        check(Controls.command("select",index,0),"select");
        long until=System.nanoTime()+15000000000L;
        while(!Avatars.loading().isEmpty()){
            check(System.nanoTime()<until,"load timeout");
            // A world-free render fixture has no clothing inventory to sample.
            Avatars.tick(System.nanoTime(),true);
            Thread.sleep(1);
        }
        check(Avatars.selected()==index,"wrong menu entry "+Avatars.message);
        if(index>=0)Avatars.self.updated=Long.MAX_VALUE;
    }
    static int frame(FrameContext context,ModelDraws display,int index){
        glClearColor(0,0,0,0);
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        pzaview.Main.begin(context);
        try{
            check(pzaview.Main.hidden(display,0)==(index>=0),"vanilla coat after selecting "+index);
            check(pzaview.Main.hidden(display,1)==(index>=0),"vanilla body after selecting "+index);
            check(!pzaview.Main.hidden(display,2),"handheld hidden");
            check(!pzaview.Main.hidden(display,3),"unrelated model hidden");
        }finally{pzaview.Main.end();}
        pzaview.Main.glassBegin(context);
        check(pzaview.Main.hidden(display,1)==(index>=0),"glass");
        pzaview.Main.glassEnd();
        read(0);
        int pixelsDrawn=0;
        for(int j=0;j<SIZE*SIZE;j++)if(pixels.get(j*4+3)!=0)pixelsDrawn++;
        check(index<0?pixelsDrawn==0:pixelsDrawn>1500,"unexpected silhouette "+pixelsDrawn);
        if(index>=0)check(Avatars.self.view!=null && Avatars.self.view.pack==Avatars.self.asset.pack,"wrong renderer");
        return pixelsDrawn;
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory(Path.of(args[0]),"switch-");
        Files.writeString(dir.resolve("selection.txt"),"none");
        for(int i=1;i<=2;i++){
            Files.copy(Path.of(args[i]),dir.resolve(i+".pza"));
            if(args.length==5)Files.copy(Path.of(args[2+i]),dir.resolve(i+".pzam"));
        }
        Avatars.open(dir);
        check(Avatars.count()==2 && Avatars.self==null,"gallery");
        check(glfwInit(),"GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long win=glfwCreateWindow(SIZE,SIZE,"Switch",0,0);
        glfwMakeContextCurrent(win);GL.createCapabilities();atlas();
        try{
            var ids=new HashMap<String,Integer>();
            Rig.bind.keySet().stream().sorted().forEach(s->ids.put(s,ids.size()));
            int count=ids.size();
            FloatBuffer bones=BufferUtils.createFloatBuffer(count*16);
            for(int i=0;i<count;i++)new Matrix4f().get(i*16,bones);
            var matrices=Collections.nCopies(count,new org.lwjgl.util.vector.Matrix4f());
            var parents=new ArrayList<>(Collections.nCopies(count,0));parents.set(0,-1);
            var skin=new SkinningData(new HashMap<>(),matrices,matrices,matrices,parents,ids);
            var player=fixture(IsoPlayer.class);
            field(IsoPlayer.class.getMethod("getECSComponentMap").getDeclaringClass(),"ecsComponentMap").set(player,new HashMap<>());
            IsoPlayer.players[0]=player;
            var context=new FrameContext();context.scene=new SceneData();
            context.viewProjection.ortho(-.70f,.70f,-.70f,.70f,.01f,5).lookAt(0,.49f,-2,0,.49f,0,0,1,0);
            ((Matrix4f)field(FrameContext.class,"plainViewProjection").get(context)).set(context.viewProjection);
            var raw=context.scene.models;
            var body=new ModelInstance();body.character=player;body.model=fixture(Model.class);body.model.tag=skin;
            var coat=new ModelInstance();coat.parent=body;
            var held=new ModelInstance();held.parent=body;held.parentBoneName="Bip01_Prop1";
            var other=new ModelInstance();other.character=fixture(IsoPlayer.class);other.model=body.model;
            int base=raw.palette(bones,count);
            for(var owner:new ModelInstance[]{coat,body,held,other}){
                int i=raw.add(null,owner,null,new Matrix4f(),base,base,0,ModelDraws.SELF|ModelDraws.COLOUR);
                raw.light(i,1,1,1,1);
            }
            var blended=draws(null,null,null,null,0,bones,count);
            int[] silhouettes=new int[2];
            for(int i:new int[]{-1,0,1,0,-1,1,1,0}){
                select(i);
                if(i>=0 && args.length==5)check(Avatars.self.motion.count()>0,"companion not loaded");
                pzaview.Main.prepare(null,context.scene);
                int a=frame(context,blended,i),b=frame(context,raw,i);
                check(a==b,"different raw and interpolated silhouettes "+a+" vs "+b);
                if(i>=0){
                    check(Avatars.self.player==player,"new avatar detached from player");
                    silhouettes[i]=a;
                    var replacement=new ModelInstance();replacement.character=player;replacement.model=body.model;
                    var owners=(ModelInstance[])field(ModelDraws.class,"instances").get(raw);
                    owners[1]=replacement;
                    held.parent=replacement;coat.parent=replacement;
                    field(pzaview.Main.class,"lastGood").setLong(null,0);
                    pzaview.Main.prepare(null,context.scene);
                    frame(context,blended,i);
                }
            }
            check(silhouettes[0]!=silhouettes[1],"same silhouette for different avatars");
            returnToIso(player,body,bones);
            pzaview.Main.prepare(null,context.scene);
            frame(context,raw,0);
            System.out.println("PASS frozen Viewpoint scene, eight selections, raw and interpolated draws "+Arrays.toString(silhouettes));
        }finally{
            IsoPlayer.players[0]=null;
            glfwDestroyWindow(win);glfwTerminate();
        }
    }
}
