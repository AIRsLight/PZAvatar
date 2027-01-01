package bridge;

import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.util.*;
import me.zed_0xff.zombie_buddy.Loader;
import me.zed_0xff.zombie_buddy.PatchEngine;

/** Runs in a disposable JVM, with the release JAR and no private character library. */
public final class SessionCheck {
    private static Instrumentation vm;
    public static void premain(String args,Instrumentation inst){vm=inst;}

    private static void check(boolean value,String message){
        if(!value)throw new AssertionError(message);
    }
    private static void checkIsolated(){
        for(Class<?> c:vm.getAllLoadedClasses())
            check(!c.getName().startsWith("pzaview.") && !c.getName().startsWith("viewpoint."),
                "Unexpected optional class "+c.getName());
    }
    public static void main(String[] args)throws Exception{
        boolean present="with".equals(args[0]);
        check(vm!=null,"missing test instrumentation");
        Path jar=Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        check(jar.getFileName().toString().endsWith(".jar"),"Load the packaged mod for this test");
        // Reproduce ZB's classpath for the two packages in this one mod.
        var inst=Loader.class.getDeclaredField("g_instrumentation");
        inst.setAccessible(true);
        inst.set(null,vm);
        var files=Loader.class.getDeclaredField("g_known_jars");
        files.setAccessible(true);
        ((Set<Path>)files.get(null)).add(jar);
        check(PatchEngine.collectPatches("bridge",null).size()==1,"core patch scan");
        Main.main(new String[0]);
        check("0".equals(Controls.get("count",0,0)) && !Main.enabled(),"empty library");
        check("none:-:-".equals(Controls.get("state",0,0)),"vanilla broadcast");
        check(!ViewpointSupport.update(List.of("ZombieBuddy","PZAvatar","OtherViewpoint")),"false positive");
        checkIsolated();
        if(!present){
            check(!ViewpointSupport.update(List.of("Viewpoint")),"missing Viewpoint JAR");
            checkIsolated();
            System.out.println("OK no Viewpoint: empty library, vanilla fallback, no optional classes");
            return;
        }
        check(ViewpointSupport.update(List.of("PZAvatar","\\Viewpoint")),"adapter unavailable");
        check(PatchEngine.collectPatches("pzaview",null).size()==9,"optional patch scan");
        check(ViewpointSupport.active(),"inactive adapter");
        check(Controls.command("session",0,0)==false && !ViewpointSupport.active(),"logout");
        check(!pzaview.Main.DrawInventory.enter(null),"disabled inventory took over");
        check(!pzaview.Main.Visibility.enter(null,0),"disabled adapter took over");
        check(ViewpointSupport.update(List.of("Viewpoint","PZAvatar")),"session reentry");
        check(!ViewpointSupport.update(List.of("PZAvatar")),"adapter leaked into next game");
        System.out.println("OK with Viewpoint: disabled, enabled, exit, rejoin, disabled");
    }
}
