package bridge;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Run against a disposable replica. Avatars.open writes the local selection. */
public final class RevisionTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var root=Path.of(args[0]);
        if(!Files.isRegularFile(root.resolve(".test-revisions"),NOFOLLOW_LINKS))throw new IllegalArgumentException("Disposable test library required");
        var choice=root.resolve("selection.txt");
        String selected=Files.readString(choice).trim();
        Avatars.open(root);
        check(Avatars.count()==Integer.parseInt(args[1]),"catalog");
        check(Files.readString(choice).trim().equals(selected),"selection changed on startup");
        int start=Avatars.selected(), settings=0;
        for(int i=0;i<Avatars.count();i++){
            check(Avatars.select(i),"select "+i);
            var a=Avatars.self;
            check(a.asset.pack.v6,"missing PZA6 "+Avatars.label(i));
            check(!a.asset.key.equals(a.profile),"PZA5 base not upgraded");
            check(Avatars.fingerprint(root.resolve("revisions").resolve(a.profile+".pza6")).equals(a.asset.key),"network identity");
            check(Files.readString(choice).trim().equals(a.profile),"stored identity");
            var path=root.resolve("settings").resolve(a.profile+".properties");
            if(Files.exists(path)){
                var props=new Properties();
                try(var reader=Files.newBufferedReader(path)){props.load(reader);}
                for(int k=0;k<a.fx.parameters.length;k++){
                    var q=a.fx.graph.parameters[k];
                    if(!q.saved||!q.expression||!props.containsKey(q.name)||Builtins.is(q.name))continue;
                    float v=Float.parseFloat(props.getProperty(q.name));
                    check(Math.abs(a.fx.parameters[k]-v)<.01f,"saved "+q.name);
                    settings++;
                }
            }
            System.out.println("PZA6 "+Avatars.label(i)+" "+a.fx.graph.bits+" bits");
        }
        check(Avatars.select(start),"restore");
        check(Files.readString(choice).trim().equals(selected),"changed selection");
        if(start>=0){
            Avatars.reset();
            check(Avatars.self.profile.equals(selected),"reset changed profile");
        }
        System.out.println("PASS: "+Avatars.count()+" upgraded choices, "+settings+" saved settings, selection and content identity");
    }
}
