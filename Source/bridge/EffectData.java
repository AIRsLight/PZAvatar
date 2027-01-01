package bridge;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.io.IOException;
import java.util.Arrays;

final class EffectData {
    static final int LIGHT=0,SOUND=1,PARTICLE=2,RATE=22050;
    private static final EffectData EMPTY=new EffectData(new Emitter[0],new short[0][]);
    public static final class Emitter {
        public int kind,node,gate,image,shape,limit;
        public boolean loop,play,world,add,spot;
        public boolean child,hidden;
        public float[] links={};
        public float unit,duration,delay,radius,angle;
        public float[] forward,up,extent,v,burst,over,spread,tint;
        final int[] tracks=new int[14];
        public Emitter(){Arrays.fill(tracks,-1);}
        float value(Animation fx,int slot){
            int channel=tracks[slot];
            return channel<0?v[slot]:fx.values[channel];
        }
        boolean active(Animation fx){
            return fx!=null && fx.active[node] && !fx.masked[node] && (gate<0 || fx.values[gate]>=.5f);
        }
        void validate(Pack pack){
            valid(node>=0 && node<pack.nodes.length && kind>=0 && kind<=PARTICLE);
            valid(gate==-1 || gate>=0 && gate<pack.fx.channels.length && pack.fx.channels[gate].kind.equals("enabled"));
            valid(image>=-1 && image<pack.images.length);
            vector(forward,3);vector(up,3);vector(v,14);vector(tint,4);
            valid(unit>0 && unit<=100);
            if(kind==PARTICLE){
                valid(limit>=1 && limit<=256 && shape>=0 && shape<=4);
                valid(duration>=.019f && duration<=600 && delay>=0 && delay<=60);
                valid(radius>=0 && radius<=20 && angle>=0 && angle<=90);
                valid(burst!=null && burst.length<=128 && burst.length%2==0);
                valid(links!=null && links.length<=48 && links.length%3==0);
                vector(links,links.length);
                vector(burst,burst.length);vector(over,45);vector(spread,3);
                if(shape==3)vector(extent,3);
            }
        }
    }
    final Emitter[] emitters;
    final short[][] sounds;
    private EffectData(Emitter[] e,short[][] s){emitters=e;sounds=s;}
    private static void vector(float[] v,int size){
        valid(v!=null && v.length==size);
        for(float f:v)valid(Float.isFinite(f) && Math.abs(f)<1000000);
    }
    private static void valid(boolean ok){if(!ok)throw new IllegalArgumentException("Invalid avatar effect");}
    private static boolean soundIndex(float v,int n){return v>=-1 && v<n && v==(int)v;}
    private static void checkLinks(Emitter[] items,int index,byte[] state){
        valid(state[index]!=1);
        if(state[index]==2)return;
        state[index]=1;
        float[] links=items[index].links;
        for(int k=0;k<links.length;k+=3)checkLinks(items,(int)links[k],state);
        state[index]=2;
    }
    static EffectData read(ByteBuffer data,Pack pack,boolean extended)throws IOException{
        int count=extended?data.getInt():0;
        valid(!extended || count>=1 && count<=328 && pack.fx!=null);
        Emitter[] items=new Emitter[count];
        int[] limits={24,48,256};
        ObjectMapper mapper=extended?new ObjectMapper():null;
        for(int i=0;i<count;i++){
            int n=data.getInt();
            valid(n>=2 && n<=8192 && n<=data.remaining());
            byte[] json=new byte[n];
            data.get(json);
            Emitter e=items[i]=mapper.readValue(json,Emitter.class);
            e.validate(pack);
            valid(--limits[e.kind]>=0);
        }
        for(int i=0;i<count;i++){
            Emitter e=items[i];
            if(e.kind!=PARTICLE)continue;
            for(int k=0;k<e.links.length;k+=3){
                int dest=(int)e.links[k];
                valid(dest>=0 && dest<count && dest!=i && dest==e.links[k]);
                valid(items[dest].kind==PARTICLE && items[dest].child);
                valid(e.links[k+1]>=0 && e.links[k+1]<=2 && e.links[k+1]==(int)e.links[k+1]);
                valid(e.links[k+2]>=0 && e.links[k+2]<=1);
            }
        }
        byte[] state=new byte[count];
        for(int i=0;i<count;i++)if(items[i].kind==PARTICLE)checkLinks(items,i,state);
        int clips=extended?data.getInt():0;
        valid(clips>=0 && clips<=64);
        short[][] sounds=new short[clips][];
        int left=90*RATE;
        for(int i=0;i<clips;i++){
            int n=data.getInt();
            valid(n>0 && n<=left && n<=RATE*15 && n<=data.remaining()/2);
            left-=n;
            data.asShortBuffer().get(sounds[i]=new short[n]);
            data.position(data.position()+n*2);
        }
        for(Emitter e:items)if(e.kind==SOUND)valid(soundIndex(e.v[10],clips));
        if(pack.fx!=null){
            var channels=pack.fx.channels;
            for(int i=0;i<channels.length;i++){
                var c=channels[i];
                boolean sound=c.kind.equals("sound");
                if(!sound && !c.kind.equals("effect"))continue;
                valid(c.target>=0 && c.target<count && c.slot>=0 && c.slot<14);
                Emitter e=items[c.target];
                valid(e.tracks[c.slot]==-1 && sound==(c.slot==10));
                if(sound)valid(e.kind==SOUND && soundIndex(c.initial,clips));
                e.tracks[c.slot]=i;
            }
            if(extended)for(var clip:pack.fx.clips)for(var curve:clip.curves)
                if(channels[curve.channel].kind.equals("sound"))
                    for(int i=1;i<curve.keys.length;i+=2)valid(soundIndex(curve.keys[i],clips));
        }
        return extended?new EffectData(items,sounds):EMPTY;
    }
}
