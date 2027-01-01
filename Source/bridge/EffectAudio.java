package bridge;

import javax.sound.sampled.*;
import java.util.*;
import zombie.characters.IsoPlayer;
import static bridge.Builtins.clamp;
import static bridge.EffectData.*;

// One bounded stereo mixer. The game thread publishes commands, only the daemon touches the device.
final class EffectAudio {
    private static final Object lock=new Object();
    private static final List<Voice> voices=new ArrayList<>();
    private static Thread output;
    private static long retry;
    static final class Voice {
        int id=-1;
        boolean playing,loop,remote;
        short[] pcm;
        float left,right,pitch;
        double cursor;
        long tick;
    }
    static void tick(Avatars.Actor self,Collection<Avatars.Actor> peers,long now){
        if(self==null && peers.isEmpty())return;
        try{
            IsoPlayer listener=IsoPlayer.getInstance();
            if(listener==null || zombie.core.Core.soundDisabled || zombie.GameTime.isGamePaused()){
                stopAll();return;
            }
            float volume=zombie.SoundManager.instance==null?0:clamp(zombie.SoundManager.instance.getSoundVolume(),0,1);
            if(self!=null)collect(self,listener,now,volume);
            for(var a:peers)collect(a,listener,now,volume);
            synchronized(lock){
                voices.removeIf(v->v.tick!=now);
                if(!voices.isEmpty() && output==null && now>=retry){
                    output=new Thread(EffectAudio::run,"PZA sound effects");
                    output.setDaemon(true);
                    output.start();
                }
            }
        }catch(RuntimeException | LinkageError e){stopAll();}
    }
    private static void collect(Avatars.Actor a,IsoPlayer listener,long now,float volume){
        if(a.failed || a.fx==null || a.effects.voices.length==0 || !a.allows(Avatars.SOUNDS))return;
        float distance=0,pan=0;
        if(a.id>=0){
            IsoPlayer p=a.player;
            if(p==null || now-a.effects.drawn>450000000L)return;
            float x=p.getX()-listener.getX(),y=p.getY()-listener.getY(),z=(p.getZ()-listener.getZ())*2.45f;
            distance=(float)Math.sqrt(x*x+y*y+z*z);
            if(!Float.isFinite(distance) || distance>24)return;
            pan=clamp((x-y)/Math.max(distance*1.4142f,2),-1,1);
        }
        synchronized(a){
            if(a.id>=0)a.advance(now);
            synchronized(lock){sample(a,now,volume,distance,pan);}
        }
    }
    static void sample(Avatars.Actor actor,long now,float volume,float distance,float pan){
        var data=actor.asset.pack.effects;
        var fx=actor.fx;
        int total=0;
        for(int i=0;i<data.emitters.length;i++){
            var e=data.emitters[i];
            if(e.kind!=SOUND)continue;
            var v=actor.effects.voices[i];
            int id=Math.round(e.value(fx,10));
            boolean on=e.active(fx) && id>=0 && id<data.sounds.length;
            if(!on || !actor.allows(Avatars.SOUNDS)){
                v.id=-1;v.playing=false;voices.remove(v);continue;
            }
            boolean trigger=v.id!=id;
            if(trigger){v.id=id;v.playing=e.play || e.tracks[10]>=0;v.cursor=0;}
            if(!v.playing)continue;
            float near=clamp(e.value(fx,6),.3f,3),far=clamp(e.value(fx,7),near+.1f,24);
            float fade=clamp((far-distance)/(far-near),0,1)*Math.min(1,near/Math.max(distance,.01f));
            float gain=volume*clamp(e.value(fx,4),0,1)*fade*.34f;
            if(!Float.isFinite(gain) || total>=4 || !voices.contains(v) && voices.size()>=16){
                if(!e.loop && trigger)v.playing=false;
                continue;
            }
            if(gain<.0001f && e.loop)continue;
            total++;
            float side=pan*clamp(e.value(fx,8),0,1);
            v.left=gain*(1-Math.max(0,side));v.right=gain*(1+Math.min(0,side));
            v.pcm=data.sounds[id];v.pitch=clamp(e.value(fx,5),.1f,3);v.loop=e.loop;
            v.tick=now;v.remote=actor.id>=0;
            if(!voices.contains(v))voices.add(v);
        }
    }
    static void stopRemote(){synchronized(lock){voices.removeIf(v->v.remote);}}
    static void stopAll(){synchronized(lock){voices.clear();}}
    static int mix(byte[] buffer,long now){
        synchronized(lock){
            voices.removeIf(v->!v.playing || now-v.tick>350000000L || v.remote &&
                (!Avatars.allowed(Avatars.SOUNDS) || !Avatars.allowed(Avatars.AVATAR)));
            if(voices.isEmpty())return 0;
            for(int j=0;j<buffer.length;j+=4){
                float l=0,r=0;
                for(int i=0;i<voices.size();i++){
                    Voice v=voices.get(i);
                    if(!v.playing)continue;
                    if(v.cursor>=v.pcm.length){
                        if(!v.loop){v.playing=false;continue;}
                        v.cursor%=v.pcm.length;
                    }
                    int k=(int)v.cursor;
                    float x=v.pcm[k];
                    if(k+1<v.pcm.length)x+=(v.pcm[k+1]-x)*(v.cursor-k);
                    l+=x*v.left;r+=x*v.right;
                    v.cursor+=v.pitch;
                }
                int a=Math.round(clamp(l,-30000,30000)),b=Math.round(clamp(r,-30000,30000));
                buffer[j]=(byte)a;buffer[j+1]=(byte)(a>>8);buffer[j+2]=(byte)b;buffer[j+3]=(byte)(b>>8);
            }
            return voices.size();
        }
    }
    private static void run(){
        AudioFormat fmt=new AudioFormat(RATE,16,2,true,false);
        try(SourceDataLine line=AudioSystem.getSourceDataLine(fmt)){
            byte[] buffer=new byte[4*256];
            line.open(fmt,buffer.length*4);line.start();
            int idle=0;
            while(idle<35){
                if(mix(buffer,System.nanoTime())==0){idle++;Arrays.fill(buffer,(byte)0);}
                else idle=0;
                line.write(buffer,0,buffer.length);
            }
            line.stop();line.flush();
        }catch(Exception | LinkageError e){
            synchronized(lock){retry=System.nanoTime()+30000000000L;}
            System.err.println("[PZA] Sound output unavailable: "+e);
        }finally{synchronized(lock){output=null;}}
    }
}
