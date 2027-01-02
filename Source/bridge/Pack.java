package bridge;

import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import org.joml.Vector3f;

final class Pack {
    record Node(int parent, String name, Vector3f rest, String driver) {}
    record Shape(int bone, Vector3f start, Vector3f end, float radius, boolean inside, int kind) {}
    record Link(int bone, Vector3f tip, float pull, float spring, float stiffness, float gravity,
                float radius, float angle, int[] contacts, int limit, int integration, int immobileType,
                float angleZ, float falloff, float immobile, Vector3f axis, Vector3f right) {}
    record Highlights(float capMain,float rimMain,float capShadow,float rimShadow,float lod) {
        static final Highlights LEGACY=new Highlights(0,0,0,0,-1);
    }
    record Glow(int mask,float main,float fluorescence,float[] mapST,float[] maskST) {
        static final Glow LEGACY=new Glow(-1,0,0,new float[]{1,1,0,0},new float[]{1,1,0,0});
    }
    record MapUV(int texture,float[] st) {}
    record CapSettings(float[] st,float[] maskST,float lighting,float normal,boolean upright,
                       boolean perspective,boolean opacity,boolean frontOnly) {}
    record SecondCap(float[] color,float blend,int map,int mask,int mode,float main,float shadow,
                     float lod,CapSettings settings) {}
    record Finish(boolean specular,boolean environment,boolean toon,boolean opacity,int mode,
                  float[] tint,float metal,float smooth,float reflectance,float border,float blur,
                  float specNormal,float envNormal,MapUV metalMap,MapUV smoothMap,MapUV colorMap,
                  int cube,float[] cubeColor) {}
    record Surface(int bump,float scale,float[] bumpST,CapSettings first,SecondCap second,Finish finish) {}
    record Toon(float strength,float[] shadow,float[] shadow2,float[] bands,int shadowMask,
                float[] rim,float[] fresnel,int rimMask,float[] emission,int emissionTex,
                float[] cap,float blend,int matCap,int capMask,int mode,Highlights highlights,Glow glow,
                Surface surface) {
        Toon(float strength,float[] shadow,float[] shadow2,float[] bands,int shadowMask,
            float[] rim,float[] fresnel,int rimMask,float[] emission,int emissionTex,
            float[] cap,float blend,int matCap,int capMask,int mode,Highlights highlights,Glow glow){
            this(strength,shadow,shadow2,bands,shadowMask,rim,fresnel,rimMask,emission,emissionTex,
                 cap,blend,matCap,capMask,mode,highlights,glow,null);
        }
    }
    static final int OPAQUE=0, CUTOUT=1, BLEND=2, ADD=3;
    record Part(int texture, float[] color, float[] st, float cutoff, int cull, float[] tone, Toon toon, ByteBuffer indices,
                int adjustmentMask,int queue,int mode,boolean writeDepth) {
        Part(int texture,float[] color,float[] st,float cutoff,int cull,float[] tone,Toon toon,ByteBuffer indices,int adjustmentMask){
            this(texture,color,st,cutoff,cull,tone,toon,indices,adjustmentMask,cutoff>=0?2450:2000,cutoff>=0?CUTOUT:OPAQUE,true);
        }
        Part(int texture, float[] color, float[] st, float cutoff, int cull, float[] tone, Toon toon, ByteBuffer indices){
            this(texture,color,st,cutoff,cull,tone,toon,indices,-1);
        }
    }
    record Mesh(String name, ByteBuffer vertices, Part[] parts,int layer,int order,boolean mirrored) {
        Mesh(String name,ByteBuffer vertices,Part[] parts){this(name,vertices,parts,0,0,false);}
    }
    record Image(int width,int height,ByteBuffer pixels) {}
    final String name;
    final Vector3f eye;
    final Node[] nodes;
    private final String[] drivers;
    boolean fits(Map<String,Integer> indices,int count){
        if(indices==null || count<1 || count>512)return false;
        for(String key:drivers){
            Integer id=indices.get(key);
            if(id==null || id<0 || id>=count)return false;
        }
        return true;
    }
    final Shape[] shapes;
    final Link[] links;
    final Mesh[] meshes;
    final Image[] images;
    final Part[] swaps;
    FxGraph fx;
    final EffectData effects;
    MotionSet motions;
    final boolean v5,v6;
    final ByteBuffer[] icons;
    int vertices, triangles, joints;
    private final ByteBuffer b;

    static Pack load(Path path) throws IOException {
        return load(path,null);
    }
    static Pack load(Path path,String key) throws IOException {
        return new Pack(PackFile.read(path,false,key));
    }
    static String displayName(Path path,String fallback){
        return displayName(path,fallback,0);
    }
    static String displayName(Path path,String fallback,int revision){
        try{
            byte[] data=PackFile.nameBytes(path,revision);
            String name=new String(data,StandardCharsets.UTF_8).strip();
            return !name.isEmpty()?name:fallback;
        }catch(IOException ex){return fallback;}
    }

    private Pack(ByteBuffer data) throws IOException {
        b=data.order(ByteOrder.LITTLE_ENDIAN);
        int magic=b.getInt();
        boolean v7=magic==0x37415a50;
        v6=v7 || magic==0x36415a50;
        v5=v6 || magic==0x35415a50;
        boolean v4=v5 || magic==0x34415a50;
        boolean v3=v4 || magic==0x33415a50;
        boolean v2=v3 || magic==0x32415a50;
        check(v2 || magic==0x31415a50,"PZA version");
        name=text(); eye=vec();
        nodes=new Node[num(1,8192)];
        for(int i=0;i<nodes.length;i++){
            int parent=num(i==0?-1:0,i-1);
            String label=text();
            Vector3f rest=vec();
            String driver=text();
            if(driver.startsWith("@")) {
                int id=Integer.parseInt(driver.substring(1));
                check(id>=0 && id<i && nodes[id].driver.startsWith("Bip01_"),"alias");
            }
            nodes[i]=new Node(parent,label,rest,driver);
        }
        drivers=Arrays.stream(nodes).map(Node::driver).filter(s->s.startsWith("Bip01_")).distinct().toArray(String[]::new);
        shapes=new Shape[num(0,1024)];
        for(int i=0;i<shapes.length;i++) shapes[i]=new Shape(bone(),vec(),vec(),positive(),b.get()!=0,v2?num(0,2):1);
        links=new Link[nodes.length];
        int count=num(0,4096);
        for(int i=0;i<count;i++){
            int n=bone();
            check(links[n]==null,"duplicate link");
            Vector3f tip=vec();
            float pull=f(),spring=f(),stiff=f(),gravity=f(),radius=positive(),angle=f();
            int[] hits=new int[num(0,1024)];
            for(int j=0;j<hits.length;j++) hits[j]=num(0,shapes.length-1);
            int limit=v2?num(0,3):(angle>=180?0:1), integration=v2?num(0,1):0, immobileType=v2?num(0,1):1;
            float angleZ=v2?f():angle,falloff=v2?f():0,immobile=v2?f():0;
            Vector3f axis=v2?vec():tip.sub(nodes[n].rest(),new Vector3f());
            Vector3f right=v2?vec():new Vector3f(1,0,0);
            check(axis.lengthSquared()>1e-14f && right.lengthSquared()>1e-14f,"limit axis");
            links[n]=new Link(n,tip,pull,spring,stiff,gravity,radius,angle,hits,limit,integration,immobileType,
                    angleZ,falloff,immobile,axis.normalize(),right.normalize());
            joints++;
        }
        meshes=new Mesh[num(1,1024)];
        for(int i=0;i<meshes.length;i++){
            String label=text();
            int nv=num(0,2000000-vertices);
            vertices+=nv;
            int start=b.position();
            for(int j=0;j<nv;j++){
                for(int v=0;v<8;v++) f();
                for(int v=0;v<4;v++) bone();
                float sum=0;
                for(int v=0;v<4;v++) sum+=positive();
                check(Math.abs(sum-1)<.001f,"weight sum");
            }
            ByteBuffer vb=part(start);
            int layer=v5?b.getInt():0,order=v5?b.getInt():0;
            boolean mirrored=v5 && numByte(1)==1;
            Part[] parts=new Part[num(0,512)];
            for(int j=0;j<parts.length;j++){
                parts[j]=material(v2,v3,v4,nv);
            }
            meshes[i]=new Mesh(label,vb,parts,layer,order,mirrored);
        }
        swaps=new Part[v4?num(0,1024):0];
        for(int i=0;i<swaps.length;i++)swaps[i]=material(true,true,true,-1);
        images=new Image[num(lastTex+1,256)];
        for(int i=0;i<images.length;i++){
            int w=num(1,1024),h=num(1,1024),start=b.position();
            b.position(start+w*h*4);
            images[i]=new Image(w,h,part(start));
        }
        fx=v4?FxGraph.read(this,b):null;
        icons=new ByteBuffer[v5?num(0,1024):0];
        for(int i=0;i<icons.length;i++){
            int offset=b.position();
            b.position(offset+64*64*4);
            icons[i]=part(offset);
        }
        if(fx!=null)for(var page:fx.pages)for(var control:page.items)
            check(control.icon>=-1 && control.icon<icons.length,"icon index");
        effects=EffectData.read(b,this,v7);
        check(!b.hasRemaining() && triangles>0,"pack length or empty mesh");
    }

    private int lastTex=-1;
    private boolean flag(){return numByte(1)==1;}
    private int texture(){
        int id=num(-1,255);
        lastTex=Math.max(id,lastTex);
        return id;
    }
    private MapUV map(){return new MapUV(texture(),four());}
    private CapSettings cap(){
        return new CapSettings(four(),four(),bounded(1),bounded(1),flag(),flag(),flag(),flag());
    }
    private Surface surface(){
        int bump=texture();
        float scale=bump<0?0:f();
        check(Math.abs(scale)<=8,"bump scale");
        float[] st=bump<0?null:four();
        var first=cap();
        var second=flag()?new SecondCap(four(),bounded(1),texture(),texture(),numByte(3),
            bounded(1),bounded(1),bounded(10),cap()):null;
        var reflection=flag()?new Finish(flag(),flag(),flag(),flag(),numByte(3),four(),
            bounded(1),bounded(1),bounded(1),bounded(1),bounded(1),bounded(1),bounded(1),
            map(),map(),map(),texture(),four()):null;
        return new Surface(bump,scale,st,first,second,reflection);
    }
    private Part material(boolean v2,boolean v3,boolean v4,int nv){
        int tex=num(-1,255); lastTex=Math.max(lastTex,tex);
        float[] color=four(),st=four(); float cutoff=f();
        int cull=v2?num(0,2):0;
        float[] tone=v2?four():new float[]{0,1,1,1};
        Toon toon=null;
        if(v2 && b.get()!=0){
            toon=new Toon(f(),four(),four(),four(),num(-1,255),four(),new float[]{f(),f(),f()},num(-1,255),
                    four(),num(-1,255),four(),f(),num(-1,255),num(-1,255),num(0,3),
                    v3?new Highlights(bounded(1),bounded(1),bounded(1),bounded(1),bounded(10)):Highlights.LEGACY,
                    v5?new Glow(num(-1,255),bounded(1),bounded(1),four(),four()):Glow.LEGACY,
                    v6?surface():null);
            lastTex=Math.max(lastTex,toon.glow().mask());
            lastTex=Math.max(lastTex,Math.max(toon.shadowMask(),Math.max(toon.rimMask(),
                    Math.max(toon.emissionTex(),Math.max(toon.matCap(),toon.capMask())))));
        }
        int mask=v4?num(-1,255):-1;
        lastTex=Math.max(lastTex,mask);
        int queue=v5?num(0,5000):cutoff>=0?2450:2000;
        int mode=v5?numByte(3):cutoff>=0?CUTOUT:OPAQUE;
        boolean write=!v5 || numByte(1)==1;
        int size=nv<0?0:num(0,9000000-3*triangles);
        check(size%3==0,"index count");
        triangles+=size/3;
        int start=b.position();
        for(int k=0;k<size;k++)num(0,nv-1);
        return new Part(tex,color,st,cutoff,cull,tone,toon,part(start),mask,queue,mode,write);
    }

    private ByteBuffer part(int start) { return b.slice(start,b.position()-start).order(ByteOrder.LITTLE_ENDIAN); }
    private void check(boolean ok,String msg) { if(!ok) throw new IllegalArgumentException(msg+" at "+b.position()); }
    private int num(int lo,int hi) { int v=b.getInt(); check(v>=lo && v<=hi,"range"); return v; }
    private int numByte(int hi) { int v=b.get()&255;check(v<=hi,"material flag");return v; }
    private int bone(){ return num(0,nodes.length-1); }
    private float f(){ float v=b.getFloat(); check(Float.isFinite(v) && Math.abs(v)<1e6f,"float"); return v; }
    private float positive(){ float v=f(); check(v>=0,"negative"); return v; }
    private float bounded(float max){ float v=positive(); check(v<=max,"material range"); return v; }
    private float[] four(){ return new float[]{f(),f(),f(),f()}; }
    private Vector3f vec(){ return new Vector3f(f(),f(),f()); }
    private String text(){
        byte[] bytes=new byte[num(0,8192)]; b.get(bytes);
        return new String(bytes,StandardCharsets.UTF_8);
    }
}
