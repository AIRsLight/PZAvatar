package bridge;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import java.nio.*;
import java.nio.file.Path;
import java.util.*;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;

/** Exercise the production shading path with a high-contrast MatCap on a dark swatch. */
public final class HighlightTest {
    private static final int N=128;
    private static final float[] WHITE={1,1,1,1}, CLEAR={0,0,0,0};
    private static final Matrix4f ID=new Matrix4f();
    private static final FloatBuffer PIXEL=BufferUtils.createFloatBuffer(4);
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }
    private static Pack.Mesh swatch(float x,float z,boolean rim,boolean shade,Pack.Highlights h){
        var vertices=ByteBuffer.allocate(4*64).order(ByteOrder.nativeOrder());
        for(int i=0;i<4;i++){
            vertices.putFloat((i&1)*2-1).putFloat((i>>1)*2-1).putFloat(0);
            vertices.putFloat(x).putFloat(0).putFloat(z).putFloat(0).putFloat(0);
            for(int k=0;k<4;k++)vertices.putInt(0);
            vertices.putFloat(1).putFloat(0).putFloat(0).putFloat(0);
        }
        var indices=ByteBuffer.allocate(24).order(ByteOrder.nativeOrder());
        for(int i:new int[]{0,1,2,2,1,3})indices.putInt(i);
        var toon=new Pack.Toon(shade?1:0,WHITE,CLEAR,new float[]{1,.01f,0,.01f},-1,
            rim?WHITE:CLEAR,new float[]{.5f,.1f,2},-1,CLEAR,-1,WHITE,rim?0:.5f,0,-1,1,h,Pack.Glow.LEGACY);
        var part=new Pack.Part(-1,new float[]{.15f,.15f,.15f,1},new float[]{1,1,0,0},-1,0,
            new float[]{0,1,1,1},toon,indices.flip());
        return new Pack.Mesh("swatch",vertices.flip(),new Pack.Part[]{part});
    }
    private static float sample(Rig rig,boolean vp,float zoom,float x,boolean rim,boolean shade,Pack.Highlights h){
        rig.pack.meshes[0]=swatch(x,(float)Math.sqrt(1-x*x),rim,shade,h);
        return render(rig,vp,zoom,1);
    }
    private static float emission(Rig rig,boolean vp,float offset,float strength,float fluorescence,float light){
        var swatch=swatch(0,1,false,false,Pack.Highlights.LEGACY);
        var part=swatch.parts()[0];
        var glow=new Pack.Glow(0,strength,fluorescence,new float[]{1,1,0,0},new float[]{1,1,offset,offset});
        var toon=new Pack.Toon(0,WHITE,CLEAR,WHITE,-1,CLEAR,new float[]{.5f,.1f,2},-1,
            new float[]{1,1,1,.5f},-1,CLEAR,0,-1,-1,1,Pack.Highlights.LEGACY,glow);
        swatch.parts()[0]=new Pack.Part(-1,part.color(),part.st(),-1,0,part.tone(),toon,part.indices());
        rig.pack.meshes[0]=swatch;
        return render(rig,vp,1,light);
    }
    private static float render(Rig rig,boolean vp,float zoom,float light){
        Renderer renderer=new Renderer();
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        renderer.draw(rig,new Matrix4f().scaling(zoom,zoom,1),ID,vp,false,.5f,1,light,light,light,true);
        glReadPixels(N/2,N/2,1,1,GL_RGBA,GL_FLOAT,PIXEL);
        renderer.dispose();
        check(glGetError()==GL_NO_ERROR,"OpenGL error");
        return PIXEL.get(0);
    }
    public static void main(String[] args)throws Exception {
        Pack p=Pack.load(Path.of(args[0]));
        if(p.images.length==0){System.out.println("No texture slots. Skipping swatch.");return;}
        var ids=new HashMap<String,Integer>();
        Rig.bind.keySet().forEach(key->ids.put(key,ids.size()));
        // A synthetic material swatch uses slot 0 regardless of the avatar's FX visibility.
        Rig rig=new Rig(p,ids,null);
        Arrays.fill(p.meshes,new Pack.Mesh("empty",ByteBuffer.allocate(0),new Pack.Part[0]));
        var white=new Pack.Image(1,1,ByteBuffer.wrap(new byte[]{-1,-1,-1,-1}));
        Arrays.fill(p.images,white);
        ByteBuffer map=ByteBuffer.allocate(256*256*4);
        for(int y=0;y<256;y++)for(int x=0;x<256;x++){
            byte channel=(byte)(x>=112 && x<144 && y>=112 && y<144?255:0);
            map.put(channel).put(channel).put(channel).put((byte)255);
        }
        p.images[0]=new Pack.Image(256,256,map.flip());
        check(glfwInit(),"GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long window=glfwCreateWindow(N,N,"Material test",0,0);
        check(window!=0,"window");
        glfwMakeContextCurrent(window);
        GL.createCapabilities();
        glViewport(0,0,N,N);
        try {
            var legacy=Pack.Highlights.LEGACY;
            var matte=new Pack.Highlights(.95f,.95f,0,.5f,8);
            for(boolean vp:new boolean[]{false,true}){
                float gloss=sample(rig,vp,1,0,false,false,legacy);
                float blurred=sample(rig,vp,1,0,false,false,new Pack.Highlights(0,0,0,0,8));
                float tinted=sample(rig,vp,1,0,false,false,new Pack.Highlights(.95f,0,0,0,0));
                float masked=sample(rig,vp,1,0,false,true,new Pack.Highlights(0,0,1,0,0));
                check(gloss>.68f && blurred<.22f,"LOD and glossy control");
                check(tinted>.20f && tinted<.29f && Math.abs(masked-.15f)<.01f,"MatCap main and shadow");
                for(float zoom:new float[]{.5f,1,3})for(float x:new float[]{-.6f,0,.6f}){
                    float dark=sample(rig,vp,zoom,x,false,false,matte);
                    check(Math.abs(dark-.15f)<.015f,"cloth failed at "+zoom+" / "+x+" = "+dark);
                }
                float before=sample(rig,vp,1,1,true,false,legacy);
                float after=sample(rig,vp,1,1,true,false,matte);
                float shadow=sample(rig,vp,1,1,true,true,matte);
                check(before>.65f && after<.29f && after>shadow+.015f && shadow>.15f,"rim controls");
                System.out.printf("PASS: %s gloss %.3f, blurred %.3f, tinted %.3f, rim %.3f -> %.3f (shadow %.3f)%n",
                    vp?"Viewpoint":"iso",gloss,blurred,tinted,before,after,shadow);
                float outside=emission(rig,vp,0,0,0,1);
                float inside=emission(rig,vp,.5f,0,0,1);
                float main=emission(rig,vp,.5f,1,0,1);
                float day=emission(rig,vp,.5f,0,1,1);
                float night=emission(rig,vp,.5f,0,1,0);
                check(Math.abs(outside-.15f)<.01f && inside>.68f && main>.16f && main<.22f,"emission mask or albedo");
                check(Math.abs(day-outside)<.01f && night>day+.3f,"fluorescence response");
                System.out.printf("PASS: %s emission mask %.3f/%.3f, main %.3f, day %.3f, night %.3f%n",
                    vp?"Viewpoint":"iso",outside,inside,main,day,night);
            }
        } finally {
            glfwDestroyWindow(window);glfwTerminate();
        }
    }
}
