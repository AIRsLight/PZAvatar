package pzaview;
import static org.lwjgl.opengl.GL33.*;
import static org.lwjgl.glfw.GLFW.*;
import java.util.*;
import java.lang.reflect.*;
import java.nio.*;
import java.nio.file.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import zombie.ui.UI3DModel;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.skinnedmodel.advancedanimation.AnimatedModel;
import zombie.core.skinnedmodel.model.*;
import se.krka.kahlua.j2se.KahluaTableImpl;

public class InventoryFixture {
    static Field field(Class<?> type,String name)throws Exception {
        var f=type.getDeclaredField(name);f.setAccessible(true);return f;
    }
    // Inert fixtures without a game world, streamed mesh or game saves.
    public static <T> T fixture(Class<T> type)throws Exception{
        Class<?> factory=Class.forName("sun.reflect.ReflectionFactory");
        Object instance=factory.getMethod("getReflectionFactory").invoke(null);
        Constructor<?> c=(Constructor<?>)factory.getMethod("newConstructorForSerialization",Class.class,Constructor.class)
            .invoke(instance,type,Object.class.getConstructor());
        return type.cast(c.newInstance());
    }
    public static void main(String[] args)throws Exception {
        System.setProperty("user.home",args[0]);
        bridge.Main.main(new String[0]);
        if(!glfwInit())throw new AssertionError();
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        glfwWindowHint(GLFW_SAMPLES,4);
        int w=448,h=800;
        long win=glfwCreateWindow(w,h,"Inventory",0,0);
        glfwMakeContextCurrent(win);
        GL.createCapabilities();
        var proto=new KahluaTableImpl(new HashMap<>());
        var table=new KahluaTableImpl(new HashMap<>());
        table.setMetatable(proto);
        proto.rawset("Type","ViewpointInvAvatar");
        var ui=new UI3DModel(table);
        AnimatedModel model=(AnimatedModel)field(UI3DModel.class,"animatedModel").get(ui);
        var player=fixture(IsoPlayer.class);
        IsoPlayer.players[0]=player;
        field(AnimatedModel.class,"character").set(model,player);
        System.out.printf("type=%s local=%s index=%d scale=%.4f%n",Inventory.isAvatar(ui.getTable()),player.isLocalPlayer(),player.getPlayerNum(),model.getScale());
        if(!player.isLocalPlayer()||player.getPlayerNum()!=0)throw new AssertionError("fixture");
        var rig=Class.forName("bridge.Rig");
        var ids=new HashMap<String,Integer>();
        var binds=(Map<String,?>)field(rig,"bind").get(null);
        binds.keySet().stream().sorted().forEach(key->ids.put(key,ids.size()));
        var poses=Collections.nCopies(ids.size(),new org.lwjgl.util.vector.Matrix4f());
        var parents=new ArrayList<>(Collections.nCopies(ids.size(),0));parents.set(0,-1);
        var skin=new SkinningData(new HashMap<>(),poses,poses,poses,parents,ids);
        var item=new AnimatedModel.AnimatedModelInstanceRenderData();
        item.modelInstance=new ModelInstance();
        item.modelInstance.model=fixture(Model.class);
        item.modelInstance.model.tag=skin;
        item.model=item.modelInstance.model;
        item.matrixPalette=BufferUtils.createFloatBuffer(16*ids.size());
        for(var e:ids.entrySet()){
            String key=e.getKey();boolean left=key.contains("_L_");
            var m=new Matrix4f();
            if(key.contains("Arm")||key.contains("Forearm")||key.contains("Hand")){
               var pivot=(org.joml.Vector3f)binds.get("Bip01_"+(left?"L":"R")+"_UpperArm");
               m.translate(pivot).rotateZ((left?-1:1)*1.33f).translate(-pivot.x,-pivot.y,-pivot.z);
            }
            m.transpose().get(e.getValue()*16,item.matrixPalette);
        }
        var states=(AnimatedModel.StateInfo[])field(AnimatedModel.class,"stateInfos").get(model);
        System.out.println("states="+states.length+" sprite="+SpriteRenderer.instance);
        if(SpriteRenderer.instance==null)throw new AssertionError("missing renderer");
        int slot=SpriteRenderer.instance.getRenderStateIndex();
        for(var state:states){
            if(state==null)continue;
            for(String name:List.of("instData","readyData"))((List)field(AnimatedModel.StateInfo.class,name).get(state)).add(item);
            field(AnimatedModel.StateInfo.class,"modelInstance").set(state,item.modelInstance);
        }
        System.out.println("slot="+slot+" body="+Inventory.body(List.of(item)));
        var core=Core.getInstance();
        float width=25f*w/h;
        var projection=new Matrix4f().ortho(-width,width,-25,25,-100,100).scale(-45.254834f,45.254834f,45.254834f);
        core.projectionMatrixStack.push(projection);
        glViewport(0,0,w,h);
        ByteBuffer colors=BufferUtils.createByteBuffer(w*h*4);
        for(int frame=0;frame<3;frame++){
            field(AnimatedModel.class,"ready").setBoolean(model,frame!=1);
            float a=(float)Math.PI+frame*.84f;
            core.modelViewMatrixStack.push(new Matrix4f().rotateY(a).translate(0,-.5f,0));
            glClearColor(.235f,.265f,.30f,1);
            glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
            Main.bindInventory(ui);
            if(!Main.drawInventory(model))throw new AssertionError("inventory failed");
            glReadPixels(0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,colors);
            var out=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
            int drawn=0,bg=colors.getInt(0);
            int minX=w,maxX=0,minY=h,maxY=0;
            for(int y=0;y<h;y++)for(int x=0;x<w;x++){
                int p=(x+y*w)*4;
                if(colors.getInt(p)!=bg){drawn++;minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);}
                out.setRGB(x,h-1-y,((colors.get(p)&255)<<16)|((colors.get(p+1)&255)<<8)|(colors.get(p+2)&255));
            }
            if(drawn<10000 || glGetError()!=GL_NO_ERROR)throw new AssertionError("pixels "+drawn);
            ImageIO.write(out,"png",Path.of(args[1],"inventory"+frame+".png").toFile());
            System.out.printf("Inventory view %d draws %d px; x=%d..%d y=%d..%d%n",frame,drawn,minX,maxX,minY,maxY);
            if(minX<6 || minY<6 || maxX>w-7 || maxY>h-7)throw new AssertionError("clipped");
            core.modelViewMatrixStack.pop();
        }
        proto.rawset("Type","ISUI3DModel");
        Main.bindInventory(ui);
        if(Main.drawInventory(model))throw new AssertionError("unrelated controlled");
        proto.rawset("Type","ViewpointInvAvatar");
        IsoPlayer.players[0]=null;
        Main.bindInventory(ui);
        if(Main.drawInventory(model))throw new AssertionError("nonlocal controlled");
        System.out.println("PASS UI local, current/cached poses, type and non-local exclusion");
        glfwDestroyWindow(win);glfwTerminate();
    }
}
