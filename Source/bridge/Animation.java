package bridge;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import bridge.FxGraph.*;
import static bridge.Builtins.clamp;

final class Animation {
    final FxGraph graph;
    final Pack pack;
    final boolean local;
    final float[] parameters,values,defaults;
    final boolean[] visible,active,springs,colliders,masked;
    final int[][] material,swaps;
    final Matrix4f[] transform;
    private final Adjustment[] adjustments;
    private final float[] sum,mix;
    private final int[] touched;
    private int used;
    private final Track[] tracks;
    private final boolean[] driven;
    private final long[] until;
    private double elapsed;
    private long last;
    private final Builtins builtins=new Builtins();
    int dirty;
    final BitSet useful=new BitSet();
    final MotionBlend overlay,automatic,basePose,layerPose;
    private final float[] motionRest;
    final PlayerStatus status;

    Animation(Pack pack,boolean local){
        this.pack=pack; this.local=local; graph=Objects.requireNonNull(pack.fx);
        overlay=new MotionBlend(pack.motions);
        automatic=new MotionBlend(pack.motions);
        basePose=new MotionBlend(pack.motions);
        layerPose=new MotionBlend(pack.motions);
        parameters=new float[graph.parameters.length];until=new long[parameters.length];
        motionRest=new float[parameters.length];
        for(int i=0;i<parameters.length;i++){
            parameters[i]=graph.parameters[i].initial;
            motionRest[i]=Builtins.motionRest(graph.parameters[i].name);
        }
        status=new PlayerStatus(graph,parameters,local);
        Builtins.constants(this);
        values=new float[graph.channels.length];defaults=new float[values.length];
        sum=new float[values.length];mix=new float[values.length];touched=new int[values.length];driven=new boolean[values.length];
        visible=new boolean[pack.meshes.length];active=new boolean[pack.nodes.length];
        masked=new boolean[active.length];
        springs=new boolean[active.length];colliders=new boolean[pack.shapes.length];
        material=new int[visible.length][];swaps=new int[visible.length][];
        transform=new Matrix4f[active.length];adjustments=new Adjustment[graph.transforms.length];
        for(int i=0;i<adjustments.length;i++)adjustments[i]=new Adjustment(graph.transforms[i]);
        for(int i=0;i<values.length;i++){
            Channel c=graph.channels[i];
            defaults[i]=c.initial;
            if(c.kind.equals("material")){
                if(material[c.target]==null)material[c.target]=slots(19);
                material[c.target][c.slot]=i;
            }
            if(c.kind.equals("swap")){
                if(swaps[c.target]==null)swaps[c.target]=slots(pack.meshes[c.target].parts().length);
                if(c.slot<swaps[c.target].length)swaps[c.target][c.slot]=i;
            }
        }
        tracks=new Track[graph.layers.length];
        for(int i=0;i<tracks.length;i++)tracks[i]=new Track(graph.layers[i]);
        boolean changed;
        do{
            int prior=useful.cardinality();
            for(Track t:tracks)t.analyze();
            changed=prior!=useful.cardinality();
        }while(changed);
        evaluate(0);
    }
    private static int[] slots(int n){int[] s=new int[n];Arrays.fill(s,-1);return s;}
    float get(String name){return read(graph.byName.getOrDefault(name,-1));}
    float read(int i){return i<0?0:parameters[i];}
    void input(String name,float v){
        Integer i=graph.byName.get(name);
        if(i!=null && Float.isFinite(v))parameters[i]=v;
    }
    static float typed(Parameter q,float v){
        if(!Float.isFinite(v))return q.initial;
        if(q.type==0)return v>=.5f?1:0;
        if(q.type==1)return q.expression?clamp(Math.round(v),0,255):Math.round(v);
        return q.expression?clamp(v,-1,1):v;
    }
    boolean set(int i,float v,boolean network){
        if(i<0 || i>=parameters.length || !Float.isFinite(v))return false;
        Parameter q=graph.parameters[i];
        if(Builtins.is(q.name) || (network && !q.network))return false;
        float next=typed(q,v);
        if(parameters[i]!=next){
            parameters[i]=next;
            if(local && q.expression)dirty++;
        }
        return true;
    }
    void pulse(int id,float v,int ms,long now){
        if(set(id,v,false))until[id]=ms>0?now+(long)ms*1000000L:0;
    }
    void update(zombie.characters.IsoPlayer player,long now){
        if(player!=null)builtins.sample(this,player,now);
        for(int i=0;i<until.length;i++)if(until[i]!=0 && now>=until[i]){
            set(i,0,false);until[i]=0;
        }
        float dt=last==0?0:clamp((float)((now-last)*1e-9),0,.15f);
        last=now;evaluate(dt);
    }
    private void drive(Driver d){
        if((d.local || graph.parameters[d.param].network) && !local)return;
        float v=d.value;
        switch(d.kind){
            case "Add" -> v+=read(d.param);
            case "Random" -> {
                float r=ThreadLocalRandom.current().nextFloat();
                v=graph.parameters[d.param].type==0?(r<d.chance?1:0):d.min+r*(d.max-d.min);
            }
            case "Copy" -> {
                v=read(d.source);
                if(d.convert && d.srcMax!=d.srcMin)v=d.dstMin+(d.dstMax-d.dstMin)*clamp((v-d.srcMin)/(d.srcMax-d.srcMin),0,1);
            }
            case "Set" -> {}
            default -> {return;}
        }
        set(d.param,v,false);
    }
    private static boolean matches(Condition c,float v){
        return switch(c.mode){
            case 1 -> v>=.5f;
            case 2 -> v<.5f;
            case 3 -> v>c.value;
            case 4 -> v<c.value;
            case 6 -> Math.abs(v-c.value)<.00001f;
            case 7 -> Math.abs(v-c.value)>=.00001f;
            default -> false;
        };
    }
    private boolean test(Route r){
        for(Condition c:r.conditions)if(!matches(c,parameters[c.param]))return false;
        return true;
    }
    private boolean movement(int index){return index>=0 && !Float.isNaN(motionRest[index]);}
    private boolean movementTree(int id){
        if(id<0)return false;
        Clip c=graph.clips[id];
        if(c.kind<0)return false;
        if(c.kind!=4 && (movement(c.x) || c.kind!=0 && movement(c.y)))return true;
        for(Branch b:c.children)if(c.kind==4 && movement(b.param) || movementTree(b.clip))return true;
        return false;
    }
    // A menu pose can have standing, crouching and prone variants. A selector
    // with a matching route at rest is a request, even on its other variants.
    private boolean requestedAtRest(Condition selector,Route[] routes,Layer layer){
        outer:for(Route r:routes){
            if(r.to<0 || r.to==layer.entries[0].start || layer.states[r.to].clip<0)continue;
            boolean same=false;
            for(Condition c:r.conditions){
                boolean motion=movement(c.param);
                if(!matches(c,motion?motionRest[c.param]:parameters[c.param]))continue outer;
                if(c.param==selector.param && c.mode==selector.mode && c.value==selector.value)same=true;
            }
            if(same)return true;
        }
        return false;
    }
    private enum Trigger { DEFAULT,MOTION,REQUEST }
    private Trigger trigger(Route r,Route[] routes,Trigger inherited,Layer layer){
        boolean motion=false,needsMotion=false;
        Condition selector=null;
        for(Condition c:r.conditions){
            if(movement(c.param)){
                motion=true;
                if(!matches(c,motionRest[c.param]))needsMotion=true;
            }else if(!Builtins.is(graph.parameters[c.param].name) && !matches(c,0))selector=c;
        }
        if(!motion)return selector==null?inherited:Trigger.REQUEST;
        return selector==null || needsMotion && !requestedAtRest(selector,routes,layer)?Trigger.MOTION:Trigger.REQUEST;
    }
    private void flag(int i){if(i>=0)useful.set(i);}
    private void requires(Route[] routes){for(Route r:routes)for(Condition c:r.conditions)flag(c.param);}
    private boolean relevant(int id,boolean collect){
        if(id<0)return false;
        var c=graph.clips[id];boolean result=c.body!=0;
        for(Curve curve:c.curves){
            Channel prop=graph.channels[curve.channel];
            if(!prop.kind.equals("parameter") || useful.get(prop.target))result=true;
        }
        if(collect){flag(c.x);flag(c.y);}
        for(Branch b:c.children){
            if(collect)flag(b.param);
            result|=relevant(b.clip,collect);
        }
        return result;
    }
    private final class Track {
        final Layer layer;
        int current=-1,previous=-1;
        float clock,oldClock,duration,fade;
        boolean enabled,auto,oldAuto;
        Trigger activeTrigger,via;
        final Map<Integer,Float> held=new HashMap<>();
        Track(Layer l){layer=l;}
        void analyze(){
            if(enabled)return;
            for(State s:layer.states){
                if(layer.weight>0 && relevant(s.clip,false))enabled=true;
                for(Driver d:s.drivers)if(useful.get(d.param))enabled=true;
            }
            if(!enabled)return;
            for(State s:layer.states){
                requires(s.next);flag(s.time);flag(s.speedParam);
                relevant(s.clip,true);
                for(Driver d:s.drivers)flag(d.source);
            }
            for(Entry e:layer.entries)requires(e.routes);
            requires(layer.any);
        }
        int resolve(int to,Trigger cause){
            via=cause;
            for(int i=0;to<=-2 && i<16;i++){
                Entry e=layer.entries[-to-2];
                to=e.start;
                for(Route r:e.routes)if(test(r)){
                    if(bodyController() && via!=null)via=trigger(r,e.routes,via,layer);
                    to=r.to;break;
                }
            }
            return to<0?layer.entries[0].start:to;
        }
        boolean bodyController(){return layer.origin!=0 && layer.origin!=3;}
        float length(State s){return s.clip<0?1:Math.max(1/60f,graph.clips[s.clip].length);}
        void enter(int state,float offset){
            current=state;
            State s=layer.states[state];
            activeTrigger=via;
            auto=bodyController() && (via==Trigger.MOTION || via==Trigger.DEFAULT &&
                (layer.origin==1 || movement(s.time) || movement(s.speedParam) || movementTree(s.clip)));
            clock=offset*length(s);
            if(s.defaults)held.clear();
            for(Driver d:s.drivers)drive(d);
        }
        Route choose(Route[] routes,float before,float after){
            for(Route r:routes){
                if(r.exit){
                    float at=r.after;
                    if(at<1 && before>=1)at+=(float)Math.floor(before);
                    if(at<before && r.after<1)at++;
                    if(before>at || after<at)continue;
                }
                if(test(r) && (r.self || resolve(r.to,null)!=current))return r;
            }
            return null;
        }
        float velocity(State s){return s.speed*(s.speedParam>=0?read(s.speedParam):1);}
        void evaluate(float dt){
            if(!enabled)return;
            if(current<0)enter(resolve(-2,Trigger.DEFAULT),0);
            State s=layer.states[current];
            float before=clock/length(s);
            clock+=dt*velocity(s);
            if(previous>=0){
                fade+=dt;
                oldClock+=dt*velocity(layer.states[previous]);
                if(fade>=duration)previous=-1;
            }
            if(previous<0)for(int hop=0;hop<12;hop++){
                float after=clock/length(s);
                Route[] routes=layer.any;
                Route route=choose(routes,before,after);
                if(route==null){routes=s.next;route=choose(routes,before,after);}
                if(route==null)break;
                Trigger cause=bodyController()?trigger(route,routes,activeTrigger,layer):Trigger.DEFAULT;
                int target=resolve(route.to,cause);
                if(current==target)via=activeTrigger;
                duration=route.fade*(route.fixedTime?1:length(s));fade=0;
                boolean self=current==target;
                if(duration>0){previous=current;oldClock=clock;oldAuto=auto;}
                enter(target,route.offset);
                s=layer.states[current];before=clock/length(s);
                if(previous>=0 || self)break;
            }
            if(layer.weight<=0)return;
            if(layer.origin!=0)layerPose.reset();
            float k=previous<0?1:clamp(fade/duration,0,1);
            if(previous>=0){
                state(layer.states[previous],oldClock,1-k);
                if(oldAuto!=auto){publish(oldAuto,previous);layerPose.reset();}
            }
            state(s,clock,k);
            publish(auto,current);
            if(!s.defaults)for(var e:held.entrySet())values[e.getKey()]=e.getValue();
            for(int j=0;j<used;j++){
                int id=touched[j];
                float v=sum[id]/Math.max(mix[id],1e-8f);
                float w=clamp(layer.weight*mix[id],0,1);
                String type=graph.channels[id].kind;
                if(type.equals("swap") || type.equals("sound") || type.equals("enabled") || type.equals("active") || type.equals("masked"))w=w>=.5f?1:0;
                float result=values[id]+w*(v-(layer.additive?defaults[id]:values[id]));
                values[id]=Float.isFinite(result)?result:defaults[id];driven[id]=true;
                if(!s.defaults)held.put(id,values[id]);
                sum[id]=mix[id]=0;
            }
            used=0;
        }
        void publish(boolean motion,int state){
            if(layer.origin==0 || layerPose.primary==0)return;
            if(layer.origin==1 && motion)basePose.take(layerPose,1);
            else if(!neutral(state)){
                var out=motion?automatic:overlay;
                out.take(layerPose,layer.origin==4?4:layer.origin<=2?2:3);
            }
        }
        boolean neutral(int state){
            // MotionPlayer samples standard emotes from VRCEmote directly. Their
            // outgoing Action states must not take priority over a new menu pose.
            if(layer.origin==4 && pack.motions!=null){
                for(int sample:pack.motions.emote)if(sample==layerPose.primary)return true;
            }
            State entry=layer.states[layer.entries[0].start];
            if(entry.clip<0)return false;
            Clip neutral=graph.clips[entry.clip];
            if(neutral.body!=0 && neutral.body==layerPose.primary)return true;
            return state==layer.entries[0].start && neutral.children.length==0;
        }
        void state(State s,float t,float weight){
            if(s.clip<0 || weight<=0)return;
            float normalized=s.time>=0?clamp(read(s.time),0,1):t/length(s);
            sample(s.clip,normalized+s.offset,weight,s.time>=0);
        }
    }
    static float at(float[] keys,float time,boolean step){
        int left=0,right=keys.length/2;
        while(left<right){
            int mid=(left+right)>>>1;
            if(keys[mid*2]<=time)left=mid+1;else right=mid;
        }
        if(left==0)return keys[1];
        int i=(left-1)*2;
        if(step || i+2==keys.length)return keys[i+1];
        float t=(time-keys[i])/(keys[i+2]-keys[i]);
        return keys[i+1]+(keys[i+3]-keys[i+1])*t;
    }
    private void sample(int id,float progress,float weight,boolean scrub){
        if(weight<=1e-7f)return;
        Clip c=graph.clips[id];
        if(c.kind==-1){
            if(c.body>0)layerPose.add(c.body,scrub?clamp(progress,0,Math.nextDown(1f)):progress,weight);
            float t=c.loop && !scrub?progress-(float)Math.floor(progress):clamp(progress,0,1);
            for(Curve curve:c.curves){
                int k=curve.channel;
                boolean swap=graph.channels[k].kind.equals("swap") || graph.channels[k].kind.equals("sound");
                float v=at(curve.keys,t*c.length,swap);
                if(mix[k]==0)touched[used++]=k;
                if(swap){
                    if(weight>=mix[k]){sum[k]=weight*v;mix[k]=weight;}
                }else{sum[k]+=v*weight;mix[k]+=weight;}
            }
            return;
        }
        Branch[] children=c.children;
        if(children.length==0)return;
        float x=read(c.x),y=read(c.y);
        if(c.kind==0){
            int i=0;
            while(i+1<children.length && x>children[i].at)i++;
            if(i==0)branch(children[0],progress,weight,scrub);
            else{
                float gap=children[i].at-children[i-1].at;
                float blend=gap<=1e-7f?1:clamp((x-children[i-1].at)/gap,0,1);
                branch(children[i-1],progress,weight*(1-blend),scrub);
                branch(children[i],progress,weight*blend,scrub);
            }
        }else{
            float total=0;
            for(Branch b:children)total+=factor(c,b,x,y);
            if(total<=0)return;
            if(c.kind==4 && !c.normalize)total=1;
            for(Branch b:children)branch(b,progress,weight*(factor(c,b,x,y)/total),scrub);
        }
    }
    private float factor(Clip c,Branch b,float x,float y){
        if(c.kind==4)return Math.max(0,read(b.param));
        float dx=x-b.x,dy=y-b.y;
        return 1/(1e-8f+dx*dx+dy*dy);
    }
    private void branch(Branch b,float time,float weight,boolean scrub){
        sample(b.clip,time*b.speed+b.offset,weight,scrub);
    }
    void evaluate(float dt){
        elapsed+=dt;
        System.arraycopy(defaults,0,values,0,values.length);
        Arrays.fill(driven,false);
        overlay.reset();automatic.reset();basePose.reset();
        for(Track track:tracks)track.evaluate(dt);
        for(int i=0;i<active.length;i++)active[i]=graph.active[i]!=0;
        Arrays.fill(masked,false);
        for(Adjustment a:adjustments)a.begin();
        for(int i=0;i<values.length;i++){
            Channel c=graph.channels[i];
            switch(c.kind){
                case "active" -> active[c.target]=values[i]>=.5f;
                case "masked" -> masked[c.target]|=values[i]>=.5f;
                case "transform" -> {if(driven[i])adjustments[c.target].set(c.slot,values[i]);}
                case "parameter" -> {if(driven[i])set(c.target,values[i],false);}
            }
        }
        for(int i=1;i<active.length;i++){
            int parent=pack.nodes[i].parent();
            active[i]&=active[parent];masked[i]|=masked[parent];
        }
        for(int i=0;i<visible.length;i++)visible[i]=on(graph.meshes[i]);
        for(Gate g:graph.links)springs[g.bone]=active[g.bone] && on(g);
        for(int i=0;i<colliders.length;i++)colliders[i]=on(graph.shapes[i]);
        for(Adjustment a:adjustments)transform[a.node]=a.finish();
        for(Face f:graph.faces){
            if(driven[f.channel])continue;
            if(f.blink){
                double phase=elapsed%4.31;
                float blink=clamp(1-(float)Math.abs(phase-3.86f)/.09f,0,1);
                values[f.channel]=Math.max(values[f.channel],blink*100);
            }else if(f.viseme>0 && f.viseme==(int)get("Viseme"))
                values[f.channel]=Math.max(values[f.channel],get("Voice")*100);
        }
    }
    private boolean on(Gate g){return active[g.node] && values[g.channel]>=.5f;}
    int swap(int mesh,int slot){
        int[] indices=swaps[mesh];
        if(indices==null || slot>=indices.length || indices[slot]<0)return -1;
        return (int)values[indices[slot]];
    }
    float property(int mesh,int slot,float fallback){
        if(material[mesh]==null)return fallback;
        int i=material[mesh][slot];
        return i<0 || !driven[i]?fallback:values[i];
    }
    private static final class Adjustment {
        final int node;
        final float[] base=new float[13],data=new float[13];
        final Matrix4f parent,inv=new Matrix4f(),delta=new Matrix4f();
        final Quaternionf q=new Quaternionf();
        boolean euler,changed;
        Adjustment(Local l){
            node=l.node;
            System.arraycopy(l.position,0,base,0,3);System.arraycopy(l.rotation,0,base,3,4);
            System.arraycopy(l.angles,0,base,7,3);System.arraycopy(l.scale,0,base,10,3);
            parent=new Matrix4f().set(l.parent);
            begin();combine().invert(inv);
        }
        void begin(){System.arraycopy(base,0,data,0,13);euler=changed=false;}
        void set(int slot,float v){
            data[slot]=v;changed=true;
            if(slot>=7 && slot<=9)euler=true;
        }
        Matrix4f combine(){
            if(euler)q.rotationZ((float)Math.toRadians(data[9])).rotateX((float)Math.toRadians(data[7])).rotateY((float)Math.toRadians(data[8]));
            else{
                q.set(data[3],data[4],data[5],data[6]);
                if(q.lengthSquared()<1e-10f)q.identity();else q.normalize();
            }
            return delta.set(parent).translate(data[0],data[1],data[2]).rotate(q).scale(data[10],data[11],data[12]);
        }
        Matrix4f finish(){
            if(!changed || !inv.isFinite())return null;
            combine().mul(inv);
            return delta.isFinite()?delta:null;
        }
    }
}
