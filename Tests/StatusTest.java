package bridge;

import java.nio.file.*;
import java.util.*;
import zombie.characters.CharacterStat;
import zombie.characters.Stats;
import zombie.characters.Moodles.Moodles;
import zombie.scripting.objects.MoodleType;
import static zombie.characters.CharacterStat.*;

public final class StatusTest {
    private static final String[] keys=("Panic Sadness Stress Pain Boredom Anger Fatigue Exhaustion Hunger Thirst "+
        "Wetness Drunk Discomfort Bleeding Injury Sickness Cold Heat HeavyLoad").split(" ");
    private static final CharacterStat[] stats={PANIC,UNHAPPINESS,STRESS,PAIN,BOREDOM,ANGER,FATIGUE,ENDURANCE,
        HUNGER,THIRST,WETNESS,INTOXICATION,DISCOMFORT};
    private static final MoodleType[] icons={MoodleType.PANIC,MoodleType.UNHAPPY,MoodleType.STRESS,MoodleType.PAIN,
        MoodleType.BORED,MoodleType.ANGRY,MoodleType.TIRED,MoodleType.ENDURANCE,MoodleType.HUNGRY,MoodleType.THIRST,
        MoodleType.WET,MoodleType.DRUNK,MoodleType.UNCOMFORTABLE,MoodleType.BLEEDING,MoodleType.INJURED,
        MoodleType.SICK,MoodleType.HYPOTHERMIA,MoodleType.HYPERTHERMIA,MoodleType.HEAVY_LOAD};
    private static final class Levels extends Moodles {
        Levels(){super(null);}
        Map<MoodleType,Integer> levels=new HashMap<>();
        public int getMoodleLevel(MoodleType key){return levels.getOrDefault(key,0);}
    }
    private static void check(boolean ok,String key){if(!ok)throw new AssertionError(key);}
    private static void near(float got,float want,String key){
        check(Math.abs(got-want)<.0002f,key+" = "+got+" expected "+want);
    }
    private static FxGraph.Parameter input(String name,int type){
        var p=new FxGraph.Parameter();p.name=name;p.type=type;p.initial=1;return p;
    }
    private static void signals(){
        var g=new FxGraph();
        var raw=new Stats();
        var display=new Levels();
        g.parameters=new FxGraph.Parameter[keys.length];
        for(int type=0;type<3;type++){
            for(int i=0;i<keys.length;i++){
                String name="PZ_"+keys[i];
                g.parameters[i]=input(name,type);
                check(Builtins.is(name),"Unknown "+name);
            }
            float[] values=new float[keys.length];
            Arrays.fill(values,1);
            var reader=new PlayerStatus(g,values,true);
            check(reader.active(),"No inputs");
            for(float v:values)near(v,0,"Initial");
            for(int step=0;step<8;step++){
                for(int i=0;i<keys.length;i++){
                    int level=(step+i)%8-2;
                    display.levels.put(icons[i],level);
                    if(i<stats.length){
                        var stat=stats[i];
                        float strength=(i+step)%9/8f;
                        raw.set(stat,(stat==ENDURANCE?1-strength:strength)*stat.getMaximumValue());
                    }
                }
                reader.sample(values,raw,display);
                for(int i=0;i<keys.length;i++){
                    int level=Math.max(0,Math.min((step+i)%8-2,4));
                    float v=type==0?Math.min(level,1):type==1?level:i<stats.length?(i+step)%9/8f:level/4f;
                    near(values[i],v,keys[i]+" type "+type);
                }
            }
            reader.sample(values,null,null);
            for(float value:values)near(value,0,"Absent player data");
            Arrays.fill(values,1);
            var remote=new PlayerStatus(g,values,false);
            check(!remote.active(),"Remote private data");
            remote.sample(values,raw,display);
            for(float v:values)near(v,0,"Remote neutral");
        }
        g.parameters=new FxGraph.Parameter[]{input("PZ_PanicMode",0),input("pz_panic",2)};
        var user=new PlayerStatus(g,new float[2],true);
        check(!user.active() && !Builtins.is("PZ_PanicMode") && !Builtins.is("pz_panic"),"User name shadowed");
        System.out.println("PASS "+keys.length+" status inputs x 3 types, missing data, local-only scope and exact names");
    }
    private static void budget(Pack pack,boolean fill){
        var g=pack.fx;
        check(!new Animation(pack,true).status.active(),"Expected an unchanged avatar");
        if(fill && g.bits<Sync.MAX_BITS){
            int oldSize=g.parameters.length;
            g.parameters=Arrays.copyOf(g.parameters,oldSize+Sync.MAX_BITS-g.bits);
            for(int i=oldSize;i<g.parameters.length;i++){
                var q=g.parameters[i]=input("StatusTestBudget"+i,0);
                q.expression=q.network=true;
            }
            g.byName.clear();g.bits=0;
            g.validate(pack);
            check(g.bits==Sync.MAX_BITS,"Incomplete full budget fixture");
        }
        int n=g.parameters.length;
        g.parameters=Arrays.copyOf(g.parameters,n+keys.length);
        for(int i=0;i<keys.length;i++)g.parameters[n+i]=input("PZ_"+keys[i],i%3);
        int bits=g.bits;
        String schema=g.schema;
        g.byName.clear();g.bits=0;
        g.validate(pack);
        check(bits==g.bits && schema.equals(g.schema),"Status modified network layout");
        var asset=new Avatars.Asset("a".repeat(64),pack);
        var local=new Avatars.Actor(asset,-1,"");
        var remote=new Avatars.Actor(asset,31,"Remote");
        Avatars.self=local;
        try{
            var a=local.fx;
            var b=remote.fx;
            var raw=new Stats();var display=new Levels();
            for(var stat:stats)raw.set(stat,stat.getMaximumValue()*.5f);
            for(var icon:icons)display.levels.put(icon,3);
            String before=Sync.state(local);
            a.status.sample(a.parameters,raw,display);
            b.status.sample(b.parameters,raw,display);
            int dirty=a.dirty;
            for(int i=n;i<g.parameters.length;i++){
                check(a.read(i)>0,"No local data "+i);
                near(b.read(i),0,"Remote actor read private input");
                check(!a.set(i,0,false) && !b.set(i,1,true),"Writable status");
                check(!Controls.command("set",i,0) && !Controls.command("pin0",i,1),"Wheel overrides input");
                check("0".equals(Controls.get("shared",i,0)) && "0".equals(Controls.get("writable",i,0)),"Writable UI");
            }
            check(before.equals(Sync.state(local)) && Sync.bits(local)==bits && a.dirty==dirty,"Sync changed");
            check(Sync.receive(remote,g.schema,Sync.encode(a),System.nanoTime()),"Network decode");
            for(int i=n;i<g.parameters.length;i++)near(b.read(i),0,"Wire transmitted private input");
            System.out.println("PASS "+pack.name+" read-only status, identical payload, budget "+bits+"/256");
        }finally{Avatars.self=null;}
    }
    private static int shape(FxGraph g,int clip){
        var c=g.clips[clip];
        for(var curve:c.curves)if("morph".equals(g.channels[curve.channel].kind))return curve.channel;
        for(var child:c.children){
            int id=shape(g,child.clip);
            if(id>=0)return id;
        }
        return -1;
    }
    private static int channel(FxGraph g,String key){
        int index=g.byName.get(key);
        var clips=new LinkedHashSet<Integer>();
        for(int i=0;i<g.clips.length;i++)if(g.clips[i].kind==0 && g.clips[i].x==index)clips.add(i);
        for(var l:g.layers)if(l.origin==0)for(var s:l.states)for(var r:s.next)
            if(Arrays.stream(r.conditions).anyMatch(c->c.param==index) && s.clip>=0)clips.add(s.clip);
        for(int clip:clips){
            int channel=shape(g,clip);
            if(channel<0)continue;
            int target=g.channels[channel].target;
            check(Arrays.stream(g.morphs[target]).anyMatch(m->m.channel()==channel && m.frames().length>1 &&
                Arrays.stream(m.frames()).anyMatch(f->f.vertex().length>0)),"Missing shape geometry "+key);
            return channel;
        }
        throw new AssertionError("Missing state or morph "+key);
    }
    private static void fixture(Path path)throws Exception{
        var pack=Pack.load(path);
        var sidecar=path.resolveSibling(path.getFileName().toString().replace(".pza",".pzam"));
        if(Files.isRegularFile(sidecar)){
            pack.motions=MotionSet.read(pack,sidecar,Avatars.fingerprint(path));
            check(pack.motions!=null,"Motion graph not linked");
        }
        var local=new Animation(pack,true);
        var remote=new Animation(pack,false);
        var g=pack.fx;
        for(int t=0;t<3;t++){
            String key=new String[]{"PZ_Pain","PZ_Sadness","PZ_Panic"}[t];
            int i=g.byName.getOrDefault(key,-1);
            check(i>=0 && local.useful.get(i),"Unused parameter "+key);
            var q=g.parameters[i];
            check(!q.expression && !q.saved && !q.network && q.type==t,"Wrong metadata "+key);
        }
        int alarm=channel(g,"PZ_Panic"),sad=channel(g,"PZ_Sadness"),pain=channel(g,"PZ_Pain");
        check(alarm!=sad && pain!=sad && alarm!=pain,"Conflicting shape channels");
        var raw=new Stats();var display=new Levels();
        for(int k=0;k<=40;k++){
            int value=20-Math.abs(k-20),level=value/5;
            raw.set(PANIC,value*5);
            display.levels.put(MoodleType.UNHAPPY,level);
            display.levels.put(MoodleType.PAIN,value>0?1:0);
            local.status.sample(local.parameters,raw,display);
            local.evaluate(1/30f);
            remote.evaluate(1/30f);
            near(local.values[alarm],value*5,"Panic 1D");
            near(local.values[sad],level>=2?87:0,"Sadness Int threshold");
            near(local.values[pain],value>0?63:0,"Pain Bool");
            for(int id:new int[]{alarm,sad,pain})near(remote.values[id],0,"Remote shape");
        }
        System.out.println("PASS "+pack.name+" Unity/NDMF FX + motion graph, 41 ticks x 3 real morphs, remote neutral, "+g.bits+"/256");
    }
    public static void main(String[] args)throws Exception{
        signals();
        budget(Pack.load(Path.of(args[0])),false);
        budget(Pack.load(Path.of(args[0])),true);
        for(int i=1;i<args.length;i++)fixture(Path.of(args[i]));
    }
}
