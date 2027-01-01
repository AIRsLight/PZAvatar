package bridge;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;

public final class MaterialTest {
    public static void main(String[] args)throws Exception{
        var p=Pack.load(Path.of(args[0]));
        if(p.swaps.length!=2)throw new AssertionError("Two material references required");
        var ids=new HashMap<String,Integer>();
        Rig.bind.keySet().forEach(k->ids.put(k,ids.size()));
        var rig=new Rig(p,ids);
        var animation=rig.fx;
        var fb=BufferUtils.createFloatBuffer(ids.size()*16);
        ids.forEach((k,i)->new Matrix4f().get(i*16,fb));
        var renderer=new Renderer();
        var order=new DrawOrder(p);
        int n=320;
        if(!glfwInit())throw new AssertionError();
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long w=glfwCreateWindow(n,n,"Materials",0,0);
        glfwMakeContextCurrent(w);GL.createCapabilities();glViewport(0,0,n,n);
        var clip=new Matrix4f().ortho(-.24f,.24f,-.24f,.24f,.01f,5).lookAt(0,.66f,-2,0,.66f,0,0,1,0);
        ByteBuffer pixels=BufferUtils.createByteBuffer(n*n*4);
        long now=1000000000L;
        double lastX=0;
        for(float value:new float[]{0,.25f,.499f,.5f,.75f,.9f,1,0}){
            animation.set(p.fx.byName.get("Dial"),value/p.fx.clips[0].length,false);
            animation.evaluate(.016f);
            rig.update(fb,now+=16666667);
            if(p.v5 && value!=.9f){
                boolean glass=value>=.5f && value<1;
                order.prepare(rig,clip,false,false,false);
                if(order.count!=1 || order.glass!=glass || order.active[0].effective.queue()!=(glass?3123:2000)
                    || order.active[0].effective.writeDepth()==glass)throw new AssertionError("material sort at "+value);
                order.prepare(rig,clip,true,true,false);
                if(order.count!=(glass?1:0))throw new AssertionError("transparent pass at "+value);
            }
            glClearColor(0,0,0,0);glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
            renderer.draw(rig,clip,new Matrix4f(),false,false,.5f,1,.75f,.75f,.75f,true);
            glReadPixels(0,0,n,n,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
            int red=0,green=0,blue=0,count=0;
            double x=0;
            for(int j=0;j<n*n;j++)if(pixels.get(j*4+3)!=0){
                red+=pixels.get(j*4)&255;green+=pixels.get(j*4+1)&255;blue+=pixels.get(j*4+2)&255;
                x+=j%n;count++;
            }
            if(value==.9f){if(count!=0)throw new AssertionError("Active flag");continue;}
            if(count<50 || (value>=.5f && value<1)!=(green>red) || Math.abs(blue/(float)(green+red)-value)>.02f)
                throw new AssertionError(value+" "+count+" "+red+" "+green+" "+blue);
            if(value==.25f && Math.abs(x/count-lastX)<1)throw new AssertionError("No position curve");
            lastX=x/count;
            System.out.printf(Locale.ROOT,"dial %.3f: %d red %d green %d blue, x %.1f%n",value,red/count,green/count,blue/count,lastX);
        }
        renderer.dispose();
        glfwDestroyWindow(w);glfwTerminate();
        System.out.println("PASS: material switching, interpolated color and local position, visibility, reset"+
            (p.v5?", per-swap transparency, depth writes and render queue":""));
    }
}
