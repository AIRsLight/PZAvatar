package bridge;

import java.nio.file.*;
import java.util.*;
import static bridge.EffectData.*;

public final class EffectsCatalogTest {
    static void test(Path path)throws Exception{
        var pack=Pack.load(path);
        var hash=Avatars.fingerprint(path);
        String motion=path.getFileName().toString().replaceFirst("(?i)\\.pza$",".pzam");
        pack.motions=MotionSet.read(pack,path.resolveSibling(motion),hash);
        if(pack.motions==null)throw new AssertionError("No motions "+path);
        var a=new Avatars.Actor(new Avatars.Asset(hash,pack),-1,"");
        var peer=new Avatars.Actor(a.asset,730,"Test");
        String[] wire=Sync.state(a).split(":",-1);
        if(Sync.bits(a)>256 || !Sync.receive(peer,wire[1],wire[2],System.nanoTime()))throw new AssertionError("Sync failed");
        var rig=EffectsTest.rig(peer);
        int lamps=0,sources=0,sprites=0,silent=0,peak=0;
        for(var samples:pack.effects.sounds){
            int local=0;
            for(short v:samples)local=Math.max(local,Math.abs(v));
            peak=Math.max(peak,local);
            if(local==0)silent++;
        }
        var e=peer.effects;
        e.update(rig,EffectsTest.I,EffectsTest.I,0,0,0,1000000000L);
        int initial=e.count;
        int current=e.lights;
        int sub=0;
        for(var d:pack.effects.emitters){
            peer.fx.active[d.node]=true;
            if(d.gate>=0)peer.fx.values[d.gate]=1;
            if(d.kind==PARTICLE && d.links.length>0){
                if(d.tracks[8]>=0)peer.fx.values[d.tracks[8]]=1;
                if(d.tracks[12]>=0)peer.fx.values[d.tracks[12]]=2;
                sub+=d.links.length/3;
            }
            if(d.kind==LIGHT)lamps++;
            if(d.kind==SOUND)sources++;
            if(d.kind==PARTICLE)sprites++;
        }
        int max=0,children=0;
        e.reset();
        for(int i=0;i<240;i++){
            e.update(rig,EffectsTest.I,EffectsTest.I,i*.005,0,0,1100000000L+i*16666667L);
            max=Math.max(max,e.count);
            if(e.count>Effects.CAP || e.lights>Effects.MAX_LIGHTS)throw new AssertionError("budget");
            for(int k=0;k<e.count;k++){
                if(!e.sprites[k].point.isFinite())throw new AssertionError("non-finite particle");
                if(pack.effects.emitters[e.sprites[k].source].child)children++;
            }
        }
        System.out.println("PASS "+path.getFileName()+" light="+lamps+" sources="+sources+" clips="+pack.effects.sounds.length+
            " peak="+peak+" silent="+silent+" emitters="+sprites+" initialLive="+initial+" initialLight="+current+
            " maxLive="+max+" links="+sub+" childFrames="+children+" sync="+Sync.bits(a)+" sha="+hash);
        if(sources>0 && peak==0)throw new AssertionError("no audible samples");
    }
    public static void main(String[] args)throws Exception{
        for(String path:args)test(Path.of(path));
    }
}
