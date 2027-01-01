package bridge;

import java.nio.*;
import java.nio.file.*;
import java.util.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.joml.Matrix4f;
import static bridge.EffectData.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

public final class EffectsTest {
    static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    static final int W=640;
    static final Matrix4f I=new Matrix4f();
    static final Matrix4f camera=new Matrix4f().ortho(-.62f,.62f,-.62f,.62f,.01f,6)
        .lookAt(-.38f,.75f,-2,0,.55f,0,0,1,0);
    static Rig rig(Avatars.Actor a){
        var ids=new LinkedHashMap<String,Integer>();
        Rig.bind.keySet().stream().sorted().forEach(key->ids.put(key,ids.size()));
        Rig rig=new Rig(a.asset.pack,ids,a.visual());
        FloatBuffer palette=BufferUtils.createFloatBuffer(16*ids.size());
        for(int i:ids.values())new Matrix4f().get(i*16,palette);
        rig.update(palette,1000000000L);
        return rig;
    }
    static void permit(int i,boolean yes){
        check(Controls.command("safety",i,yes?1:0),"toggle "+i);
        check(Controls.get("safety",i,0).equals(yes?"1":"0"),"read "+i);
    }
    static int find(Pack pack,int kind){
        for(int i=0;i<pack.effects.emitters.length;i++){
            var e=pack.effects.emitters[i];
            if(e.kind==kind && pack.nodes[e.node].name().contains("EffectTest"))return i;
        }
        throw new AssertionError("Missing fixture "+kind);
    }
    static int[] draw(Avatars.Actor a,Rig rig,Path target,boolean view)throws Exception{
        Renderer r=a.asset.renderer;
        glClearColor(.08f,.11f,.13f,1);
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LESS);
        glDisable(GL_BLEND);
        glDepthMask(true);
        r.draw(rig,camera,I,view,false,.5f,1,.29f,.29f,.29f,false);
        if(view)r.glass(rig,camera,I,false,.29f,.29f,.29f,0,new Lighting());
        check(!glIsEnabled(GL_BLEND) && glGetBoolean(GL_DEPTH_WRITEMASK),"GL state");
        var pixels=BufferUtils.createByteBuffer(W*W*4);
        glReadPixels(0,0,W,W,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
        check(glGetError()==GL_NO_ERROR,"effect GL error");
        var img=new BufferedImage(W,W,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<W;y++)for(int x=0;x<W;x++){
            int i=(W*y+x)*4;
            img.setRGB(x,W-1-y,(pixels.get(i)&255)<<16 | (pixels.get(i+1)&255)<<8 | (pixels.get(i+2)&255));
        }
        ImageIO.write(img,"png",target.toFile());
        return img.getRGB(0,0,W,W,null,0,W);
    }
    static int changed(int[] a,int[] b){
        int n=0;
        for(int i=0;i<a.length;i++)if(a[i]!=b[i])n++;
        return n;
    }
    static void reject(ByteBuffer data,Pack p,String label)throws Exception{
        try{EffectData.read(data,p,true);throw new AssertionError("accepted "+label);}
        catch(IllegalArgumentException | java.io.IOException | BufferUnderflowException expected){}
    }
    static void malformed(Pack pack)throws Exception{
        var bad=ByteBuffer.allocate(16384).order(ByteOrder.LITTLE_ENDIAN);
        reject(bad.putInt(329).flip(),pack,"oversize emitter table");
        reject(bad.clear().putInt(1).putInt(9000).flip(),pack,"oversize metadata");
        var sample=pack.effects.emitters[find(pack,SOUND)];
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        byte[] json=mapper.writeValueAsBytes(sample);
        reject(bad.clear().putInt(1).putInt(json.length).put(json).putInt(0).flip(),pack,"missing sound");
        reject(bad.clear().putInt(1).putInt(json.length).put(json).putInt(1).putInt(15*RATE+1).flip(),pack,"oversize clip");
        reject(bad.clear().putInt(1).putInt(json.length).put(json).putInt(1).putInt(12).putShort((short)1).flip(),pack,"truncated PCM");
        var part=mapper.readValue(mapper.writeValueAsBytes(pack.effects.emitters[find(pack,PARTICLE)]),Emitter.class);
        part.child=true;
        part.links=new float[]{1,0,1};
        byte[] head=mapper.writeValueAsBytes(part);
        part.links[0]=0;
        byte[] tail=mapper.writeValueAsBytes(part);
        reject(bad.clear().putInt(2).putInt(head.length).put(head).putInt(tail.length).put(tail).putInt(0).flip(),pack,"cyclic emitters");
        check(SceneLights.project(0,0,4,0,0,0)==null,"unlit tile");
        var lamp=SceneLights.project(40,-10,500,900,1,2);
        check(lamp.radius()==5 && lamp.r()==12 && lamp.x()==2 && lamp.y()==-2,"tile light limits");
    }
    static void exercise(Path home,Path output)throws Exception{
        long t=System.nanoTime();
        Avatars.open(home);
        Avatars.Actor me=Avatars.self;
        check(me!=null,"fixture load");
        Pack pack=me.asset.pack;
        malformed(pack);
        for(int i=0;i<5;i++)check(Avatars.allowed(i),"default-on");
        check(!Controls.command("safety",-1,1) && !Controls.command("safety",5,0)
            && !Controls.command("safety",1,2),"invalid controls");
        String share=Sync.state(me);
        String[] wire=share.split(":",-1);
        check(Avatars.receive(18,"Actor",wire[0],wire[1],wire[2],t),"peer");
        var peer=Avatars.actor(18);
        check(peer!=null && peer.asset==me.asset && peer.fx!=me.fx,"peer isolation");
        int lamp=find(pack,LIGHT),speaker=find(pack,SOUND),spray=find(pack,PARTICLE);
        var L=pack.effects.emitters[lamp];
        var A=pack.effects.emitters[speaker];
        var P=pack.effects.emitters[spray];
        var fx=peer.fx;
        check(L.active(fx) && P.active(fx) && A.active(fx),"active emitters");
        check(Math.abs(L.value(fx,4)-3)<.001f && Math.abs(A.value(fx,4)-.65f)<.001f &&
            Math.abs(P.value(fx,4)-24)<.001f,"compiled animated channels "+L.value(fx,4)+"/"+A.value(fx,4)+"/"+P.value(fx,4));
        check(pack.effects.sounds[(int)A.v[10]].length==11025,"sound length");
        var rig=rig(peer);
        Effects e=peer.effects;
        e.update(rig,I,I,0,0,0,t);
        check(e.lights>0 && e.count>=8 && e.preview!=null,"light/particle trigger");
        int slot=-1;
        for(int i=0;i<e.lights;i++)if(e.color[i*4]>2.9f)slot=i*4;
        check(slot>=0,"animated test light");
        float anchor=e.lamp[slot];
        rig.pose[L.node].translateLocal(.1f,0,0);
        e.update(rig,I,I,0,0,0,t);
        check(Math.abs(e.lamp[slot]-anchor-.1f)<.0001f,"light follows pose");
        rig.pose[L.node].translateLocal(-.1f,0,0);
        int initial=e.count;
        var first=Arrays.stream(e.sprites,0,initial).filter(q->q.source==spray).findFirst().orElseThrow();
        var prior=new org.joml.Vector3f(first.point);
        e.update(rig,I,I,.5,0,0,t+80000000);
        check(e.count>initial && first.point.x<prior.x-.4f,"emission and world space "+initial+" -> "+e.count+", x="+prior.x+" -> "+first.point.x);
        check(e.count<=Effects.CAP,"cap");
        byte[] buffer=new byte[2048];
        EffectAudio.sample(peer,t,1,0,0);
        check(EffectAudio.mix(buffer,t)>0 && !Arrays.equals(buffer,new byte[buffer.length]),"stereo mix");
        boolean repeated=false;
        for(int i=0;i<24;i++){
            Arrays.fill(buffer,(byte)0);
            EffectAudio.mix(buffer,t);
            if(!Arrays.equals(buffer,new byte[buffer.length]))repeated=true;
        }
        check(repeated,"loop");
        permit(Avatars.SOUNDS,false);
        check(EffectAudio.mix(buffer,t)==0,"immediate mute");
        EffectAudio.sample(me,t,1,0,0);
        check(EffectAudio.mix(buffer,t)>0,"self still plays");
        EffectAudio.stopAll();

        int[] all=draw(peer,rig,output.resolve("all.png"),false);
        int[] glass=draw(peer,rig,output.resolve("view-all.png"),true);
        permit(Avatars.PARTICLES,false);
        e.update(rig,I,I,0,0,0,t+110000000);
        check(e.count==0 && e.lights>0,"only sprites off");
        int[] lights=draw(peer,rig,output.resolve("lights.png"),false);
        int[] noSprites=draw(peer,rig,output.resolve("view-lights.png"),true);
        permit(Avatars.LIGHTS,false);
        e.update(rig,I,I,0,0,0,t+120000000);
        check(e.preview==null && e.lights==0,"lamps disabled");
        int[] dark=draw(peer,rig,output.resolve("off.png"),false);
        int particles=changed(all,lights),view=changed(glass,noSprites),light=changed(lights,dark);
        System.out.println("Effect pixel deltas iso="+particles+" view="+view+" lamps="+light);
        check(particles>=30 && view>=30 && light>=100,"effect pixels");
        permit(Avatars.ANIMATION,false);
        check(peer.visual()!=peer.fx && me.visual()==me.fx,"freeze peer only");
        check(Sync.state(me).equals(share),"unchanged packet");
        var mine=rig(me);
        me.effects.update(mine,I,I,0,0,0,t);
        check(me.effects.lights>0 && me.effects.count>0,"self has effects");
        permit(Avatars.AVATAR,false);
        check(Avatars.actor(18)==null && Avatars.self==me && !Main.enabled(18),"hidden actor");
        check(Avatars.receive(18,"Actor",wire[0],wire[1],wire[2],t),"receive while blocked");
        check(Avatars.actor(18)==null,"no renderable");
        check(!Avatars.receive(19,"Actor",wire[0],"b".repeat(257),"00".repeat(33),t),"sync validation when hidden");
        check(Avatars.receive(18,"Actor",wire[0],wire[1],wire[2],System.nanoTime()),"latest valid snapshot");
        permit(Avatars.AVATAR,true);
        check(Avatars.actor(18)!=null && !Avatars.actor(18).allows(Avatars.PARTICLES),"restore without new update");
        Avatars.open(home);
        check(!Avatars.allowed(Avatars.ANIMATION) && !Avatars.allowed(Avatars.SOUNDS) &&
            !Avatars.allowed(Avatars.LIGHTS) && !Avatars.allowed(Avatars.PARTICLES),"saved");
        for(int i=0;i<5;i++)permit(i,true);
        System.out.println("PASS peer safety, avatar visibility, animation, audio gate and loop, private preferences, effects and GL");
    }
    public static void main(String[] args)throws Exception{
        var pack=Path.of(args[0]);
        var output=Files.createDirectories(Path.of(args[1]));
        Path home=Files.createTempDirectory(output,"profile-");
        try{Files.createLink(home.resolve("active.pza"),pack);}
        catch(java.io.IOException e){Files.copy(pack,home.resolve("active.pza"));}
        check(glfwInit(),"GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long win=glfwCreateWindow(W,W,"effects",0,0);
        check(win!=0,"context");
        try{
            glfwMakeContextCurrent(win);GL.createCapabilities();glViewport(0,0,W,W);
            exercise(home,output);
        }finally{glfwDestroyWindow(win);glfwTerminate();}
    }
}
