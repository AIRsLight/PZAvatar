package bridge;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.*;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.network.TableNetworkUtils;
import static bridge.DisplayTest.check;

/** Independent client and relay Lua environments. Only the transport is in memory. */
public final class WireTest {
    static final J2SEPlatform platform=J2SEPlatform.getInstance();
    static final Queue<Runnable> pending=new ArrayDeque<>();
    static final String module="PZAvatar4";
    static double now=1000;
    static int transfers;
    static KahluaTable copy(Object data){
        try {
            var buf=ByteBuffer.allocate(4096);
            var t=platform.newTable();
            TableNetworkUtils.save((KahluaTable)data,new ByteBufferWriter(buf));
            buf.flip();
            TableNetworkUtils.load(t,new ByteBufferReader(buf));
            check(!buf.hasRemaining(),"unread network table data");
            transfers++;
            return t;
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    static class VM {
        final KahluaTable env=platform.newEnvironment();
        final KahluaThread thread=new KahluaThread(platform,env);
        void eval(String body) throws Exception{invoke(LuaCompiler.loadstring(body,"test",env));}
        void load(Path file)throws Exception{eval(Files.readString(file));}
        void bind(String name,JavaFunction fn){env.rawset(name,fn);}
        void invoke(Object c,Object... args){
            var out=thread.pcall(c,args);
            check(Boolean.TRUE.equals(out[0]),Arrays.toString(out));
        }
        void call(String name,Object...args){invoke(env.rawget(name),args);}
    }
    static class Client extends VM {
        final int id;
        final Object player;
        final Animation fx;
        boolean share=true;
        int seen;
        Client(VM relay,String key,int id,String name,Path lua)throws Exception{
            this.id=id;
            fx=new Animation(Avatars.self.asset.pack,true);
            relay.env.rawset("name",name);
            relay.eval("local name=name user={getOnlineID=function() return "+id+" end,getUsername=function() return name end}");
            player=relay.env.rawget("user");
            eval("""
                function isClient() return true end
                function require() end
                Events={}
                for _,n in ipairs({"OnGameStart","OnTick","OnServerCommand","OnMainMenuEnter","OnDisconnect"}) do
                    local key=n
                    Events[key]={Add=function(fn) _G[key]=fn end}
                end
                """);
            env.rawset("localUser",player);
            eval("function getSpecificPlayer() return localUser end");
            bind("getTimestampMs",(f,n)->f.push(now));
            bind("PZA4Get",(f,n)->f.push(share?key+":"+fx.graph.schema+":"+Sync.encode(fx):"none:-:-"));
            bind("PZA4Do",(f,n)->f.push(true));
            bind("PZA4Remote",(f,n)->{
                int other=((Number)f.get(0)).intValue();
                check(id!=other,"local echo");
                check(Controls.remote(other,(String)f.get(1),(String)f.get(2),(String)f.get(3),(String)f.get(4)),"apply");
                seen++;
                return f.push(true);
            });
            bind("sendClientCommand",(f,n)->{
                Object op=f.get(2);
                check(f.get(0)==player && module.equals(f.get(1)),"sender");
                var packet=copy(f.get(3));
                pending.add(()->relay.call("receive",module,op,player,packet));
                return 0;
            });
            load(lua.resolve("shared/PZAProtocol.lua"));
            load(lua.resolve("client/PZAClient.lua"));
        }
        void step(){now+=120;call("OnTick");drain();}
    }
    static void drain(){while(!pending.isEmpty())pending.remove().run();}
    public static void main(String[] args)throws Exception{
        Path lua=Path.of(args[0]);
        Avatars.open(Path.of(args[1]));
        String key=Avatars.self.asset.key;
        var relay=new VM();
        relay.eval("""
            function isServer() return true end
            function require() end
            Events={OnClientCommand={Add=function(fn) receive=fn end},EveryOneMinute={Add=function(fn) expire=fn end}}
            """);
        relay.bind("getTimestampMs",(f,n)->f.push(now));
        relay.load(lua.resolve("shared/PZAProtocol.lua"));
        relay.load(lua.resolve("server/PZARelay.lua"));
        var a=new Client(relay,key,7,"\u6d4b\u8bd5\u7532",lua);
        var b=new Client(relay,key,9,"\u6d4b\u8bd5\u4e59",lua);
        var online=new ArrayList<Client>();
        relay.bind("sendServerCommand",(f,n)->{
            check(module.equals(f.get(n-3)) && "state".equals(f.get(n-2)),"server command");
            for(Client dest:online)if(n==3 || dest.player==f.get(0)){
                var packet=copy(f.get(n-1));
                pending.add(()->dest.call("OnServerCommand",module,"state",packet));
            }
            return 0;
        });
        int outfit=a.fx.graph.byName.get("clothes");
        a.fx.set(outfit,1,false);
        b.fx.set(outfit,3,false);
        online.add(a);a.call("OnGameStart");a.step();
        check(a.seen==0,"self state");
        online.add(b);b.call("OnGameStart");b.step();
        check(a.seen==1 && b.seen==1 && Avatars.actor(7).fx.read(outfit)==1 && Avatars.actor(9).fx.read(outfit)==3,"late join");
        check(Avatars.actor(7).owner.equals("\u6d4b\u8bd5\u7532") && Avatars.actor(9).owner.equals("\u6d4b\u8bd5\u4e59"),"unicode");
        a.step();b.step();
        check(a.seen==1 && b.seen==1,"unchanged");
        a.fx.set(outfit,0,false);a.step();
        check(Avatars.actor(7).fx.read(outfit)==0 && Avatars.actor(9).fx.read(outfit)==3,"changed");
        var bad=platform.newTable();
        bad.rawset("key","0".repeat(64));bad.rawset("schema","i".repeat(32)+"b");bad.rawset("data","00".repeat(33));
        now+=120;
        relay.call("receive",module,"state",a.player,copy(bad));drain();
        check(b.seen==2,"over budget relay");
        bad.rawset("id",7.0);bad.rawset("owner","other");
        b.call("OnServerCommand",module,"state",copy(bad));
        check(b.seen==2,"over budget receiver");
        a.share=false;a.step();
        check(Avatars.actor(7)==null && Avatars.actor(9)!=null,"privacy");
        now+=4500;b.step();
        check(a.seen==2,"refresh");
        System.out.println("PASS: "+transfers+" PZ network table round trips, two Lua clients, relay, late join, Unicode, rejection, privacy and refresh");
    }
}
