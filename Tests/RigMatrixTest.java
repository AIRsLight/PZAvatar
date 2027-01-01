package bridge;

import java.nio.*;
import java.nio.file.*;
import java.util.*;
import org.joml.Vector3f;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;
import org.lwjgl.opengl.GL;

/** Exercises any PZA5 with Humanoid bindings, independent of asset and control names. */
public final class RigMatrixTest {
    static void check(boolean condition,String reason){if(!condition)throw new AssertionError(reason);}
    static Matrix4f turn(Matrix4f parent,Vector3f pivot,float z,float y,float x){
        return new Matrix4f(parent).translate(pivot).rotateZ(z).rotateY(y).rotateX(x).translate(-pivot.x,-pivot.y,-pivot.z);
    }
    static void put(Map<String,Integer> ids,FloatBuffer pose,String key,Matrix4f m){
        new Matrix4f(m).transpose().get(ids.get(key)*16,pose);
    }
    static Vector3f point(Pack p,Rig r,int node,int at){
        return r.pose[node].transformPosition(p.nodes[at].rest(),new Vector3f());
    }
    static Rig withoutShoulders(Pack p,Map<String,Integer> ids){
        var original=p.nodes.clone();
        try{
            for(int i=0;i<p.nodes.length;i++){
                var n=p.nodes[i];
                if(n.driver().endsWith("_Clavicle"))p.nodes[i]=new Pack.Node(n.parent(),n.name(),n.rest(),"");
            }
            return new Rig(p,ids,null);
        }finally{System.arraycopy(original,0,p.nodes,0,original.length);}
    }
    static int drivenParent(Rig rig,int node){
        int parent=rig.copy[node];
        while(parent>=0 && rig.driver[parent]<0)parent=rig.copy[parent];
        check(parent>=0,"arm without a torso");
        return parent;
    }
    static float boneLengthError(Pack p,Rig rig,int parent,int child){
        float source=p.nodes[parent].rest().distance(p.nodes[child].rest());
        float animated=point(p,rig,parent,parent).distance(point(p,rig,child,child));
        return Math.abs(animated-source);
    }
    static void run(Path path)throws Exception{
        Pack p=Pack.load(path);
        Map<String,Integer> byKey=new HashMap<>(),ids=new TreeMap<>();
        for(int i=0;i<p.nodes.length;i++)byKey.putIfAbsent(p.nodes[i].driver(),i);
        Rig.bind.keySet().stream().sorted().forEach(k->ids.put(k,ids.size()));
        var buf=BufferUtils.createFloatBuffer(ids.size()*16);
        for(var k:ids.keySet())put(ids,buf,k,new Matrix4f());
        var rig=new Rig(p,ids);
        var noShoulders=withoutShoulders(p,ids);
        var fx=rig.fx;
        int icons=0,selected=0,links=0,pixels=0;
        if(fx!=null){
            for(var page:p.fx.pages)for(var t:page.items)if(t.icon>=0)icons++;
            if(fx.graph.bits>256)throw new AssertionError("budget");
            var receiver=new Animation(p,false);
            String data=Sync.encode(fx);
            check(Sync.valid("1".repeat(64),p.fx.schema,data) && Sync.apply(receiver,data),"sync");
        }
        var asset=new Avatars.Asset("tests",p);
        for(int i=0;i<p.icons.length;i++){
            var tex=asset.icon(i);
            check(tex!=null && tex.isReady(),"icon texture");
            glBindTexture(GL_TEXTURE_2D,tex.getID());
            var bytes=BufferUtils.createByteBuffer(64*64*4);
            glGetTexImage(GL_TEXTURE_2D,0,GL_RGBA,GL_UNSIGNED_BYTE,bytes);
            check(bytes.equals(p.icons[i]),"RGBA "+i);
        }
        float seam=0,elbowError=0,wristError=0,eyeError=0,directError=0,lengthError=0;
        int n=320;
        glViewport(0,0,n,n);
        ByteBuffer rgba=BufferUtils.createByteBuffer(n*n*4);
        var clip=new Matrix4f().ortho(-.56f,.56f,-.56f,.56f,.01f,5).lookAt(0,.49f,-2,0,.49f,0,0,1,0);
        try{
            for(int frame=0;frame<=120;frame++){
                float t=(float)(2*Math.PI*frame/120),u=(float)Math.sin(t),v=(float)Math.cos(t);
                Matrix4f chest=turn(new Matrix4f(),Rig.bind.get("Bip01_Spine1"),.12f*u,.3f*v,.15f*u);
                put(ids,buf,"Bip01_Spine1",chest);
                Matrix4f neck=turn(chest,Rig.bind.get("Bip01_Neck"),-.1f*u,.2f*v,0);
                put(ids,buf,"Bip01_Neck",neck);
                Matrix4f head=turn(neck,Rig.bind.get("Bip01_Head"),.24f*v,.67f*u,.08f*v);
                put(ids,buf,"Bip01_Head",head);
                for(int sign:new int[]{1,-1}){
                    String prefix=sign==1?"Bip01_L_":"Bip01_R_";
                    Matrix4f shoulder=turn(chest,Rig.bind.get(prefix+"Clavicle"),.18f*u*sign,.13f*v,0);
                    Matrix4f arm=turn(shoulder,Rig.bind.get(prefix+"UpperArm"),sign*(1.23f*v-.21f),.45f*u,.3f*v);
                    Matrix4f fore=turn(arm,Rig.bind.get(prefix+"Forearm"),-.12f*sign*u,sign*(.73f+.7f*u),.22f*v);
                    Matrix4f hand=turn(fore,Rig.bind.get(prefix+"Hand"),.11f*u,.14f*v,.3f*v);
                    put(ids,buf,prefix+"Clavicle",shoulder);put(ids,buf,prefix+"UpperArm",arm);
                    put(ids,buf,prefix+"Forearm",fore);put(ids,buf,prefix+"Hand",hand);
                }
                if(fx!=null)fx.evaluate(1/60f);
                rig.update(buf,1000000000L+frame*16666667L);
                noShoulders.update(buf,1000000000L+frame*16666667L);
                for(int node=0;node<rig.driver.length;node++)if(rig.driver[node]>=0 && node!=byKey.get("Bip01_Pelvis")){
                    int parent=drivenParent(rig,node);
                    lengthError=Math.max(lengthError,boneLengthError(p,rig,parent,node));
                    if(noShoulders.driver[node]>=0)
                        lengthError=Math.max(lengthError,boneLengthError(p,noShoulders,drivenParent(noShoulders,node),node));
                }
                for(String prefix:List.of("Bip01_L_","Bip01_R_")){
                    int a=byKey.get(prefix+"UpperArm"),f=byKey.get(prefix+"Forearm"),h=byKey.get(prefix+"Hand");
                    int c=drivenParent(rig,a),torso=drivenParent(noShoulders,a);
                    seam=Math.max(seam,point(p,rig,c,a).distance(point(p,rig,a,a)));
                    if(c!=torso)seam=Math.max(seam,point(p,rig,torso,c).distance(point(p,rig,c,c)));
                    elbowError=Math.max(elbowError,point(p,rig,a,f).distance(point(p,rig,f,f)));
                    directError=Math.max(directError,point(p,noShoulders,torso,a).distance(point(p,noShoulders,a,a)));
                    directError=Math.max(directError,point(p,noShoulders,a,f).distance(point(p,noShoulders,f,f)));
                    links++;
                    Matrix4f target=new Matrix4f().setTransposed(buf.duplicate().position(ids.get(prefix+"Hand")*16));
                    Vector3f end=target.transformPosition(Rig.bind.get(prefix+"Hand"),new Vector3f());
                    int side=prefix.contains("_L_")?0:1;
                    wristError=Math.max(wristError,end.add(rig.humanoid.wristDelta[side]).distance(point(p,rig,h,h)));
                    wristError=Math.max(wristError,point(p,rig,h,h).distance(point(p,rig,f,h)));
                }
                for(Matrix4f m:rig.pose)check(m.isFinite(),"nonfinite pose");
                Vector3f rest=p.eye.sub(p.nodes[rig.headId].rest(),new Vector3f());
                Vector3f base=point(p,rig,drivenParent(rig,rig.headId),rig.headId);
                eyeError=Math.max(eyeError,head.transformDirection(rest).add(base).distance(rig.eye(new Vector3f())));
                if(frame%30==0){
                    glClearColor(0,0,0,0);glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
                    asset.renderer.draw(rig,clip,new Matrix4f(),false,false,.5f,1,1,1,1,0,clip,new Lighting().portrait());
                    glReadPixels(0,0,n,n,GL_RGBA,GL_UNSIGNED_BYTE,rgba);
                    int covered=0;
                    for(int j=3;j<rgba.limit();j+=4)if(rgba.get(j)!=0)covered++;
                    if(covered<500 || glGetError()!=GL_NO_ERROR)throw new AssertionError("draw "+frame+" "+covered);
                    pixels+=covered;
                }
            }
            if(fx!=null)for(boolean x:fx.visible)if(x)selected++;
            int changes=0;
            if(fx!=null)for(int id=0;id<p.fx.parameters.length;id++){
                var q=p.fx.parameters[id];
                if(!q.expression || !fx.useful.get(id) || Builtins.is(q.name))continue;
                float old=fx.read(id);
                if(fx.set(id,old==0?1:0,false)){
                    fx.evaluate(.025f);fx.set(id,old,false);fx.evaluate(.025f);changes++;
                    for(float value:fx.values)check(Float.isFinite(value),"nonfinite curve");
                }
            }
            System.out.printf(Locale.ROOT,"RIG %s nodes=%d meshes=%d visible=%d icons=%d/%d checks=%d seam=%.7f elbow=%.7f hand=%.7f eye=%.7f direct=%.7f controls=%d px=%d%n",
                path.getFileName(),p.nodes.length,p.meshes.length,selected,p.icons.length,icons,links,seam,elbowError,wristError,eyeError,directError,changes,pixels);
            check(seam<.00005f && elbowError<.00005f && wristError<.00005f && eyeError<.00005f && directError<.00005f,"joint drift");
            check(lengthError<.000005f,"changed body proportions "+lengthError);
            System.out.printf(Locale.ROOT,"LENGTH %s max delta %.9f%n",path.getFileName(),lengthError);
        }finally{asset.dispose();}
    }
    public static void main(String[] args)throws Exception{
        if(!glfwInit())throw new AssertionError();
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        var win=glfwCreateWindow(320,320,"Avatar rig validation",0,0);
        glfwMakeContextCurrent(win);GL.createCapabilities();
        var caps=Class.forName("org.lwjglx.opengl.Display").getDeclaredField("capabilities");
        caps.setAccessible(true);caps.set(null,GL.getCapabilities());
        int failed=0;
        try{
            for(String path:args){
                try{run(Path.of(path));}
                catch(Throwable ex){
                    System.err.println("FAIL "+Path.of(path).getFileName()+" "+ex);ex.printStackTrace();failed++;
                }
            }
        }finally{glfwDestroyWindow(win);glfwTerminate();}
        if(failed!=0 || args.length==0)throw new AssertionError("rig tests "+failed+" failed");
        System.out.println("PASS: "+args.length+" rigs, 121 poses each, cloth and skin parameters, arm and eye placement, RGBA and sync");
    }
}
