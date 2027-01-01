package bridge;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import me.zed_0xff.zombie_buddy.Patch;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;

public final class Preview {
    private static final int N=800;
    public static void main(String[] args) throws Exception {
        int hooks=0;
        for(Class<?> api:new Class<?>[]{Main.class,pzaview.Main.class}){
            for(Class<?> patch:api.getDeclaredClasses()){
                Patch ann=patch.getAnnotation(Patch.class);
                if(ann==null)continue;
                Class<?> owner=Class.forName(ann.className(),false,api.getClassLoader());
                List<Method> matches=Arrays.stream(owner.getDeclaredMethods()).filter(m->m.getName().equals(ann.methodName())).toList();
                if(matches.size()!=1)throw new AssertionError(ann.methodName());
                Method target=matches.get(0);
                for(Method advice:patch.getDeclaredMethods())for(Parameter param:advice.getParameters()){
                    var arg=param.getAnnotation(Patch.Argument.class);
                    if(arg!=null && target.getParameterTypes()[arg.value()]!=param.getType())throw new AssertionError(advice);
                    if(param.isAnnotationPresent(Patch.Return.class) && target.getReturnType()!=param.getType())throw new AssertionError(advice);
                    if(param.isAnnotationPresent(Patch.This.class) && !param.getType().isAssignableFrom(owner))throw new AssertionError(advice);
                }
                hooks++;
                System.out.println("Matched "+owner.getSimpleName()+"."+ann.methodName());
            }
        }
        if(hooks!=10)throw new AssertionError("Missing hooks");
        Pack p=Pack.load(Path.of(args[0]));
        Map<String,Integer> ids=new LinkedHashMap<>();
        Rig.bind.keySet().stream().sorted().forEach(key->ids.put(key,ids.size()));
        Rig rig=new Rig(p,ids);
        FloatBuffer palette=BufferUtils.createFloatBuffer(16*ids.size());
        System.out.printf("%s: %d bones, %d links, %d colliders, %d vertices, %d triangles, %d textures%n",
            p.name,p.nodes.length,p.joints,p.shapes.length,p.vertices,p.triangles,p.images.length);
        if(!glfwInit())throw new IllegalStateException("GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long win=glfwCreateWindow(N,N,"PZ Avatar",0,0);
        if(win==0)throw new IllegalStateException("GL context");
        glfwMakeContextCurrent(win);
        GL.createCapabilities();
        glViewport(0,0,N,N);
        Renderer renderer=new Renderer();
        long time=1000000000L;
        int checks=0;
        for(int frame=0;frame<=120;frame++){
            float swing=(float)Math.sin(frame*Math.PI/120);
            for(var entry:ids.entrySet()){
                String key=entry.getKey();
                boolean arm=key.contains("Arm")||key.contains("Forearm")||key.contains("Hand");
                boolean left=key.contains("_L_");
                Vector3f anchor=Rig.bind.get("Bip01_"+(left?"L":"R")+"_UpperArm");
                Matrix4f m=new Matrix4f();
                if(arm){
                    m.translate(anchor).rotateZ((left?-1:1)*swing*1.2f).translate(-anchor.x,-anchor.y,-anchor.z);
                    if(!key.contains("UpperArm")){
                        Vector3f elbow=Rig.bind.get("Bip01_"+(left?"L":"R")+"_Forearm");
                        m.translate(elbow).rotateY((left?1:-1)*swing*1.3f).translate(-elbow.x,-elbow.y,-elbow.z);
                    }
                }
                if(key.endsWith("Head"))m.translate(0,.825f,0).rotateY(swing*.53f).translate(0,-.825f,0);
                m.transpose().get(entry.getValue()*16,palette);
            }
            rig.update(palette,time); time+=16666667;
            for(int i=0;i<p.nodes.length;i++){
                if(!rig.pose[i].isFinite())throw new AssertionError("bad pose "+i);
                if(p.links[i]==null)continue;
                Vector3f tip=rig.pose[i].transformPosition(p.links[i].tip(),new Vector3f());
                if(tip.distance(rig.pos[i])>.0002f)throw new AssertionError("tip "+i+" error "+tip.distance(rig.pos[i]));
                checks++;
            }
            if(frame==0 || frame==60){
                Matrix4f front=new Matrix4f().ortho(-.585f,.585f,-.585f,.585f,.01f,5)
                    .lookAt(0,.49f,-2,0,.49f,0,0,1,0);
                save(args[1]+"/pose"+frame+".png",renderer,rig,front,false);
                if(frame==60){
                    Matrix4f iso=new Matrix4f().ortho(-.56f,.56f,-.56f,.56f,.01f,5)
                        .lookAt(-1.35f,1.64f,-1.35f,0,.48f,0,0,1,0);
                    save(args[1]+"/iso.png",renderer,rig,iso,false);
                    Vector3f eye=rig.eye(new Vector3f());
                    Matrix4f view=new Matrix4f().perspective(1.38f,1,.015f,5)
                        .lookAt(eye,eye.add(0,-1,-.48f,new Vector3f()),new Vector3f(0,1,0));
                    save(args[1]+"/first.png",renderer,rig,view,true);
                    System.out.println("Animated eye "+eye);
                    Vector3f target=new Vector3f(.18f,1.32f,-.11f);
                    System.setProperty("user.home",args[1]+"/test-home");
                    Path file=Path.of(System.getProperty("user.home"),"Zomboid","AvatarBridge","active.pza");
                    Files.createDirectories(file.getParent());
                    Files.copy(Path.of(args[0]),file,StandardCopyOption.REPLACE_EXISTING);
                    Main.main(new String[0]);
                    Vector3f placed=Main.renderView(ids,palette,new Matrix4f().scaling(-1.5f,1.5f,1.5f),view,target,true,1,1,1,true);
                    if(placed==null || placed.distance(target)>.00001f)throw new AssertionError("eye alignment");
                    System.out.println("Eye error "+placed.distance(target));
                }
            }
        }
        System.out.println("PASS: "+checks+" link frame checks");
        glfwDestroyWindow(win);
        glfwTerminate();
    }
    static void save(String path,Renderer r,Rig rig,Matrix4f clip,boolean first) throws Exception {
        glClearColor(.34f,.39f,.45f,1);
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        ByteBuffer clear=BufferUtils.createByteBuffer(4);
        glReadPixels(0,0,1,1,GL_RGBA,GL_UNSIGNED_BYTE,clear);
        r.draw(rig,clip,new Matrix4f(),first,first,.5f,1,.65f,.65f,.65f,true);
        ByteBuffer b=BufferUtils.createByteBuffer(N*N*4);
        glReadPixels(0,0,N,N,GL_RGBA,GL_UNSIGNED_BYTE,b);
        int err=glGetError();
        if(err!=GL_NO_ERROR)throw new AssertionError("GL "+err);
        BufferedImage out=new BufferedImage(N,N,BufferedImage.TYPE_INT_RGB);
        int drawn=0, background=((clear.get(0)&255)<<16)|((clear.get(1)&255)<<8)|(clear.get(2)&255);
        for(int y=0;y<N;y++)for(int x=0;x<N;x++){
            int rgb=((b.get()&255)<<16)|((b.get()&255)<<8)|(b.get()&255);
            b.get();
            if(rgb!=background)drawn++;
            out.setRGB(x,N-1-y,rgb);
        }
        System.out.println(path+" pixels="+drawn);
        if(drawn<500)throw new AssertionError("empty");
        ImageIO.write(out,"png",new File(path));
    }
}
