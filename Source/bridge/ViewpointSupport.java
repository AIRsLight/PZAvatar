package bridge;

import me.zed_0xff.zombie_buddy.PatchEngine;
import zombie.ZomboidFileSystem;

/** ZombieBuddy scans only bridge at startup. Resolve the second package after mod loading. */
public final class ViewpointSupport {
    private static volatile boolean active;
    private static boolean installed;
    private static boolean failed;

    private ViewpointSupport(){}
    public static boolean active(){return active;}

    static boolean session(boolean entering){
        return update(entering ? ZomboidFileSystem.instance.getModIDs() : null);
    }

    static synchronized boolean update(Iterable<String> mods){
        boolean enabled=false;
        if(mods!=null)for(String id:mods){
            if("Viewpoint".equals(id) || "\\Viewpoint".equals(id)){enabled=true;break;}
        }
        if(!enabled){
            if(active){
                active=false;
                pzaview.Main.clearSession();
            }
            return false;
        }
        if(active || failed)return active;
        try{
            if(!installed){
                Class.forName("viewpoint.render.ModelPass",false,ViewpointSupport.class.getClassLoader());
                pzaview.Main.checkApi();
                // ZB tracks the approved JARs itself when no explicit class loader is supplied.
                PatchEngine.applyPatches("pzaview",null);
                installed=true;
            }
            active=true;
            System.out.println("[PZA] Viewpoint model and inventory adapter active");
        }catch(ClassNotFoundException missing){
            System.err.println("[PZA] Viewpoint is enabled but its Java module is unavailable");
        }catch(ReflectiveOperationException | RuntimeException | LinkageError error){
            failed=true;
            System.err.println("[PZA] Viewpoint adapter unavailable. Keeping isometric support: "+error);
        }
        return active;
    }
}
