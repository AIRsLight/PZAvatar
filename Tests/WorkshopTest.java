package bridge;

import java.nio.file.Path;
import java.util.*;
import zombie.ZomboidFileSystem;
import zombie.core.znet.SteamWorkshopItem;
import static bridge.DisplayTest.check;

public final class WorkshopTest {
    public static void main(String[] args)throws Exception{
        Path path=Path.of(args[0]).toAbsolutePath().normalize();
        check(path.getParent().getFileName().toString().equals("Workshop"),"Expected test staging directory");
        ZomboidFileSystem.instance.setCacheDir(path.getParent().getParent().toString());
        var item=new SteamWorkshopItem(path.toString());
        check(item.readWorkshopTxt(),"Workshop metadata");
        String error=item.validateContents();
        check(error==null,"PZ rejected "+error);
        check("private".equalsIgnoreCase(item.getVisibility()),"Unexpected visibility "+item.getVisibility());
        var paths=new ArrayList<>(List.of(Path.of(item.getContentFolder(),"mods").toString()));
        var catalog=new ModAvatars(()->{
            var list=new ArrayList<ModAvatars.Source>();
            ModAvatars.workshop(list,paths,ZomboidFileSystem.instance::getModVersionDirName);
            return list;
        });
        var entries=catalog.scan();
        check(entries.size()==Integer.parseInt(args[1]),"Expected "+args[1]+" entries, got "+entries.size());
        for(var e:entries){
            var pack=Pack.load(e.pack());
            if(e.motion()!=null){
                pack.motions=MotionSet.read(pack,e.motion(),Avatars.fingerprint(e.pack()));
                check(pack.motions!=null,"Missing companion");
            }
        }
        System.out.println("PASS PZ Workshop validation, "+item.getTitle()+", visibility "+item.getVisibility()+", "+entries.size()+" avatars");
    }
}
