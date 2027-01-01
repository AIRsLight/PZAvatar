package bridge;

import java.util.*;
import zombie.iso.IsoCell;
import zombie.iso.IsoLightSource;
import static bridge.Builtins.clamp;

// IsoLightSource is a tile light. Keep exact per-bone spot cones in the character shader.
final class SceneLights {
    record Preview(int x,int y,int radius,int r,int g,int b){}
    private record Entry(IsoCell cell,IsoLightSource light,Preview data,int x,int y,int z){}
    private static final Map<Avatars.Actor,Entry> live=new IdentityHashMap<>();
    private static long next;
    static Preview project(float x,float y,float radius,float red,float green,float blue){
        if(!Float.isFinite(x+y+radius+red+green+blue) || Math.max(red,Math.max(green,blue))<.025f)return null;
        return new Preview(Math.round(clamp(x,-2,2)),Math.round(clamp(y,-2,2)),Math.round(clamp(radius,1,5)),
            Math.round(clamp(red*12,0,12)),Math.round(clamp(green*12,0,12)),Math.round(clamp(blue*12,0,12)));
    }
    private static void remove(Entry e){
        if(e==null)return;
        e.light.active=false;e.light.life=0;
        try{e.cell.removeLamppost(e.light);}catch(RuntimeException | LinkageError ignored){}
    }
    static void clear(boolean peersOnly){
        live.entrySet().removeIf(e->{
            if(peersOnly && e.getKey().id<0)return false;
            remove(e.getValue());return true;
        });
        next=0;
    }
    static void tick(Avatars.Actor self,Collection<Avatars.Actor> peers,long now){
        if(now<next)return;
        next=now+125000000L;
        Set<Avatars.Actor> keep=Collections.newSetFromMap(new IdentityHashMap<>());
        try{
            if(self!=null)update(self,now,keep);
            for(var actor:peers){
                if(keep.size()>=12)break;
                update(actor,now,keep);
            }
        }catch(RuntimeException | LinkageError e){
            next=now+5000000000L;
            System.err.println("[PZA] Area lighting unavailable: "+e);
        }
        live.entrySet().removeIf(e->{
            if(keep.contains(e.getKey()))return false;
            remove(e.getValue());return true;
        });
    }
    private static void update(Avatars.Actor a,long now,Set<Avatars.Actor> keep){
        if(a.failed || !a.allows(Avatars.LIGHTS) || a.player==null)return;
        Preview data=a.effects.preview;
        if(data==null || now-a.effects.drawn>400000000L)return;
        var player=a.player;
        IsoCell cell=player.getCell();
        if(cell==null)return;
        int x=(int)Math.floor(player.getX())+data.x,y=(int)Math.floor(player.getY())+data.y,z=(int)Math.floor(player.getZ());
        var old=live.get(a);
        if(old==null || old.cell!=cell || old.x!=x || old.y!=y || old.z!=z || !data.equals(old.data) || old.light.life==0){
            remove(live.remove(a));
            var light=new IsoLightSource(x,y,z,data.r/32f,data.g/32f,data.b/32f,data.radius);
            cell.addLamppost(light);
            live.put(a,new Entry(cell,light,data,x,y,z));
        }
        keep.add(a);
    }
}
