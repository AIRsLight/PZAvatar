package bridge;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.util.*;
import java.io.IOException;

final class FxGraph {
    public static final class Parameter { public String name; public int type; public float initial; public boolean network,saved,expression; }
    public static final class Page { public Control[] items; }
    public static final class Control { public String name,kind; public int param,page,icon=-1; public float value; public int[] axes; }
    public static final class Channel { public String kind; public int target,slot; public float initial; }
    public static final class Gate { public int node,channel,bone; }
    public static final class Local { public int node; public float[] parent,position,rotation,angles,scale; }
    public static final class Curve { public int channel; public float[] keys; }
    public static final class Clip {
        int body;
        public float length; public boolean loop,normalize; public Curve[] curves;
        public Branch[] children; public int kind,x,y;
    }
    public static final class Branch { public int clip,param; public float at,x,y,speed,offset; }
    public static final class Condition { public int param,mode; public float value; }
    public static final class Route {
        public int to; public Condition[] conditions; public boolean exit,self,fixedTime; public float after,fade,offset;
    }
    public static final class Driver {
        public String kind; public int param,source; public boolean local,convert;
        public float value,min,max,chance,srcMin,srcMax,dstMin,dstMax;
    }
    public static final class State {
        public String name; public int clip,time,speedParam,entry; public float speed,offset; public boolean defaults;
        public Route[] next; public Driver[] drivers;
    }
    public static final class Entry { public int start; public Route[] routes; }
    public static final class Layer {
        int origin;
        public String name; public float weight; public boolean additive;
        public State[] states; public Route[] any; public Entry[] entries;
    }
    public static final class Face { public int channel,viseme; public boolean blink; }
    public Parameter[] parameters;
    public Page[] pages;
    public Channel[] channels;
    public Gate[] meshes,links,shapes;
    public Local[] transforms;
    public Clip[] clips;
    public Layer[] layers;
    public Face[] faces;
    public int[] active;
    public float height;

    record Frame(float weight, int[] vertex, float[] delta) {}
    record Morph(int channel,Frame[] frames) {}
    Morph[][] morphs;
    final Map<String,Integer> byName=new LinkedHashMap<>();
    int[] network;
    int bits;
    String schema;
    private static final class Json { static final ObjectMapper MAPPER=new ObjectMapper(); }
    static FxGraph read(Pack p,ByteBuffer data) throws IOException {
        int length=range(data.getInt(),2,Math.min(data.remaining(),16<<20));
        byte[] json=new byte[length];
        data.get(json);
        FxGraph graph=Json.MAPPER.readValue(json,FxGraph.class);
        graph.validate(p);
        graph.shapes(p,data);
        return graph;
    }

    private static int range(int v,int min,int max){
        if(v<min||v>max)throw new IllegalArgumentException("FX index "+v+" outside "+min+".."+max);
        return v;
    }
    private static void verify(boolean ok){ if(!ok)throw new IllegalArgumentException("Invalid FX graph"); }
    private static float finite(float v){verify(Float.isFinite(v) && Math.abs(v)<1000000); return v;}
    private static void vector(float[] a,int length){verify(a.length==length);for(float v:a)finite(v);}
    private void parameter(int i){range(i,-1,parameters.length-1);}
    private void routes(Route[] routes,Layer layer){
        for(Route t:routes){
            range(t.to,-1-layer.entries.length,layer.states.length-1);
            verify(t.to!=-1);
            finite(t.after);finite(t.fade);finite(t.offset);
            for(Condition c:t.conditions){range(c.param,0,parameters.length-1);finite(c.value);}
        }
    }
    void validate(Pack p){
        verify(parameters.length<=16384 && channels.length<=32768 && clips.length<=8192 && layers.length<=512);
        verify(active.length==p.nodes.length && meshes.length==p.meshes.length && shapes.length==p.shapes.length && links.length==p.joints);
        verify(transforms.length<=active.length && pages.length<=512);
        finite(height);
        int[] net=new int[parameters.length];int size=0,expressions=0;
        var types=new StringBuilder();
        for(int i=0;i<parameters.length;i++){
            var q=parameters[i];
            range(q.type,0,2);
            finite(q.initial);
            verify(q.name!=null && q.name.length()<=1024 && byName.put(q.name,i)==null);
            if(q.expression)range(++expressions,0,8192);
            if(q.network){
                verify(q.expression);
                net[size++]=i;
                bits+=q.type==0?1:8;
                if(bits>Sync.MAX_BITS)throw new IllegalArgumentException("VRC sync budget exceeded: "+bits+"/256");
                types.append("bif".charAt(q.type));
            }
        }
        network=Arrays.copyOf(net,size);
        schema=size==0?"-":types.toString();
        for(Page page:pages)for(Control c:page.items){
            parameter(c.param);range(c.page,-1,pages.length-1);
            verify(c.axes.length<=4 && c.name!=null && c.kind!=null);finite(c.value);
            for(int axis:c.axes)parameter(axis);
        }
        for(Gate[] gates:new Gate[][]{meshes,links,shapes})for(Gate g:gates){
            range(g.node,0,active.length-1);range(g.channel,0,channels.length-1);
            if(gates==links)range(g.bone,0,active.length-1);
        }
        for(Local t:transforms){
            range(t.node,0,active.length-1);vector(t.parent,16);vector(t.position,3);vector(t.rotation,4);vector(t.angles,3);vector(t.scale,3);
        }
        for(Channel c:channels){
            finite(c.initial);
            switch(c.kind){
                case "active" -> range(c.target,0,active.length-1);
                case "masked" -> {range(c.target,0,active.length-1);range(c.slot,0,2);}
                case "enabled" -> range(c.target,0,channels.length-1);
                case "effect","sound" -> {range(c.target,0,327);range(c.slot,0,13);}
                case "parameter" -> range(c.target,0,parameters.length-1);
                case "transform" -> {range(c.target,0,transforms.length-1);range(c.slot,0,12);}
                case "morph","material","swap" -> {
                    range(c.target,0,meshes.length-1);
                    range(c.slot,0,c.kind.equals("material")?18:c.kind.equals("swap")?511:65535);
                }
                default -> throw new IllegalArgumentException("FX channel "+c.kind);
            }
        }
        int n=0;
        for(Clip c:clips){
            finite(c.length);parameter(c.x);parameter(c.y);
            for(Curve curve:c.curves){
                range(curve.channel,0,channels.length-1);
                verify(curve.keys.length>=2 && curve.keys.length%2==0);
                n+=curve.keys.length/2;verify(n<=1100000);
                float previous=-Float.MAX_VALUE;
                for(int i=0;i<curve.keys.length;i+=2){
                    float t=finite(curve.keys[i]),v=finite(curve.keys[i+1]);
                    verify(previous<=t);previous=t;
                    if(channels[curve.channel].kind.equals("swap"))range((int)v,-2,p.swaps.length-1);
                }
            }
            verify(c.children.length<=512);
            for(Branch b:c.children){
                range(b.clip,0,clips.length-1);parameter(b.param);finite(b.at);finite(b.x);finite(b.y);finite(b.speed);finite(b.offset);
            }
        }
        int[] cost=new int[clips.length];
        for(int i=0;i<clips.length;i++)tree(i,cost,0);
        for(Layer l:layers){
            verify(l.entries.length>0 && l.states.length>0);
            finite(l.weight);routes(l.any,l);
            for(Entry e:l.entries){range(e.start,0,l.states.length-1);routes(e.routes,l);}
            for(State s:l.states){
                range(s.entry,0,l.entries.length-1);range(s.clip,-1,clips.length-1);
                parameter(s.time);parameter(s.speedParam);finite(s.offset);finite(s.speed);routes(s.next,l);
                for(Driver d:s.drivers){
                    range(d.param,0,parameters.length-1);parameter(d.source);
                    if("Copy".equals(d.kind) && d.convert){
                        finite(d.srcMin);finite(d.srcMax);finite(d.dstMin);finite(d.dstMax);
                    }else if("Random".equals(d.kind)){
                        finite(d.min);finite(d.max);finite(d.chance);
                    }else finite(d.value);
                }
            }
        }
        for(Face f:faces)range(f.channel,0,channels.length-1);
    }
    private int tree(int id,int[] cost,int depth){
        verify(depth<32 && cost[id]!=-1);
        if(cost[id]>0)return cost[id];
        cost[id]=-1;
        int sum=1;
        for(Branch b:clips[id].children){sum+=tree(b.clip,cost,depth+1);verify(sum<8192);}
        return cost[id]=sum;
    }
    private void shapes(Pack p,ByteBuffer data){
        int count=range(data.getInt(),0,8192);
        Map<Integer,List<Frame>> groups=new LinkedHashMap<>();
        int remaining=4000000;
        for(int i=0;i<count;i++){
            int id=range(data.getInt(),0,channels.length-1);
            Channel c=channels[id];
            verify(c.kind.equals("morph"));
            int last=p.meshes[c.target].vertices().remaining()/64-1;
            float weight=finite(data.getFloat());verify(weight!=0);
            int n=range(data.getInt(),0,Math.min(remaining,data.remaining()/28));
            remaining-=n;
            int[] v=new int[n];float[] d=new float[6*n];
            for(int j=0;j<n;j++){
                v[j]=range(data.getInt(),0,last);
                for(int k=j*6;k<j*6+6;k++)d[k]=finite(data.getFloat());
            }
            groups.computeIfAbsent(id,k->new ArrayList<>()).add(new Frame(weight,v,d));
        }
        morphs=new Morph[meshes.length][];
        for(int m=0;m<morphs.length;m++){
            List<Morph> all=new ArrayList<>();
            for(var e:groups.entrySet())if(channels[e.getKey()].target==m){
                var list=e.getValue();
                list.add(new Frame(0,new int[0],new float[0]));
                list.sort(Comparator.comparingDouble(Frame::weight));
                for(int i=1;i<list.size();i++)verify(list.get(i).weight>list.get(i-1).weight);
                all.add(new Morph(e.getKey(),list.toArray(Frame[]::new)));
            }
            morphs[m]=all.toArray(Morph[]::new);
        }
    }
}
