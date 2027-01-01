package bridge;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.io.*;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL;
import org.lwjgl.BufferUtils;
import zombie.core.skinnedmodel.model.ModelInstance;

public final class LightingTest {
    static final int W=768,H=768;
    private static final ByteBuffer pixels=BufferUtils.createByteBuffer(W*H*4);
    private static final Matrix4f camera=new Matrix4f().ortho(-.39f,.39f,-.39f,.39f,.01f,6)
            .lookAt(-.47f,.90f,-2,0,.661f,0,0,1,0);
    private static final Matrix4f model=new Matrix4f();
    private static final Renderer renderer=new Renderer();
    private static final Lighting lighting=new Lighting();
    private static final ModelInstance.EffectLight lamp=new ModelInstance.EffectLight();
    private static final ModelInstance.EffectLight[] lamps={lamp};
    private static Rig rig;
    private static void check(boolean condition,String what){if(!condition)throw new AssertionError(what);}
    static void init(Pack p) {
        var indices=new LinkedHashMap<String,Integer>();
        Rig.bind.keySet().stream().sorted().forEach(key->indices.put(key,indices.size()));
        rig=new Rig(p,indices);
        FloatBuffer palette=BufferUtils.createFloatBuffer(16*indices.size());
        for(var e:indices.entrySet()){
            String key=e.getKey();boolean left=key.contains("_L_");
            Matrix4f m=new Matrix4f();
            if(key.contains("Arm") || key.contains("Forearm") || key.contains("Hand")){
                Vector3f anchor=Rig.bind.get("Bip01_"+(left?"L":"R")+"_UpperArm");
                m.translate(anchor).rotateZ((left?-1:1)*1.33f).translate(-anchor.x,-anchor.y,-anchor.z);
            }
            m.transpose().get(e.getValue()*16,palette);
        }
        for(int k=0;k<32;k++)rig.update(palette,1000000000L+k*16666667L);
    }
    private static void draw(float x,float y,float z,float red,float green,float blue,int radius){
        lamp.x=-x;lamp.y=z;lamp.z=y;
        lamp.r=red;lamp.g=green;lamp.b=blue;lamp.radius=radius;
        lighting.local(lamps,0,0,0,0,false);
        glClearColor(.156f,.178f,.212f,1);
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        renderer.draw(rig,camera,model,false,false,.5f,1,.332f,.349f,.373f,0,camera,lighting);
        glReadPixels(0,0,W,H,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
        check(glGetError()==GL_NO_ERROR,"lighting GL");
    }
    private static void png(Path file)throws Exception{
        var result=new BufferedImage(W,H,BufferedImage.TYPE_INT_RGB);
        for(int j=0;j<W*H;j++)result.setRGB(j%W,H-1-j/W,
            ((pixels.get(j*4)&255)<<16)|((pixels.get(j*4+1)&255)<<8)|(pixels.get(j*4+2)&255));
        ImageIO.write(result,"png",file.toFile());
    }
    private static long[] response(byte[] dark){
        long[] rgb=new long[4];
        for(int i=0;i<W*H;i++){
            for(int c=0;c<3;c++){
                int delta=(pixels.get(i*4+c)&255)-(dark[i*4+c]&255);
                rgb[c]+=delta;
                rgb[3]+=(long)delta*(i%W);
            }
        }
        return rgb;
    }
    private static double center(long[] rgb){return (double)rgb[3]/(rgb[0]+rgb[1]+rgb[2]);}
    private static void nearCamera(){
        DisplayTest.atlas();
        int n=DisplayTest.SIZE;
        float[] normal=new float[n*n*4];
        var viewLights=new Lighting();
        int kept=0;
        double difference=0;
        for(int frame=0;frame<2;frame++){
            Vector3f origin=frame==0?new Vector3f():new Vector3f(-18.5f,15.11f,-17.5f);
            Vector3f eye=origin.add(.065f,.56f,-.33f,new Vector3f());
            Vector3f look=origin.add(0,.84f,0,new Vector3f());
            var clip=new Matrix4f().perspective(.98f,1,.012f,30).lookAt(eye,look,new Vector3f(.5f,1,0));
            glClearColor(0,0,0,0);
            glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
            renderer.draw(rig,clip,new Matrix4f().translation(origin),true,false,.5f,1,.6f,.6f,.6f,1,clip,
                viewLights.deferred(eye,.6f,.8f,0,1));
            DisplayTest.read(1);
            if(frame==0){DisplayTest.pixels.get(0,normal);continue;}
            for(int i=0;i<normal.length;i+=4){
                if(normal[i+3]<.5f || DisplayTest.pixels.get(i+3)<.5f)continue;
                difference+=Math.abs(normal[i]-DisplayTest.pixels.get(i))+Math.abs(normal[i+1]-DisplayTest.pixels.get(i+1));
                kept++;
            }
        }
        check(kept>1000 && difference/kept<.005,"moving camera affected normals "+kept+" "+difference);
        System.out.printf("PASS: translated close-up, %d surface pixels, normal encoding delta %.6f%n",kept,difference/kept);
        glBindFramebuffer(GL_FRAMEBUFFER,0);
    }
    private static void sweep(Path file)throws Exception {
        Process encoder=new ProcessBuilder("ffmpeg","-v","error","-y","-f","rawvideo","-pix_fmt","rgba","-s",W+"x"+H,
            "-r","60","-i","-","-an","-vf","vflip","-c:v","libx264","-threads","4","-crf","16","-pix_fmt","yuv420p",
            "-movflags","+faststart",file.toString()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        byte[] data=new byte[W*H*4];
        try(var out=new BufferedOutputStream(encoder.getOutputStream())){
            for(int k=0;k<360;k++){
                double a=k*Math.PI*2/360;
                float c=(float)Math.cos(a),s=(float)Math.sin(a);
                float warm=.5f-.5f*c;
                draw(.74f*c,.81f+.24f*s,-.51f-.23f*s,.26f+.74f*warm,.61f,.98f-.68f*warm,2);
                pixels.get(0,data);
                out.write(data);
            }
        }
        check(encoder.waitFor()==0,"video");
    }
    public static void main(String[] args)throws Exception {
        Path dest=Path.of(args[1]);
        check(glfwInit(),"GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        glfwWindowHint(GLFW_SAMPLES,4);
        long window=glfwCreateWindow(W,H,"Lights",0,0);
        check(window!=0,"context");
        glfwMakeContextCurrent(window);
        GL.createCapabilities();
        glViewport(0,0,W,H);
        init(Pack.load(Path.of(args[0])));
        try{
            byte[] dark=new byte[W*H*4];
            draw(0,.75f,-.6f,1,1,1,0);
            pixels.get(0,dark);
            png(dest.resolve("ambient.png"));
            draw(.75f,.85f,-.52f,1,.50f,.23f,2);
            var left=response(dark);png(dest.resolve("left.png"));
            draw(-.75f,.85f,-.52f,.25f,.61f,1,2);
            var right=response(dark);png(dest.resolve("right.png"));
            check(left[0]>left[2] && right[2]>right[0],"color response");
            check(center(right)>center(left)+15,"lighting direction "+center(left)+" "+center(right));
            draw(0,.75f,-.60f,1,1,1,2);
            var close=response(dark);
            draw(0,.75f,-1.48f,1,1,1,2);
            var far=response(dark);
            draw(0,.75f,-3.00f,1,1,1,2);
            check(response(dark)[0]==0 && lighting.count==0,"range cutoff");
            check(close[0]>far[0] && far[0]>0,"attenuation");
            lamp.x=3;lamp.y=5;lamp.z=3;
            lighting.local(lamps,2,5,3,(float)Math.PI/2,true);
            check(Math.abs(lighting.positions[0])<.001f && Math.abs(lighting.positions[2]+1)<.001f,"player yaw");
            System.out.printf("PASS: dynamic light center x %.1f -> %.1f px; near/far %.3f; radius and yaw%n",
                center(left),center(right),(double)close[0]/far[0]);
            if(args.length>2)sweep(Path.of(args[2]));
            nearCamera();
        }finally{glfwDestroyWindow(window);glfwTerminate();}
    }
}
