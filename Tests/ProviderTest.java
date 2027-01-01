package bridge;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import me.zed_0xff.zombie_buddy.Exposer;
import zombie.Lua.LuaManager;
import zombie.ZomboidFileSystem;
import static bridge.DisplayTest.check;

public final class ProviderTest {
    static final String auto="common/"+ModAvatars.DIRECTORY+"/";
    static Path mod(Path mods,String id)throws IOException{
        Path root=mods.resolve(id);
        Files.createDirectories(root.resolve("common"));
        Files.createDirectories(root.resolve("42"));
        Files.writeString(root.resolve("42/mod.info"),"name=Test\nid="+id+"\nversionMin=42.23\n");
        return root;
    }
    static void install(Path file,Path input)throws IOException{
        Files.createDirectories(file.getParent());
        try{Files.createLink(file,input);}
        catch(IOException|UnsupportedOperationException ex){Files.copy(input,file);}
    }
    static void pair(Path root,String path,Path pack,Path motions)throws Exception{
        install(root.resolve(path+".pza"),pack);
        install(root.resolve(path+".pzam"),motions);
    }
    static WireTest.VM lua()throws Exception{
        var vm=new WireTest.VM();
        LuaManager.platform=WireTest.platform;LuaManager.env=vm.env;LuaManager.thread=vm.thread;
        LuaManager.converterManager=new se.krka.kahlua.converter.KahluaConverterManager();
        zombie.Lua.KahluaNumberConverter.install(LuaManager.converterManager);
        LuaManager.exposer=new LuaManager.Exposer(LuaManager.converterManager,WireTest.platform,vm.env);
        Exposer.addClassWithGlobalLuaMethod(Controls.class);
        Exposer.afterExposeAll();
        return vm;
    }
    static int index(String source){
        for(int i=0;i<Avatars.count();i++)if(Avatars.source(i).equals(source))return i;
        return -1;
    }
    public static void main(String[] args)throws Exception{
        var work=Files.createTempDirectory(Path.of(args[0]),"provider-").toAbsolutePath();
        var pack=Path.of(args[1]);var motion=Path.of(args[2]);
        var alt=Path.of(args[3]);var altMotion=Path.of(args[4]);
        var key=Avatars.fingerprint(pack);
        var second=Avatars.fingerprint(alt);
        var fs=ZomboidFileSystem.instance;
        var personal=work.resolve("home");
        var mods=work.resolve("123456789/mods");
        var provider=mod(mods,"SupplyA");
        var other=mod(mods,"SupplyB");
        var active=mod(work.resolve("local"),"LuaPack");
        var paths=new ArrayList<>(List.of(mods.toString()));
        pair(provider,auto+"Model",pack,motion);
        pair(other,"42/"+ModAvatars.DIRECTORY+"/Model",alt,altMotion);
        pair(other,auto+"Model",pack,motion);
        install(provider.resolve("43/"+ModAvatars.DIRECTORY+"/Future.pza"),alt);
        Files.writeString(provider.resolve(auto+"Broken.pza"),"xxx".repeat(40));
        install(active.resolve("common/media/custom/Test.pza"),pack);
        install(active.resolve("common/media/custom/Test.pzam"),motion);
        install(active.resolve("common/media/custom/Other.pza"),alt);
        install(active.resolve("common/media/custom/Other.pzam"),motion);
        var sources=new ModAvatars(()->{
            var list=ModAvatars.game();
            ModAvatars.workshop(list,paths,fs::getModVersionDirName);
            return list;
        });
        Avatars.open(personal,sources);
        check(Avatars.count()==2 && Avatars.self==null,"subscription changed local appearance");
        check(index("SupplyA")>=0 && index("SupplyB")>=0,"provider names");
        check(!Avatars.label(0).equals(Avatars.label(1)),"same filename collision");
        check(Avatars.select(index("SupplyB")) && Avatars.self.asset.key.equals(second),"version override");
        check(Avatars.self.motion.count()>0,"matching version motion");
        check(Avatars.select(index("SupplyA")) && Avatars.self.asset.key.equals(key),"common data");
        check(Avatars.self.motion.count()>0,"common motion");
        check(!Files.exists(personal.resolve("active.pza")) && !Files.exists(personal.resolve("avatars")),"copied provider bytes");
        String packet=Controls.get("state",0,0);
        var wire=packet.split(":");
        check(wire[0].equals(key) && wire.length==3,"content identity");
        check(Controls.remote(2,"Other",key,wire[1],wire[2]),"same subscription");
        check(Avatars.actor(2)!=null && Avatars.actor(2).fx!=Avatars.self.fx,"independent player states");
        paths.clear();Avatars.refresh();
        check(Avatars.count()==0 && Avatars.actor(2)==null && Avatars.self==null,"uninstalled mod still live");
        check(!Controls.remote(2,"Other",key,wire[1],wire[2]),"unknown pack accepted");
        check("none:-:-".equals(Controls.get("state",0,0)),"expected vanilla");
        check(Files.readString(personal.resolve("selection.txt")).equals(key),"lost selection");
        paths.add(mods.toString());Avatars.refresh();
        check(Avatars.self!=null && Avatars.self.asset.key.equals(key),"subscription recovery");
        install(personal.resolve("avatars/Private.pza"),pack);
        Avatars.open(personal,sources);
        check(Avatars.count()==2 && Avatars.selected()==0 && Avatars.label(0).equals("Private"),"private first");
        check(Avatars.self.motion.count()>0,"duplicate subscription should supply missing motion");
        paths.clear();Avatars.refresh();
        check(Avatars.count()==1 && Avatars.label(0).equals("Private"),"duplicate cleanup");
        check(Avatars.self.motion.count()==0,"stale provider motion after withdrawal");
        var late=work.resolve("late/mods");
        var lateMod=mod(late,"LateMotion");
        install(lateMod.resolve(auto+"Motion.pza"),pack);
        paths.add(late.toString());Avatars.refresh();
        check(Avatars.self.motion.count()==0,"motion unexpectedly available");
        install(lateMod.resolve(auto+"Motion.pzam"),motion);
        Avatars.refresh();
        check(Avatars.self.motion.count()>0 && Avatars.count()==1,"motion not refreshed");
        paths.clear();Avatars.refresh();
        System.out.println("PASS PZ version resolution, common/version override, two providers, dedup, privacy, missing and restored subscription");
        fs.getModIDs().add("LuaPack");
        fs.setModIdToDir("LuaPack",active.toString());
        var vm=lua();
        vm.eval("""
            assert(PZARegisterAvatar("LuaPack","media/custom/Other.pza","Lime"))
            assert(PZARegisterAvatar("LuaPack","media/custom/Other.pza","Lime"))
            assert(PZA4Get("count",0,0)=="2")
            assert(PZA4Get("label",1,0)=="Lime [LuaPack]")
            assert(PZA4Get("source",1,0)=="LuaPack")
            assert(PZA4Do("refresh",0,0))
            assert(PZA4Get("count",0,0)=="2")
            assert(PZA4Do("select",1,0))
            assert(PZA4Get("motions",0,0)=="0")
            assert(not PZARegisterAvatar("Fake","media/custom/Test.pza","No"))
            assert(not PZARegisterAvatar("LuaPack","media/../media/custom/Test.pza","No"))
            assert(not PZARegisterAvatar("LuaPack","media/custom/Test.pzam","No"))
            assert(not PZARegisterAvatar("LuaPack","/media/custom/Test.pza","No"))
            assert(not PZARegisterAvatar("LuaPack","media/custom/Unknown.pza","No"))
            """);
        check(Avatars.self.asset.key.equals(second),"Lua registration");
        check(!Controls.registerAvatar("LuaPack",pack.toAbsolutePath().toString(),"No"),"absolute path");
        check(!Controls.registerAvatar("LuaPack","media/C:/bad.pza","No"),"drive");
        check(!Controls.registerAvatar("LuaPack","media/..\\custom\\Test.pza","No"),"mixed separator");
        check(!Controls.registerAvatar("LuaPack","media/custom/Test.pza","bad\nname"),"bad label");
        fs.getModIDs().remove("LuaPack");
        Avatars.refresh();
        check(Avatars.self==null && Avatars.count()==1,"disabled code mod retained");
        System.out.println("PASS actual ZombieBuddy Lua registration, idempotency, refresh, relative path checks, bad motion ignored and disabled provider removed");
    }
}
