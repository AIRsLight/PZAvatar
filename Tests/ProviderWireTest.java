package bridge;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.util.*;
import static bridge.DisplayTest.check;
import static bridge.WireTest.*;

/** Separate static bridge state per client. Transport uses PZ TableNetworkUtils and the release Lua scripts. */
public final class ProviderWireTest {
    public interface Endpoint {
        void open(Path home,Path mods);
        String get(String field,int index);
        boolean command(String kind,int index,double value);
        boolean remote(int id,String name,String key,String schema,String data);
        String seen(int id);
        float outfit(int id);
        int action(int id);
        boolean base(int id);
        int param(String name);
    }
    public static final class Local implements Endpoint {
        public void open(Path home,Path mods){
            Avatars.open(home,new ModAvatars(()->{
                var sources=new ArrayList<ModAvatars.Source>();
                ModAvatars.workshop(sources,new ArrayList<>(List.of(mods.toString())),
                    zombie.ZomboidFileSystem.instance::getModVersionDirName);
                return sources;
            }));
        }
        public String get(String field,int index){return Controls.get(field,index,0);}
        public boolean command(String kind,int index,double value){return Controls.command(kind,index,value);}
        public boolean remote(int id,String name,String key,String schema,String data){
            return Controls.remote(id,name,key,schema,data);
        }
        public String seen(int id){var a=Avatars.actor(id);return a==null?"":a.asset.key;}
        public float outfit(int id){return Avatars.actor(id).fx.get("clothes");}
        public int action(int id){return Avatars.actor(id).motion.action;}
        public boolean base(int id){return Avatars.actor(id).motion.enabled;}
        public int param(String key){return Avatars.self.fx.graph.byName.get(key);}
    }
    static final class Sandbox extends URLClassLoader {
        Sandbox(){
            super(new URL[]{Controls.class.getProtectionDomain().getCodeSource().getLocation(),
                Local.class.getProtectionDomain().getCodeSource().getLocation()},ProviderWireTest.class.getClassLoader());
        }
        @Override protected synchronized Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
            if(!name.startsWith("bridge.") || name.equals(Endpoint.class.getName()))return super.loadClass(name,resolve);
            var c=findLoadedClass(name);
            if(c==null)c=findClass(name);
            if(resolve)resolveClass(c);
            return c;
        }
        Endpoint endpoint()throws Exception{
            return (Endpoint)loadClass(Local.class.getName()).getDeclaredConstructor().newInstance();
        }
    }
    static final class Peer extends VM {
        final int id;
        final Object player;
        final Endpoint local;
        Peer(int id,Sandbox sandbox,Path root,Path mods,VM relay,Path lua)throws Exception{
            this.id=id;
            local=sandbox.endpoint();
            local.open(root,mods);
            relay.eval("user={getOnlineID=function() return "+id+" end,getUsername=function() return 'peer"+id+"' end}");
            player=relay.env.rawget("user");
            env.rawset("localUser",player);
            eval("""
                function isClient() return true end
                function require() end
                function getSpecificPlayer() return localUser end
                Events={}
                for _,n in ipairs({"OnGameStart","OnTick","OnServerCommand","OnMainMenuEnter","OnDisconnect"}) do
                    local key=n
                    Events[key]={Add=function(fn) _G[key]=fn end}
                end
                """);
            bind("getTimestampMs",(f,n)->f.push(now));
            bind("PZA4Get",(f,n)->f.push(local.get((String)f.get(0),((Number)f.get(1)).intValue())));
            bind("PZA4Do",(f,n)->f.push(local.command((String)f.get(0),((Number)f.get(1)).intValue(),((Number)f.get(2)).doubleValue())));
            bind("PZA4Remote",(f,n)->{
                int who=((Number)f.get(0)).intValue();
                check(who!=id,"local echo");
                return f.push(local.remote(who,(String)f.get(1),(String)f.get(2),(String)f.get(3),(String)f.get(4)));
            });
            bind("sendClientCommand",(f,n)->{
                Object op=f.get(2);
                check(f.get(0)==player && module.equals(f.get(1)),"sender");
                var packet=copy(f.get(3));
                pending.add(()->relay.call("receive",module,op,player,packet));return 0;
            });
            load(lua.resolve("shared/PZAProtocol.lua"));
            load(lua.resolve("client/PZAClient.lua"));
            call("OnGameStart");
        }
        void step(){now+=120;call("OnTick");drain();}
        void use(int i)throws InterruptedException{
            check(local.command("select",i,0),"select "+i);
            long limit=System.nanoTime()+15_000_000_000L;
            while(!local.get("loading",0).isEmpty()){
                check(System.nanoTime()<limit,"peer load timed out");
                Thread.sleep(5);
                local.command("tick",0,0);
            }
            step();
        }
    }
    public static void main(String[] args)throws Exception{
        var work=Files.createTempDirectory(Path.of(args[0]),"peer-");
        var p=Path.of(args[1]);var motion=Path.of(args[2]);
        var other=Path.of(args[3]);var altMotion=Path.of(args[4]);
        String key=Avatars.fingerprint(p),altKey=Avatars.fingerprint(other);
        var lua=Path.of(args[5]);
        var modsA=work.resolve("workshop-a/mods");var modsB=work.resolve("workshop-b/mods");
        String auto=ProviderTest.auto;
        ProviderTest.pair(ProviderTest.mod(modsA,"PackA"),auto+"One",p,motion);
        ProviderTest.pair(ProviderTest.mod(modsA,"PackB"),auto+"Another",other,altMotion);
        var peerPack=args.length>6?Path.of(args[6]):p;
        var peerMotion=args.length>6?Path.of(args[7]):motion;
        ProviderTest.pair(ProviderTest.mod(modsB,"PackA"),auto+"Renamed",peerPack,peerMotion);
        var relay=new VM();
        relay.eval("""
            function isServer() return true end
            function require() end
            Events={OnClientCommand={Add=function(fn) receive=fn end},EveryOneMinute={Add=function(fn) expire=fn end}}
            """);
        relay.bind("getTimestampMs",(f,n)->f.push(now));
        relay.load(lua.resolve("shared/PZAProtocol.lua"));
        relay.load(lua.resolve("server/PZARelay.lua"));
        var online=new ArrayList<Peer>();
        relay.bind("sendServerCommand",(f,n)->{
            check(module.equals(f.get(n-3)) && "state".equals(f.get(n-2)),"server command");
            for(var dest:online)if(n==3 || dest.player==f.get(0)){
                var packet=copy(f.get(n-1));
                pending.add(()->dest.call("OnServerCommand",module,"state",packet));
            }
            return 0;
        });
        try(var first=new Sandbox();var second=new Sandbox()){
            var a=new Peer(17,first,work.resolve("A"),modsA,relay,lua);
            online.add(a);a.use(0);
            check(a.local.seen(-1).equals(key),"A local");
            var b=new Peer(29,second,work.resolve("B"),modsB,relay,lua);
            check(b.local.seen(-1).isEmpty(),"separate libraries");
            online.add(b);b.use(0);
            check(a.local.seen(29).equals(key) && b.local.seen(17).equals(key),"two-way and late join");
            check(a.local.command("set",a.local.param("clothes"),3),"outfit");
            a.step();
            check(b.local.outfit(17)==3,"remote wardrobe");
            check(a.local.command("base",0,1),"base toggle");
            a.step();
            check(b.local.base(17),"remote base");
            check(a.local.command("set",a.local.param("VRCEmote"),5),"emote on");
            a.step();
            check(b.local.action(17)>0,"remote dance");
            check(a.local.command("set",a.local.param("VRCEmote"),0),"emote off");
            a.step();
            check(b.local.action(17)==0 && b.local.base(17),"remote dance exit");
            a.use(1);
            check(b.local.seen(17).isEmpty() && a.local.seen(29).equals(key),"missing package must revert only missing player");
            ProviderTest.pair(ProviderTest.mod(modsB,"DifferentFolder"),auto+"Late",other,altMotion);
            b.local.command("refresh",0,0);now+=4300;a.step();
            check(b.local.seen(17).equals(altKey),"late download heartbeat");
            b.use(0);
            check(a.local.seen(29).equals(altKey),"different index, same bytes");
            a.local.command("broadcast",0,0);a.step();
            check(b.local.seen(17).isEmpty() && a.local.seen(29).equals(altKey),"independent privacy");
            b.call("OnDisconnect");
            check(b.local.seen(17).isEmpty(),"disconnect");
        }
        System.out.println("PASS "+transfers+" PZ packet copies, independent registries, late join, matching and missing mod, late install, outfit, Base, emote, opt-out"+
            (args.length>6?", mixed compression":""));
    }
}
