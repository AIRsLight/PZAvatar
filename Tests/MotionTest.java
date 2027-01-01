package bridge;

import static bridge.MotionSet.*;
import java.util.*;
import java.nio.*;
import java.nio.file.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;

public final class MotionTest {
    static void require(boolean good,String reason){if(!good)throw new AssertionError(reason);}
    private static void invalid(Pack pack,Path bad,String key,byte[] bytes)throws Exception{
        var original=pack.fx;
        Files.write(bad,bytes);
        try{
            MotionSet.read(pack,bad,key);
            throw new AssertionError("damaged motion file accepted");
        }catch(java.io.IOException expected){
            require(pack.fx==original && pack.motions==null,"partly installed motion graph");
        }
    }
    private static void rejectBadFiles(Pack pack,Path file,String key)throws Exception{
        Path tmp=Files.createTempFile("pza-invalid-", ".pzam");
        try{
            byte[] data=Files.readAllBytes(file);
            invalid(pack,tmp,key,Arrays.copyOf(data,data.length-1));
            data[4]^=1;
            invalid(pack,tmp,key,data);
            data[4]^=1;
            ByteBuffer buffer=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            buffer.putFloat(data.length-4,Float.NaN);
            invalid(pack,tmp,key,data);
            data=Files.readAllBytes(file);
            buffer=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            int offset=4+32+COUNT*4;
            int length=buffer.getInt(offset);
            var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
            var graph=mapper.readTree(data,offset+4,length);
            ((com.fasterxml.jackson.databind.node.ObjectNode)graph.get("parameters").get(0)).put("network",true);
            byte[] modified=mapper.writeValueAsBytes(graph);
            var bad=ByteBuffer.allocate(data.length-length+modified.length).order(ByteOrder.LITTLE_ENDIAN);
            bad.put(data,0,offset).putInt(modified.length).put(modified);
            bad.put(data,offset+4+length,data.length-offset-4-length);
            invalid(pack,tmp,key,bad.array());
            new Animation(pack,true).evaluate(.04f);
            System.out.println("PASS: truncated, mismatched, non-finite and network-mutating motion data rejected, FX intact");
        }finally{Files.deleteIfExists(tmp);}
    }
    private static Vector3f position(Rig r,int id){
        return r.pose[id].transformPosition(r.pack.nodes[id].rest(),new Vector3f());
    }
    static void verify(Rig r){
        var set=r.pack.motions;
        for(int j=0;j<COUNT;j++){
            int id=set.map[j],parent=set.parents[j];
            if(id<0 || parent<0)continue;
            int above=set.map[parent];
            float bind=r.pack.nodes[id].rest().distance(r.pack.nodes[above].rest());
            float actual=position(r,id).distance(position(r,above));
            require(Math.abs(actual-bind)<.00008f,r.pack.name+" changed length "+j+" "+actual+" vs "+bind);
        }
        for(int s=0;s<2;s++){
            var pivot=r.pose[r.hands.wrist[s]].transformPosition(r.hands.palm[s],new Vector3f());
            var mapped=r.humanoid.item[s].transformPosition(r.humanoid.originalGrip[s],new Vector3f());
            require(pivot.distance(mapped)<.00003f,"item detached from grip "+r.pack.name);
        }
    }
    static void checkHands(Pack pack,Map<String,Integer> ids,FloatBuffer bone){
        var r=new Rig(pack,ids,null);
        for(int k=0;k<4;k++){
            r.equipment=k;
            r.update(bone,1_000_000_000L+k*300_000_000L);
            for(int s=0;s<2;s++)for(int f=0;f<5;f++){
                int[] finger=r.hands.ids[s];
                int base=finger[f*3],middle=finger[f*3+1],tip=finger[f*3+2];
                require(base>=0 && middle>=0 && tip>=0,"finger map "+s+" "+f);
                var ray=position(r,tip).sub(position(r,base)).normalize();
                var rest=pack.nodes[tip].rest().sub(pack.nodes[base].rest(),new Vector3f()).normalize();
                r.pose[r.hands.wrist[s]].transformDirection(rest);
                float angle=ray.angle(rest);
                boolean closed=(k&(1<<s))!=0;
                if(f>0){
                    var inside=r.pose[r.hands.wrist[s]].transformDirection(r.hands.inward[s],new Vector3f());
                    require(closed?angle>.91f && ray.dot(inside)>.73f:angle>.12f && angle<.72f,"finger curl "+angle);
                    var center=r.pose[r.hands.wrist[s]].transformPosition(r.hands.palm[s],new Vector3f());
                    if(closed)require(position(r,tip).distance(center)<r.hands.width[s]*1.10f,"finger beyond grip");
                }
            }
        }
    }
    private static void checkTransition(Pack pack,Map<String,Integer> ids,FloatBuffer bone){
        var r=new Rig(pack,ids,null);
        var player=r.motion=new MotionPlayer(pack.motions);
        long now=1_000_000_000L;
        r.update(bone,now);
        int arm=pack.motions.map[11];
        var before=new Matrix4f(r.pose[arm]);
        player.action=pack.motions.emote[2];
        player.selected.add(player.action,.4f,1);
        r.update(bone,now+=16_666_667);
        require(before.equals(r.pose[arm],.00002f),"snap on first action frame "+pack.name);
        r.update(bone,now+=75_000_000);
        var middle=new Matrix4f(r.pose[arm]);
        r.update(bone,now+=80_000_000);
        var after=new Matrix4f(r.pose[arm]);
        require(!before.equals(middle,.001f) && !after.equals(middle,.001f),"missing interpolation "+pack.name);
        player.action=0;
        r.update(bone,now+=16_666_667);
        require(after.equals(r.pose[arm],.00002f),"snap on first exit frame "+pack.name);
        r.update(bone,now+=160_000_000);
        require(before.equals(r.pose[arm],.00002f),"pose not restored "+pack.name);
    }
    private static void checkLoop(Avatars.Asset asset){
        var a=new Avatars.Actor(asset,-1,"");
        var m=a.motion;
        int marker=a.fx.graph.byName.get("VRCEmote");
        for(int value:new int[]{2,4,5,10,13}){
            int id=m.set.emote[value];
            if(id==0)continue;
            a.fx.set(marker,value,false);
            long start=1_000_000_000L;
            a.fx.evaluate(.04f);m.resolve(a.fx,start);
            var clip=m.set.samples.get(id-1);
            for(int cycle=0;cycle<12;cycle++){
                for(int step=0;step<5;step++){
                    float f=(step+.5f)/5;
                    long now=start+Math.round((cycle+(double)f)*clip.duration()*1e9);
                    a.fx.evaluate(.1f);m.resolve(a.fx,now);
                    require(m.action==id && Math.abs(m.phase-f)<.0001f,"loop "+asset.pack.name+" "+value+" cycle "+cycle);
                }
            }
            a.fx.set(marker,0,false);
            for(int step=0;step<35;step++){
                a.fx.evaluate(.1f);m.resolve(a.fx,start+100_000_000_000L+step*100_000_000L);
            }
            require(m.action==0,"loop did not stop");
        }
    }
    private static void checkSteps(Avatars.Asset asset,Map<String,Integer> ids,FloatBuffer bones){
        var a=new Avatars.Actor(asset,-1,"");
        var r=new Rig(asset.pack,ids,a.fx);
        var m=r.motion=a.motion;
        m.enabled=true;
        long now=1_000_000_000L;
        for(int slot:new int[]{WALK,RUN,SPRINT,SNEAK,BACK,LEFT,RIGHT}){
            m.side=slot==LEFT?-1.5f:slot==RIGHT?1.5f:0;
            m.forward=slot==BACK?-1.5f:slot==RUN?3.5f:slot==SPRINT?5:m.side==0?1.5f:0;
            a.fx.input("VelocityX",m.side);a.fx.input("VelocityZ",m.forward);
            a.fx.input("Upright",slot==SNEAK?.65f:1);
            float min=1,max=-1,low=1,high=-1;
            for(int f=0;f<110;f++){
                m.last=now+=25_000_000;
                m.choose(now,.025f,true,slot==RUN,slot==SPRINT,slot==SNEAK,false);
                a.fx.evaluate(.025f);m.resolve(a.fx,now);
                r.update(bones,now);
                if(f<15)continue;
                verify(r);
                var l=position(r,m.set.map[16]);var right=position(r,m.set.map[19]);
                float step=m.dirX*(l.x-right.x)+m.dirZ*(l.z-right.z);
                if(m.side!=0)require(l.x>right.x,"crossed ankles "+asset.pack.name);
                min=Math.min(min,step);max=Math.max(max,step);
                low=Math.min(low,l.y-right.y);high=Math.max(high,l.y-right.y);
            }
            boolean travel=m.side!=0?max-min>.13f:max>.059f && min<-.059f;
            require(travel && low<-.017f && high>.017f,
                "stationary feet "+asset.pack.name+" "+slot+" stride="+min+","+max+" lift="+low+","+high);
        }
        System.out.println("GAIT "+asset.pack.name+" 7 directions and speeds, alternating contact");
    }
    private static void checkMovement(Avatars.Asset asset){
        var a=new Avatars.Actor(asset,-1,"");
        var fx=a.fx;
        var m=a.motion;
        m.enabled=true;
        int[] states={STAND,WALK,RUN,SPRINT,BACK,LEFT,RIGHT,CROUCH,SNEAK,JUMP,FALL,LAND,STAND};
        long now=1_000_000_000L;
        for(int slot:states){
            boolean move=slot==WALK || slot==RUN || slot==SPRINT || slot==BACK || slot==LEFT || slot==RIGHT || slot==SNEAK;
            boolean sneak=slot==SNEAK || slot==CROUCH;
            boolean air=slot==JUMP || slot==FALL;
            m.side=slot==LEFT?-1.5f:slot==RIGHT?1.5f:0;
            m.forward=slot==BACK?-1.5f:slot==RUN?3.5f:slot==SPRINT?5:move && m.side==0?1.5f:0;
            fx.input("VelocityX",m.side);fx.input("VelocityZ",m.forward);
            fx.input("VelocityMagnitude",Math.abs(m.side)+Math.abs(m.forward));
            fx.input("Upright",sneak?.65f:1);fx.input("Grounded",air?0:1);
            for(int step=0;step<(slot==LAND?3:slot==JUMP?5:16);step++){
                m.last=now+=40_000_000L;
                m.choose(now,.04f,move,slot==RUN,slot==SPRINT,sneak,air);
                fx.evaluate(.04f);m.resolve(fx,now);
                require(m.action==0,"unexpected locomotion override "+asset.pack.name+" slot="+slot+" "+m.manual());
            }
            require(m.slot==slot,"locomotion state "+slot+" -> "+m.slot);
            if(move && m.set.base[slot]==null && m.locomotion.size>0){
                boolean animated=false;
                for(int i=0;i<m.locomotion.size;i++)
                    animated|=m.set.samples.get(m.locomotion.active[i]-1).frames()>1;
                require(animated,"stationary proxy selected for movement "+asset.pack.name);
            }
        }
        m.enabled=false;
        m.resolve(fx,now);
        require(!m.useBase() && m.locomotion.size==0,"Base disabled");
    }
    private static void checkBudget(Avatars.Asset asset){
        var g=asset.pack.fx;
        int marker=g.byName.get("VRCEmote");
        if(g.parameters[marker].expression || g.bits>247)return;
        int bits=g.bits;
        var schema=g.schema;
        var params=g.parameters;
        var indices=g.network;
        try{
            for(int cost:new int[]{247,248,255,256}){
                int extra=cost-bits;
                g.bits=cost;
                g.schema=(bits==0?"":schema)+"b".repeat(extra);
                g.network=Arrays.copyOf(indices,indices.length+extra);
                g.parameters=Arrays.copyOf(params,params.length+extra);
                for(int i=0;i<extra;i++){
                    var p=new FxGraph.Parameter();
                    p.name="fixture-"+i;p.expression=p.network=true;
                    g.parameters[params.length+i]=p;
                    g.network[indices.length+i]=params.length+i;
                }
                var a=new Avatars.Actor(asset,-1,"");
                var b=new Avatars.Actor(asset,1,"fixture");
                a.motion.enabled=true;
                a.fx.set(marker,255,false);
                String[] state=Sync.state(a).split(":");
                require(Sync.bits(a)==(cost==247?256:Math.min(cost+1,256)),"budget "+cost);
                require(Sync.receive(b,state[1],state[2],1),"at limit "+cost);
                require(b.motion.enabled==(cost<256) && b.fx.read(marker)==(cost==247?255:0),"extras "+cost);
                require(!Sync.receive(b,g.schema+"bi","00".repeat(33),2),"over limit received");
            }
        }finally{
            g.bits=bits;g.schema=schema;g.network=indices;g.parameters=params;
        }
        System.out.println("PASS: Base and emote budget at 247, 248, 255 and 256 bits");
    }
    public static void main(String[] args)throws Exception{
        int trials=0,actions=0;
        var ids=new TreeMap<String,Integer>();
        Rig.bind.keySet().stream().sorted().forEach(n->ids.put(n,ids.size()));
        FloatBuffer bone=BufferUtils.createFloatBuffer(ids.size()*16);
        for(int i=0;i<ids.size();i++)new Matrix4f().get(i*16,bone);
        for(int n=1;n<args.length;n++){
            var path=Path.of(args[n]);var pack=Pack.load(path);
            var key=Avatars.fingerprint(path);
            var file=Path.of(args[0],path.getFileName().toString().replaceFirst("(?i)\\.pza6?$",".pzam"));
            if(!Files.exists(file))file=Path.of(args[0],key+".pzam");
            checkHands(pack,ids,bone);
            if(n==1)rejectBadFiles(pack,file,key);
            var set=pack.motions=MotionSet.read(pack,file,key);
            require(set!=null,"missing "+file);
            checkHands(pack,ids,bone);
            checkTransition(pack,ids,bone);
            var actor=new Avatars.Actor(new Avatars.Asset(key,pack),-1,"");
            checkMovement(actor.asset);
            checkSteps(actor.asset,ids,bone);
            checkLoop(actor.asset);
            if(n==1)checkBudget(actor.asset);
            var peer=new Avatars.Actor(actor.asset,7,"Test");
            var r=new Rig(pack,ids,null);
            var player=r.motion=actor.motion;
            long now=1_000_000_000L;
            player.enabled=true;
            require(Sync.room(actor),"no sync budget "+pack.name);
            for(int slot=1;slot<16;slot++){
                player.slot=slot;
                for(int step=0;step<4;step++){
                    now+=80_000_000L;
                    r.update(bone,now);
                    verify(r);trials++;
                }
            }
            player.combat=true;
            r.update(bone,now+=20_000_000);
            var vanilla=new Rig(pack,ids,null);
            vanilla.update(bone,now);
            for(int i=0;i<BODY;i++)if(set.map[i]>=0)
                require(vanilla.pose[set.map[i]].equals(r.pose[set.map[i]],.000002f),"combat did not bypass Base");
            var fx=actor.fx;
            int marker=fx.graph.byName.get("VRCEmote");
            for(int id=1;id<set.emote.length;id++){
                if(set.emote[id]==0)continue;
                fx.set(marker,id,false);
                for(int f=0;f<7;f++){
                    now+=80_000_000L;
                    fx.evaluate(.08f);
                    player.resolve(fx,now);
                    r.update(bone,now);
                    verify(r);trials++;
                    String[] wire=Sync.state(actor).split(":");
                    require(Sync.valid(key,wire[1],wire[2]),"invalid motion budget");
                    require(Sync.receive(peer,wire[1],wire[2],now),"motion handshake");
                    peer.fx.evaluate(.08f);peer.motion.resolve(peer.fx,now);
                    boolean shared=fx.graph.parameters[marker].network || !fx.graph.parameters[marker].expression;
                    require(player.action!=0 && (!shared || peer.motion.action==player.action) && peer.motion.enabled,"action or base lost "+id);
                }
                if(id==5)require(!r.pose[set.map[7]].equals(vanilla.pose[set.map[7]],.01f),"dance priority");
                actions++;
            }
            int bits=Sync.bits(actor);
            fx.set(marker,0,false);
            for(int i=0;i<25;i++){fx.evaluate(.1f);player.resolve(fx,now+=100_000_000L);}
            require(player.action==0,"stuck default emote "+player.action+" "+player.manual());
            int pose=fx.graph.byName.getOrDefault("CC2/Locomotion/Pose",-1);
            int seat=fx.graph.byName.getOrDefault("CC2/Locomotion/SitPose",-1);
            if(pose>=0 && seat>=0){
                int cases=0;
                for(int k=0;k<2;k++){
                    int p=k==0?pose:seat;
                    if(!fx.graph.parameters[p].expression)continue;
                    fx.input("Upright",k==0?1:.65f);
                    for(int id=1;id<=(k==0?12:6);id++){
                        fx.set(p,id,false);
                        for(int step=0;step<5;step++){
                            fx.evaluate(.08f);
                            player.resolve(fx,now+=80_000_000L);
                            r.update(bone,now);verify(r);trials++;
                        }
                        require(player.action>0,"ABT "+pack.name+" k="+k+" id="+id);
                        if(k==0 && id==1){
                            int height=fx.graph.byName.get("CC2/Locomotion/HeightChange");
                            float[] y=new float[3];
                            for(int a=0;a<3;a++){
                                fx.set(height,a*.5f,false);fx.evaluate(.05f);
                                player.resolve(fx,now+=50_000_000L);r.update(bone,now);
                                y[a]=position(r,set.map[0]).y;
                            }
                            require(y[0]<y[1] && y[1]<y[2] && Math.abs(y[1]-(y[0]+y[2])*.5f)<.003f,
                                "height scrub "+pack.name+" "+Arrays.toString(y));
                            fx.set(height,0,false);
                        }
                        cases++;actions++;
                    }
                    fx.set(p,0,false);
                    fx.input("Upright",1);
                    fx.evaluate(.1f);player.resolve(fx,now+=100_000_000L);
                    require(player.action==0,"ABT exit "+pack.name);
                }
                System.out.println("ABT "+pack.name+" "+cases+" menu parameters");
            }
            player.enabled=false;
            String[] normal=Sync.state(actor).split(":");
            require(Sync.receive(peer,normal[1],normal[2],now),"remote stop rejected");
            peer.fx.evaluate(0);peer.motion.resolve(peer.fx,now);
            for(int t=0;t<20;t++){peer.fx.evaluate(.1f);peer.motion.resolve(peer.fx,now+=100_000_000L);}
            require(!peer.motion.enabled && peer.motion.action==0,"motion remains active "+peer.motion.manual());
            System.out.printf("MOTION %s, %d samples, %d/256 bits, all finger chains%n",pack.name,set.samples.size(),bits);
        }
        require(trials>0,"no motion test");
        System.out.printf("PASS: %d avatars, %d actions, %d sampled poses, both hands, fallback, priority, sync%n",args.length-1,actions,trials);
    }
}
