package bridge;

import java.util.*;
import zombie.characters.CharacterStat;
import zombie.characters.Stats;
import zombie.characters.Moodles.Moodles;
import zombie.scripting.objects.MoodleType;

/** Read-only Animator inputs. The type in the controller selects strength, level or presence. */
final class PlayerStatus {
    private enum Signal {
        Panic(CharacterStat.PANIC,MoodleType.PANIC),
        Sadness(CharacterStat.UNHAPPINESS,MoodleType.UNHAPPY),
        Stress(CharacterStat.STRESS,MoodleType.STRESS),
        Pain(CharacterStat.PAIN,MoodleType.PAIN),
        Boredom(CharacterStat.BOREDOM,MoodleType.BORED),
        Anger(CharacterStat.ANGER,MoodleType.ANGRY),
        Fatigue(CharacterStat.FATIGUE,MoodleType.TIRED),
        Exhaustion(CharacterStat.ENDURANCE,MoodleType.ENDURANCE),
        Hunger(CharacterStat.HUNGER,MoodleType.HUNGRY),
        Thirst(CharacterStat.THIRST,MoodleType.THIRST),
        Wetness(CharacterStat.WETNESS,MoodleType.WET),
        Drunk(CharacterStat.INTOXICATION,MoodleType.DRUNK),
        Discomfort(CharacterStat.DISCOMFORT,MoodleType.UNCOMFORTABLE),
        Bleeding(null,MoodleType.BLEEDING),
        Injury(null,MoodleType.INJURED),
        Sickness(null,MoodleType.SICK),
        Cold(null,MoodleType.HYPOTHERMIA),
        Heat(null,MoodleType.HYPERTHERMIA),
        HeavyLoad(null,MoodleType.HEAVY_LOAD);
        final CharacterStat stat;
        final MoodleType icon;
        Signal(CharacterStat stat,MoodleType icon){this.stat=stat;this.icon=icon;}
    }
    private static final Map<String,Signal> names=new HashMap<>();
    static {for(Signal s:Signal.values())names.put("PZ_"+s.name(),s);}
    static boolean is(String name){return name!=null && name.startsWith("PZ_") && names.containsKey(name);}
    private record Binding(int id,int type,Signal signal) {}
    private final Binding[] bindings;
    PlayerStatus(FxGraph graph,float[] parameters,boolean local){
        var inputs=new ArrayList<Binding>();
        for(int i=0;i<graph.parameters.length;i++){
            var p=graph.parameters[i];
            var signal=names.get(p.name);
            if(signal==null)continue;
            if(local)inputs.add(new Binding(i,p.type,signal));
            parameters[i]=0;
        }
        bindings=inputs.toArray(Binding[]::new);
    }
    boolean active(){return bindings.length!=0;}
    void sample(float[] values,Stats stats,Moodles moodles){
        for(var b:bindings){
            var s=b.signal;
            if(b.type==2 && s.stat!=null){
                if(stats==null){values[b.id]=0;continue;}
                float raw=stats.get(s.stat);
                float min=s.stat.getMinimumValue(),span=s.stat.getMaximumValue()-min;
                if(!Float.isFinite(raw) || !(span>0)){values[b.id]=0;continue;}
                float strength=Builtins.clamp((raw-min)/span,0,1);
                values[b.id]=s==Signal.Exhaustion?1-strength:strength;
            }else{
                int level=moodles==null?0:Math.min(4,Math.max(0,moodles.getMoodleLevel(s.icon)));
                values[b.id]=b.type==0?Math.min(level,1):b.type==1?level:level*.25f;
            }
        }
    }
}
