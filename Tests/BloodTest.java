package bridge;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.*;
import javax.imageio.ImageIO;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import zombie.characterTextures.BloodBodyPartType;
import zombie.core.skinnedmodel.visual.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import static bridge.DisplayTest.check;
import static zombie.characterTextures.BloodBodyPartType.*;

public final class BloodTest {
    private static BufferedImage draw(Path dir,String name,Renderer renderer,Rig rig,Matrix4f clip)throws Exception{
        var file=dir.resolve("blood-"+name+".png").toFile();
        // Use the first-person head mask for the back check. Otherwise long
        // hair can occlude the entire shirt on both clean and stained frames.
        Preview.save(file.getPath(),renderer,rig,clip,name.startsWith("back"));
        return ImageIO.read(file);
    }
    private static int changed(BufferedImage a,BufferedImage b,int x0,int x1){
        int n=0;
        for(int y=0;y<a.getHeight();y++)for(int x=x0;x<x1;x++)
            if(a.getRGB(x,y)!=b.getRGB(x,y))n++;
        return n;
    }
    private static void all(HumanVisual skin,float level){
        for(var part:BloodBodyPartType.values())if(part!=MAX)skin.setBlood(part,level);
    }
    public static void main(String[] args)throws Exception{
        var dir=Path.of(args[0]);
        var pack=Pack.load(Path.of(args[1]));
        var skin=new HumanVisual(null);
        var clothes=new ItemVisuals();
        var coat=new ItemVisual();
        var blood=new Blood();
        skin.setBlood(Hand_R,.35f);skin.setBlood(Head,.6f);
        coat.setBlood(Hand_R,.19f);coat.setBlood(UpperArm_L,.7f);
        clothes.add(coat);
        blood.read(skin,clothes);
        float[] first=blood.stains();
        check(first!=null && first[Hand_R.index()]==skin.getBlood(Hand_R) &&
            first[UpperArm_L.index()]==coat.getBlood(UpperArm_L) && first[Head.index()]==skin.getBlood(Head) &&
            first[UpperArm_R.index()]==0,"skin or clothing level");
        blood.read(skin,clothes);
        check(blood.stains()==first,"steady state allocation");
        clothes.clear();
        blood.read(skin,clothes);
        check(blood.stains()[UpperArm_L.index()]==0 && first[UpperArm_L.index()]>0,"wardrobe update");
        skin.removeBlood();
        blood.read(skin,clothes);
        check(blood.stains()==null,"clean skin");
        var ids=new LinkedHashMap<String,Integer>();
        Rig.bind.keySet().stream().sorted().forEach(n->ids.put(n,ids.size()));
        var rig=new Rig(pack,ids);
        rig.blood=blood;
        var bones=BufferUtils.createFloatBuffer(16*ids.size());
        for(int i=0;i<ids.size();i++)new Matrix4f().get(16*i,bones);
        rig.update(bones,System.nanoTime());
        check(glfwInit(),"GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long window=glfwCreateWindow(800,800,"PZ blood",0,0);
        check(window!=0,"window");
        glfwMakeContextCurrent(window);GL.createCapabilities();
        glViewport(0,0,800,800);
        var renderer=new Renderer();
        try{
            var front=new Matrix4f().ortho(-.53f,.53f,-.53f,.53f,.01f,5).lookAt(0,.5f,-2,0,.5f,0,0,1,0);
            var rear=new Matrix4f().ortho(-.53f,.53f,-.53f,.53f,.01f,5).lookAt(0,.5f,2,0,.5f,0,0,1,0);
            var clean=draw(dir,"clean",renderer,rig,front);
            var back=draw(dir,"back",renderer,rig,rear);
            var chest=draw(dir,"back-chest",renderer,rig,front);
            skin.setBlood(Back,1);
            blood.read(skin,clothes);
            var backOnly=draw(dir,"back-only",renderer,rig,rear);
            var fromFront=draw(dir,"back-front",renderer,rig,front);
            int stainedBack=changed(back,backOnly,0,800),leaks=changed(chest,fromFront,0,800);
            System.out.println("Back "+stainedBack+" front "+leaks);
            check(stainedBack>10 && stainedBack>leaks,"back stain location");
            skin.removeBlood();
            clothes.add(coat);
            coat.removeBlood();
            coat.setBlood(ForeArm_L,1);
            blood.read(skin,clothes);
            var sleeve=draw(dir,"sleeve",renderer,rig,front);
            check(changed(clean,sleeve,0,400)>10 && changed(clean,sleeve,400,800)==0,"sleeve location");
            clothes.clear();
            int previous=0;
            for(int level:new int[]{12,45,90}){
                all(skin,level*.01f);
                blood.read(skin,clothes);
                var stained=draw(dir,"level"+level,renderer,rig,front);
                int pixels=changed(clean,stained,0,800);
                System.out.println("Level "+level+" changed "+pixels);
                check(pixels>previous,"blood level did not grow");
                previous=pixels;
            }
            rig.blood=new Blood();
            check(changed(clean,draw(dir,"peer",renderer,rig,front),0,800)==0,"shared renderer leaked blood");
            rig.blood=blood;
            skin.removeBlood();
            blood.read(skin,clothes);
            check(changed(clean,draw(dir,"washed",renderer,rig,front),0,800)==0,"washing changed pixels");
            System.out.println("PASS PZ blood regions, clothing, levels, player isolation and washing");
        }finally{renderer.dispose();glfwDestroyWindow(window);glfwTerminate();}
    }
}
