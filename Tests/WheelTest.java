package bridge;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.*;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import zombie.Lua.LuaManager;
import me.zed_0xff.zombie_buddy.Exposer;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import org.lwjgl.opengl.GL;
import zombie.core.textures.Texture;

public final class WheelTest {
    static final BufferedImage image=new BufferedImage(568,568,BufferedImage.TYPE_INT_ARGB);
    static final Graphics2D g=image.createGraphics();
    static final Map<String,BufferedImage> textures=new HashMap<>();
    static final Map<Texture,BufferedImage> avatarIcons=new IdentityHashMap<>();
    static BufferedImage pixels(Texture tex){
        if(!tex.isReady() || tex.getWidth()!=64 || tex.getHeight()!=64)throw new AssertionError("menu texture");
        var pixels=org.lwjgl.BufferUtils.createByteBuffer(64*64*4);
        int previous=glGetInteger(GL_TEXTURE_BINDING_2D);
        glBindTexture(GL_TEXTURE_2D,tex.getID());
        glGetTexImage(GL_TEXTURE_2D,0,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
        glBindTexture(GL_TEXTURE_2D,previous);
        var asset=Avatars.self.asset;
        int match=Arrays.asList(asset.menu).indexOf(tex);
        if(match<0 || !pixels.equals(asset.pack.icons[match]))throw new AssertionError("icon pixel mismatch");
        var img=new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
        for(int i=0;i<4096;i++){
            int k=i*4;
            img.setRGB(i%64,i/64,(pixels.get(k+3)<<24)|((pixels.get(k)&255)<<16)|((pixels.get(k+1)&255)<<8)|(pixels.get(k+2)&255));
        }
        return img;
    }
    static String s(LuaCallFrame f,int i){return (String)f.get(i);}
    static double d(LuaCallFrame f,int i){return ((Number)f.get(i)).doubleValue();}
    static int i(LuaCallFrame f,int k){return (int)Math.round(d(f,k));}
    static Font font(int i){return new Font("Microsoft YaHei",0,i==1?14:i==2?17:20);}
    static float v(LuaCallFrame f,int i){return (float)d(f,i);}
    public static void main(String[] args)throws Exception{
        Path media=Path.of(args[0]),lua=media.resolve("lua"),out=Path.of(args[1]),kit=Path.of(args[2]);
        Files.createDirectories(out);
        Avatars.open(Path.of(args[3]));
        if(!glfwInit())throw new AssertionError();
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long win=glfwCreateWindow(96,96,"Menu",0,0);
        glfwMakeContextCurrent(win);GL.createCapabilities();
        var caps=Class.forName("org.lwjglx.opengl.Display").getDeclaredField("capabilities");
        caps.setAccessible(true);caps.set(null,GL.getCapabilities());
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        var platform=J2SEPlatform.getInstance();
        var env=platform.newEnvironment();
        var thread=new KahluaThread(platform,env);
        var lang=new ObjectMapper().readTree(lua.resolve("shared/Translate/CN/UI.json").toFile());
        env.rawset("coatLabel","外套");
        env.rawset("enableLabel","启用");
        env.rawset("richLabel","<color=#57f1d4><b>换装</b></color><br>Outfit");
        env.rawset("hairLabel","<color=orange>髪型</color>");
        env.rawset("eyeLabel","<size=130%>瞳色</size>");
        env.rawset("sampleMotion",(JavaFunction)(f,n)->{
            var a=Avatars.self;
            long stamp=System.nanoTime();
            for(int step=0;step<6;step++){
                a.fx.evaluate(.08f);a.motion.resolve(a.fx,stamp+80_000_000L*step);
            }
            return f.push(a.motion.manual()==null?"":a.motion.manual().title());
        });
        var popup=Class.forName("viewpoint.interact.GamePopups").getDeclaredMethod("popup",KahluaTable.class);
        popup.setAccessible(true);
        env.rawset("isPopup",(JavaFunction)(f,n)->{
            try{return f.push(popup.invoke(null,f.get(0)));}
            catch(ReflectiveOperationException e){throw new AssertionError(e);}
        });
        LuaManager.platform=platform;
        LuaManager.env=env;
        LuaManager.thread=thread;
        LuaManager.converterManager=new se.krka.kahlua.converter.KahluaConverterManager();
        zombie.Lua.KahluaNumberConverter.install(LuaManager.converterManager);
        LuaManager.exposer=new LuaManager.Exposer(LuaManager.converterManager,platform,env);
        if(!Exposer.hasGlobalLuaMethod(Controls.class))throw new AssertionError("Not exposed");
        Exposer.addClassWithGlobalLuaMethod(Controls.class);
        Exposer.afterExposeAll();
        for(String key:new String[]{"PZA4Get","PZA4Do","PZA4Remote","PZA5Icon","PZARegisterAvatar"})if(env.rawget(key)==null)throw new AssertionError(key);
        env.rawset("getText",(JavaFunction)(f,n)->f.push(lang.get(s(f,0)).asText()));
        env.rawset("measure",(JavaFunction)(f,n)->f.push((double)g.getFontMetrics(font(i(f,0))).stringWidth(s(f,1))));
        env.rawset("metric",(JavaFunction)(f,n)->f.push((double)g.getFontMetrics(font(i(f,0))).getHeight()));
        env.rawset("label",(JavaFunction)(f,n)->{
            g.setFont(font(i(f,7)));
            g.setColor(new Color(v(f,3),v(f,4),v(f,5),v(f,6)));
            g.drawString(s(f,0),i(f,1),i(f,2)+g.getFontMetrics().getAscent());return 0;
        });
        env.rawset("rect",(JavaFunction)(f,n)->{
            g.setColor(new Color(v(f,5),v(f,6),v(f,7),v(f,4)));
            g.fillRect(i(f,0),i(f,1),i(f,2),i(f,3));return 0;
        });
        env.rawset("paint",(JavaFunction)(f,n)->{
            if(f.get(0) instanceof Texture t){
                var tex=avatarIcons.computeIfAbsent(t,WheelTest::pixels);
                g.drawImage(tex,i(f,1),i(f,2),i(f,3),i(f,4),null);
                return 0;
            }
            String name=s(f,0);
            try{
                if(!textures.containsKey(name))textures.put(name,ImageIO.read(media.getParent().resolve(name).toFile()));
                BufferedImage tex=textures.get(name);
                int size=i(f,3);
                BufferedImage work=new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
                var mask=work.createGraphics();
                mask.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                mask.drawImage(tex,0,0,size,size,null);
                mask.setComposite(AlphaComposite.SrcIn);
                mask.setColor(new Color(v(f,6),v(f,7),v(f,8),v(f,5)));
                mask.fillRect(0,0,size,size);mask.dispose();
                g.drawImage(work,i(f,1),i(f,2),null);
                return 0;
            }catch(IOException e){throw new UncheckedIOException(e);}
        });
        env.rawset("finish",(JavaFunction)(f,n)->{
            try{ImageIO.write(image,"PNG",out.resolve(s(f,0)+".png").toFile());}
            catch(IOException e){throw new UncheckedIOException(e);}
            g.setBackground(new Color(0,true));g.clearRect(0,0,568,568);return 0;
        });
        for(Path file:new Path[]{kit.resolve("WheelFixture.lua"),lua.resolve("shared/PZAKeys.lua"),lua.resolve("client/PZARich.lua"),
                lua.resolve("client/PZAWheel.lua"),kit.resolve("WheelTest.lua"),lua.resolve("shared/PZAProtocol.lua"),
                kit.resolve("ClientFixture.lua"),lua.resolve("client/PZAClient.lua"),kit.resolve("ClientTest.lua")}){
            var closure=LuaCompiler.loadstring(Files.readString(file,StandardCharsets.UTF_8),file.getFileName().toString(),env);
            Object[] result=thread.pcall(closure,new Object[0]);
            if(result.length==0 || !Boolean.TRUE.equals(result[0]))throw new AssertionError(file+" "+Arrays.toString(result));
            System.out.println("PASS "+file.getFileName()+" "+(result.length>1?result[1]:""));
        }
        if(Avatars.actor(11)!=null)throw new AssertionError("No remote cleanup");
        var asset=Avatars.self.asset;
        if(asset.pack.icons.length>0 && avatarIcons.isEmpty())throw new AssertionError("no original menu icons");
        for(int i=0;i<asset.pack.icons.length;i++)avatarIcons.computeIfAbsent(Controls.icon(i),WheelTest::pixels);
        if(Controls.icon(-1)!=null || Controls.icon(asset.menu.length)!=null)throw new AssertionError("icon bounds");
        System.out.println("PASS: "+avatarIcons.size()+" menu icons match PZA pixels");
        asset.dispose();glfwDestroyWindow(win);glfwTerminate();
    }
}
