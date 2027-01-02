package pzaview;

import static org.lwjgl.opengl.GL33.*;
import static org.lwjgl.glfw.GLFW.*;
import java.nio.*;
import java.lang.reflect.*;
import java.util.*;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import viewpoint.render.ModelDraws;
import viewpoint.render.SceneData;
import viewpoint.platform.GlProgram;
import zombie.core.skinnedmodel.model.ModelInstance;

public class ShadowTest {
    private static final int SIZE=384;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static Field field(Class<?> c,String name)throws Exception{
        Field f=c.getDeclaredField(name); f.setAccessible(true);return f;
    }
    private static int program(){
        int vs=glCreateShader(GL_VERTEX_SHADER);
        glShaderSource(vs,"#version 330\nuniform mat4 uViewProjection;void main(){gl_Position=uViewProjection*vec4(1);}");
        glCompileShader(vs);
        int fs=glCreateShader(GL_FRAGMENT_SHADER);
        glShaderSource(fs,"#version 330\nvoid main(){}");
        glCompileShader(fs);
        int p=glCreateProgram();glAttachShader(p,vs);glAttachShader(p,fs);glLinkProgram(p);
        check(glGetProgrami(p,GL_LINK_STATUS)!=0,"link");
        return p;
    }
    @SuppressWarnings("unchecked")
    public static void main(String[] args)throws Exception{
        System.setProperty("user.home",args[0]);
        bridge.Main.main(new String[0]);
        check(bridge.Main.enabled(),"pack");
        check(glfwInit(),"glfw");glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long window=glfwCreateWindow(SIZE,SIZE,"Depth",0,0);
        check(window!=0,"window");
        glfwMakeContextCurrent(window);GL.createCapabilities();
        var scene=new SceneData();
        var body=new ModelInstance();
        var coat=new ModelInstance();
        var hand=new ModelInstance();
        var other=new ModelInstance();
        hand.parent=body;
        var ids=new HashMap<String,Integer>();
        Map<String,?> binds=(Map<String,?>)field(Class.forName("bridge.Rig"),"bind").get(null);
        binds.keySet().stream().sorted().forEach(k->ids.put(k,ids.size()));
        var constructor=Class.forName("pzaview.Main$Capture").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        var captures=(Map<SceneData,Object>)field(Main.class,"poses").get(null);
        captures.put(scene,constructor.newInstance(body,Set.of(body,coat),ids,ids.size(),true,hand,null,null));
        var draws=scene.models;
        float[] modelValues;
        var bones=BufferUtils.createFloatBuffer(ids.size()*16);
        for(int i=0;i<ids.size();i++)new Matrix4f().get(i*16,bones);
        int palette=draws.palette(bones,ids.size());
        for(ModelInstance owner:new ModelInstance[]{coat,body,hand,other})
            draws.add(null,owner,null,new Matrix4f(),-1,palette,0,ModelDraws.SELF|ModelDraws.SHADOW);
        Main.prepare(null,scene);
        modelValues=(float[])field(ModelDraws.class,"values").get(draws);
        var filterType=Class.forName("viewpoint.render.ModelBatches$Filter");
        int[] passes={1};
        Object filter=Proxy.newProxyInstance(filterType.getClassLoader(),new Class<?>[]{filterType},(o,m,a)->passes[0]!=0);
        int p=program();
        Method adopt=GlProgram.class.getDeclaredMethod("adopted",String.class,int.class,String.class);
        adopt.setAccessible(true);
        var active=(GlProgram)adopt.invoke(null,"PZA shadow fixture",p,"test");
        var batches=new Object();
        field(Main.class,"modelBatches").set(null,batches);
        field(Main.class,"shadowProgram").set(null,active);
        field(Main.class,"shadowDraws").set(null,draws);
        glUseProgram(p);
        glViewport(0,0,SIZE,SIZE);glEnable(GL_DEPTH_TEST);glDepthFunc(GL_LEQUAL);
        glColorMask(false,false,false,false);
        var values=BufferUtils.createFloatBuffer(16);
        var pixels=BufferUtils.createFloatBuffer(SIZE*SIZE);
        int[] order={0,3,2,1},saved=order.clone();
        Object[] batchArgs={order,order.length,filter,null};
        check(Main.filterBatch(new Object(),batchArgs,order.length)==4,"other batches");
        glUseProgram(0);
        check(Main.filterBatch(batches,batchArgs,order.length)==4,"other program");
        glUseProgram(p);
        for(int i=0;i<4;i++){
            Matrix4f clip=new Matrix4f().ortho(-.66f,.66f,-.66f,.66f,.01f,10)
                .lookAt(i-1.4f,1.6f,-1.9f,0,.5f,0,0,1,0);
            glUniformMatrix4fv(glGetUniformLocation(p,"uViewProjection"),false,clip.get(values));
            glClear(GL_DEPTH_BUFFER_BIT);
            passes[0]=i==3?0:1;
            int left;
            try{
                left=Main.filterBatch(batches,batchArgs,order.length);
                if(passes[0]>0){
                    check(left==2 && order[0]==3 && order[1]==2,"original shadow or held item");
                    var grip=new org.joml.Vector3f();
                    check(bridge.Main.viewGrip(-1,1,grip),"hand shadow");
                    int at=2*68+12;
                    check(grip.distance(modelValues[at],modelValues[at+1],modelValues[at+2])<.000001f,"hand shadow shift");
                }
                else check(left==4,"wrong cascade");
            }finally{Main.restoreBatch();}
            check(Arrays.equals(order,saved),"batch not restored");
            check(modelValues[2*68+12]==0 && modelValues[2*68+13]==0,"hand shadow restored");
            glReadPixels(0,0,SIZE,SIZE,GL_DEPTH_COMPONENT,GL_FLOAT,pixels);
            int size=0;
            for(int k=0;k<SIZE*SIZE;k++)if(pixels.get(k)<.9999f)size++;
            check(passes[0]==0?size==0:size>5000,"depth pixels "+size);
            check(glGetInteger(GL_CURRENT_PROGRAM)==p && glGetInteger(GL_DEPTH_FUNC)==GL_LEQUAL,"state");
            check(glGetError()==GL_NO_ERROR,"GL");
            System.out.println("shadow "+i+" depth pixels="+size+" remaining="+left);
        }
        System.out.println("PASS first-person full shadow palette, light selection, hand and bystander, state restoration");
        glfwDestroyWindow(window);glfwTerminate();
    }
}
