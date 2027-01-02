import java.nio.file.*;
import java.lang.reflect.*;
public final class PathsCheck{
    public static void main(String[] args)throws Exception{
        var info=Class.forName("me.zed_0xff.zombie_buddy.JavaModInfo");
        Method parse=info.getDeclaredMethod("parse",Path.class);
        Method jar=info.getMethod("jarPath"),pkg=info.getMethod("javaPkgName");
        for(var f:new Method[]{parse,jar,pkg})f.setAccessible(true);
        var root=Path.of(args[0]);
        String id=args.length>2?args[2]:"PZAvatar";
        var path=root.resolve(id).resolve("42");
        var parsed=parse.invoke(null,path);
        Path expected=path.resolve("media/java/client/PZAvatar-"+args[1]+".jar");
        if(parsed==null || !Files.isSameFile((Path)jar.invoke(parsed),expected) ||
                !"bridge".equals(pkg.invoke(parsed)))throw new AssertionError(path);
        var descriptor=Files.readAllLines(path.resolve("mod.info"));
        for(String line:new String[]{"id="+id,"require=\\ZombieBuddy","ZBVersionMin=2.3.4",
                "modversion="+args[1],"icon=icon.png","poster=poster.png"})
            if(!descriptor.contains(line))throw new AssertionError(line);
        try(var mod=Files.walk(args.length>2?path.getParent().toRealPath():root)){
            var files=mod.filter(Files::isRegularFile).toList();
            if(files.stream().filter(f->f.endsWith("mod.info")).count()!=1 ||
               files.stream().filter(f->f.toString().endsWith(".jar")).count()!=1 ||
               files.stream().anyMatch(f->f.toString().matches("(?i).*\\.pza.*")))
                throw new AssertionError("Expected one descriptor, one jar and no embedded avatars");
        }
        try(var file=new java.util.jar.JarFile(expected.toFile())){
            for(String entry:new String[]{"bridge/Main.class","pzaview/Main.class","pzaview/Inventory.class"})
                if(file.getEntry(entry)==null)throw new AssertionError(entry);
            if(file.stream().anyMatch(e->!e.getName().matches("(bridge/.*|pzaview/.*|META-INF/.*)")))
                throw new AssertionError("Unexpected embedded library");
        }
        for(String icon:new String[]{"icon.png","poster.png"}){
            int side=icon.equals("icon.png")?128:512;
            var image=javax.imageio.ImageIO.read(path.resolve(icon).toFile());
            if(image.getWidth()!=side || image.getHeight()!=side)throw new AssertionError(icon);
        }
        System.out.println("ZB OK "+expected.getFileName()+" "+pkg.invoke(parsed));
    }
}
