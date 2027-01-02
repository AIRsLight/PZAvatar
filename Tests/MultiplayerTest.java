package bridge;

import java.util.*;
import java.nio.*;
import java.nio.file.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.joml.Matrix4f;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import static bridge.DisplayTest.*;
import viewpoint.render.*;
import zombie.core.skinnedmodel.model.ModelInstance;

public final class MultiplayerTest {
    @SuppressWarnings("unchecked")
    public static void main(String[] args)throws Exception{
        System.setProperty("user.home",args[0]);
        Main.main(new String[0]);
        var a=Avatars.self;
        if(a.fx==null || !a.fx.graph.byName.containsKey("clothes") || !a.asset.pack.name.equals("Sophina 4")){
            System.out.println("Multiplayer appearance fixture requires Sophina 4");
            return;
        }
        var g=a.fx.graph;
        check(g.bits==205 && g.network.length==65,"SDK cost");
        String key=a.asset.key;
        int clothes=g.byName.get("clothes"),hair=g.byName.get("Patsun"),privateId=g.byName.get("EarOFF");
        check(Controls.command("set",privateId,1),"local property");
        var sender=new Animation(a.asset.pack,true);
        int glasses=g.byName.get("眼镜");
        check(Controls.command("set",glasses,1),"local accessory");
        sender.set(glasses,1,false);
        sender.set(clothes,3,false);sender.set(hair,.5f,false);
        sender.set(privateId,1,false);
        String payload=Sync.encode(sender);
        check(payload.length()==52 && Sync.valid(key,g.schema,payload),"packet");
        check(Controls.remote(23,"Guest",key,g.schema,payload),"remote");
        var other=Avatars.actor(23);
        check(other!=null && other.asset==a.asset && other.fx!=a.fx,"shared immutable asset");
        check(a.fx.get("clothes")==0 && other.fx.get("clothes")==3 && other.fx.get("EarOFF")==0,"privacy and independence");
        check(other.fx.get("IsLocal")==0 && a.fx.get("IsLocal")==1,"locality");
        check(Math.abs(other.fx.get("Patsun")-.5f)<.004f,"float precision");
        check(!Controls.remote(23,"Guest",key,"f".repeat(33),"00".repeat(33)),"oversized");
        check(!Controls.remote(23,"Guest",key,"b".repeat(257),"00".repeat(32)),"bit budget");
        check(!Controls.remote(23,"Guest",key,g.schema,payload+"00"),"trailing values");
        check(!Controls.remote(23,"Guest",key,"i","ff"),"schema mismatch");
        check(Avatars.actor(23)==other && other.fx.get("clothes")==3,"retained valid state");
        check(Sync.valid(key,"f".repeat(32),"00".repeat(32)) && Sync.valid(key,"b".repeat(256),"00".repeat(32)),"limit");
        check(!Sync.valid(key,"bf","0001") && !Sync.valid(key,"b","02"),"float and padding");
        check(Controls.command("set",privateId,0),"private reset");

        check(glfwInit(),"GLFW");glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long window=glfwCreateWindow(SIZE,SIZE,"Network",0,0);
        glfwMakeContextCurrent(window);GL.createCapabilities();atlas();
        var ids=new TreeMap<String,Integer>();
        Rig.bind.keySet().stream().sorted().forEach(s->ids.put(s,ids.size()));
        int count=ids.size();
        FloatBuffer bones=BufferUtils.createFloatBuffer(count*16);
        for(var e:ids.entrySet()){
            String k=e.getKey();
            boolean l=k.contains("_L_");
            var pivot=Rig.bind.get(l?"Bip01_L_UpperArm":"Bip01_R_UpperArm");
            Matrix4f m=new Matrix4f();
            if(k.endsWith("Arm")||k.endsWith("Forearm")||k.endsWith("Hand"))
                m.translate(pivot).rotateZ(l?-1.23f:1.23f).translate(-pivot.x,-pivot.y,-pivot.z);
            m.transpose().get(e.getValue()*16,bones);
        }
        var here=new ModelInstance();var there=new ModelInstance();
        var coat=new ModelInstance();var top=new ModelInstance();var held=new ModelInstance();
        held.parentBoneName="Bip01_L_Hand";
        var child=new ModelInstance();child.parent=held;
        var offhand=new ModelInstance();
        check(Main.handSide(child,held,offhand,ids)==0,"primary item follows selected hand bone");
        check(Main.handSide(held,null,null,ids)<0,"unrelated items untouched");
        offhand.parentBone=ids.get("Bip01_R_Hand");
        check(Main.handSide(offhand,held,offhand,ids)==1,"secondary attachment by bone id");
        var row=new zombie.core.skinnedmodel.model.ModelInstanceRenderData();
        Matrix4f rigid=new Matrix4f().translation(.2f,.05f,.11f).rotateY(.37f).transpose();
        row.xfrm.set(rigid);
        var shift=new org.joml.Vector3f(.04f,-.03f,.01f);
        Main.placeItem(row,shift,1.5f);
        check(new Matrix4f(row.xfrm).transpose().getTranslation(new org.joml.Vector3f()).distance(
                new org.joml.Vector3f(.26f,.005f,.125f))<.000001f,"isometric grip translation");
        Main.finishItem(row);
        check(row.xfrm.equals(rigid),"restore game transform");
        var nearby=new ModelInstance();
        var ctor=Class.forName("pzaview.Main$Capture").getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        SceneData scene=new SceneData();
        var local=(Map<SceneData,Object>)field(pzaview.Main.class,"poses").get(null);
        var remotes=(Map<SceneData,Map<Integer,Object>>)field(pzaview.Main.class,"others").get(null);
        local.put(scene,ctor.newInstance(here,Set.of(here,coat),ids,count,false,null,null,null));
        remotes.put(scene,Map.of(23,ctor.newInstance(there,Set.of(there,top),ids,count,false,held,null,null)));
        var ctx=new FrameContext();ctx.scene=scene;
        ctx.viewProjection.ortho(-.59f,.59f,-.59f,.59f,.01f,5).lookAt(0,.49f,-2,0,.49f,0,0,1,0);
        ((Matrix4f)field(FrameContext.class,"plainViewProjection").get(ctx)).set(ctx.viewProjection);
        ModelDraws draws=new ModelDraws();
        int base=draws.palette(bones,count);
        for(var owner:new ModelInstance[]{coat,here,top,there,held,nearby,child}){
            int i=draws.add(null,owner,null,new Matrix4f(),base,base,0,
                ModelDraws.COLOUR|ModelDraws.MOTION|((owner==coat||owner==here)?ModelDraws.SELF:0));
            draws.light(i,.69f,.73f,.8f,1);
        }
        float[] pose=(float[])field(ModelDraws.class,"values").get(draws);
        for(int frame=0;frame<8;frame++){
            float x=.29f-.003f*frame;
            pose[68+12]=x;pose[68*3+12]=-x;
            glClearColor(0,0,0,0);glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
            pzaview.Main.prepare(null,scene);
            pzaview.Main.begin(ctx);
            for(int i=0;i<7;i++)check(pzaview.Main.hidden(draws,i)==(i<4),"visibility "+i);
            var delta=other.view.humanoid.gripDelta[0];
            check(delta.length()>.01f,"nonzero wrist adjustment");
            for(int i:new int[]{4,6}){
                int at=68*i+12;
                check(new org.joml.Vector3f(pose[at],pose[at+1],pose[at+2]).distance(delta)<.000001f,"Viewpoint grip "+i);
            }
            check(pose[5*68+12]==0 && pose[5*68+13]==0,"bystander untouched");
            pzaview.Main.end();read(0);
            check(pose[4*68+12]==0 && pose[6*68+13]==0,"opaque grip restored");
            int left=0,right=0;
            BufferedImage shot=new BufferedImage(SIZE,SIZE,BufferedImage.TYPE_INT_RGB);
            for(int i=0;i<SIZE*SIZE;i++){
                int rgb=0x293541;
                if(pixels.get(i*4+3)>.01f){
                    if(i%SIZE<SIZE/2)left++;else right++;
                    rgb=0;
                    for(int j=0;j<3;j++)rgb=(rgb<<8)|Math.round(255*Math.min(1,pixels.get(i*4+j)));
                }
                shot.setRGB(i%SIZE,SIZE-1-i/SIZE,rgb);
            }
            check(left>4500 && right>4500 && Math.abs(right-left)>120,"independent silhouettes "+left+" "+right);
            if(frame==7)ImageIO.write(shot,"png",Path.of(args[0],"players.png").toFile());
            if(frame>1){
                read(3);
                int plus=0,minus=0;
                for(int i=0;i<SIZE*SIZE;i++){
                    if(pixels.get(i*4+3)>.5f && pixels.get(i*4)>.0002f)plus++;
                    if(pixels.get(i*4+3)>.5f && pixels.get(i*4)<-.0002f)minus++;
                }
                check(plus>3000 && minus>3000,"separate motion "+plus+" "+minus);
            }
            glClearColor(0,0,0,0);
            glClear(GL_COLOR_BUFFER_BIT);
            glClearBufferfv(GL_COLOR,1,new float[]{1,1,1,1});
            glEnable(GL_BLEND);
            glDepthMask(false);
            org.lwjgl.opengl.GL40.glBlendFunci(0,GL_ONE,GL_ONE);
            org.lwjgl.opengl.GL40.glBlendFunci(1,GL_ZERO,GL_ONE_MINUS_SRC_COLOR);
            org.lwjgl.opengl.GL40.glBlendFunci(2,GL_ONE,GL_ONE);
            pzaview.Main.glassBegin(ctx);
            for(int i=0;i<7;i++)check(pzaview.Main.hidden(draws,i)==(i<4),"glass visibility "+i);
            check(Math.abs(pose[4*68+13]-delta.y)<.000001f,"glass grip position");
            pzaview.Main.glassEnd();
            check(pose[4*68+13]==0 && pose[6*68+12]==0,"glass grip restored");
            read(1);
            int l=0,r=0;
            for(int j=0;j<SIZE*SIZE;j++)if(pixels.get(j*4)<.999f){
                if(j%SIZE<SIZE/2)l++;else r++;
            }
            if(frame==0)System.out.println("VP transparent fragments: "+l+" / "+r);
            check(l>0 && r>0,"empty transparent pass "+l+"/"+r);
            check(!glGetBoolean(GL_DEPTH_WRITEMASK) && glIsEnabled(GL_BLEND),"glass state");
            glDisable(GL_BLEND);glDepthMask(true);glBlendFunc(GL_ONE,GL_ZERO);
        }
        check(!Controls.remote(23,"Guest","0".repeat(64),g.schema,payload),"missing pack");
        pzaview.Main.begin(ctx);
        check(!pzaview.Main.hidden(draws,2) && !pzaview.Main.hidden(draws,3),"fallback");
        pzaview.Main.end();
        check(Controls.remote(23,"Guest",key,g.schema,payload),"return");
        check(Controls.remote(23,"Guest","none","-","-") && !Main.enabled(23),"vanilla");
        check(Controls.remote(23,"Guest",key,g.schema,payload),"return 2");
        Avatars.tick(System.nanoTime()+20000000000L,false);
        check(!Main.enabled(23),"disconnected");
        glfwDestroyWindow(window);glfwTerminate();
        System.out.println("PASS: two Viewpoint avatars, independent selection, opaque and glass passes, bit cap, privacy, motion, held items, fallback and expiry");
    }
}
