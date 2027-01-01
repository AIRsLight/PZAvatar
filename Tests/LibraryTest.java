package bridge;

import java.nio.file.*;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import static bridge.DisplayTest.check;

public final class LibraryTest {
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory(Path.of(args[2]),"library-");
        Files.createDirectories(dir.resolve("avatars"));
        Files.copy(Path.of(args[0]),dir.resolve("active.pza"));
        Files.copy(Path.of(args[1]),dir.resolve("avatars/Classic.pza"));
        Files.writeString(dir.resolve("avatars/x-bad.pza"),"unrecognized".repeat(5));
        Avatars.open(dir);
        var actor=Avatars.self;
        check(Avatars.count()==3 && actor!=null && actor.fx!=null,"discovery");
        var g=actor.fx.graph;
        var json=new ObjectMapper();
        var validate=FxGraph.class.getDeclaredMethod("validate",Pack.class);
        validate.setAccessible(true);
        var bad=json.valueToTree(g);
        for(var q:bad.get("parameters"))if(q.has("expression")&&q.get("expression").asBoolean())
            ((com.fasterxml.jackson.databind.node.ObjectNode)q).put("network",true);
        try{
            validate.invoke(json.treeToValue(bad,FxGraph.class),actor.asset.pack);
            throw new AssertionError("over-budget graph accepted");
        }catch(java.lang.reflect.InvocationTargetException e){
            check(e.getCause().getMessage().contains("VRC sync budget exceeded"),"budget rejected at load");
        }
        int selected=g.byName.get("clothes");
        int unsaved=g.byName.get("Gimmick");
        check(Controls.command("set",selected,1),"select outfit");
        check(Controls.command("pin0",selected,2),"pin");
        check(Controls.command("set",unsaved,1),"temporary");
        check(!Controls.command("set",g.byName.get("Voice"),.5),"built-in read-only");
        check(!Avatars.select(2) && actor==Avatars.self,"broken pack retained");
        check(Avatars.select(1) && Avatars.self.fx==null,"legacy pack");
        check(Avatars.select(-1) && Avatars.self==null,"vanilla");
        Avatars.open(dir);
        check(Avatars.self==null,"original persisted");
        check(Avatars.select(0),"reload");
        check(Avatars.self.fx.get("clothes")==1 && Avatars.self.fx.get("Gimmick")==0,"saved vs temporary");
        check(Controls.command("quick",0,0)&&Avatars.self.fx.get("clothes")==2,"pin persisted");
        check(Avatars.broadcast(false),"private");
        Avatars.open(dir);
        check(Controls.get("state",0,0).equals("none:-:-"),"privacy persisted");
        Avatars.broadcast(true);
        Avatars.reset();
        check(Avatars.self.fx.get("clothes")==0 && !Controls.command("quick",0,0),"reset");
        System.out.println("PASS: local graph limit, library, failed selection, legacy, original, per-avatar saved parameters, quick binding, privacy and reset");
    }
}
