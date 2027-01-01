package bridge;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.Supplier;
import java.util.function.Function;
import zombie.ZomboidFileSystem;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Resolves physical mod files, independent of PZ's merged virtual media paths. */
final class ModAvatars {
    static final String DIRECTORY="media/PZAvatarBridge/avatars";
    record Source(String id,Path root,Path version,boolean active){}
    record Entry(String mod,String label,Path pack,Path motion){}
    private record Request(String mod,String path){}
    private final Supplier<List<Source>> discover;
    private final Map<Request,String> requests=new LinkedHashMap<>();
    private List<Source> sources=List.of();
    ModAvatars(Supplier<List<Source>> discover){this.discover=discover;}

    static List<Source> game(){
        var sources=new ArrayList<Source>();
        var fs=ZomboidFileSystem.instance;
        var active=fs.getModIDs();
        if(active!=null)for(String id:new ArrayList<>(active))try{
            String dir=fs.getModDir(id);
            if(dir==null)continue;
            var info=fs.getModInfoForDir(dir);
            if(info==null)continue;
            String name=info.getId();
            if(name==null || name.isBlank() || "undefined_id".equals(name))name=id;
            if(name.startsWith("\\"))name=name.substring(1);
            sources.add(new Source(name,Path.of(dir).toAbsolutePath().normalize(),
                Path.of(info.getVersionDir()).toAbsolutePath().normalize(),true));
        }catch(RuntimeException e){warn(id,e);}
        var folders=new ArrayList<String>();
        try{
            fs.getInstalledItemModsFolders(folders);
            workshop(sources,folders,fs::getModVersionDirName);
        }catch(RuntimeException|LinkageError e){warn("Steam Workshop",e);}
        return sources;
    }
    static void workshop(List<Source> sources,List<String> folders,Function<Path,String> version){
        var seen=new HashSet<Path>();
        for(var s:sources)seen.add(s.root);
        Collections.sort(folders);
        for(String dir:folders){
            try(var list=Files.list(Path.of(dir))){
                for(Path sub:list.sorted().toList()){
                    Path root=sub.toAbsolutePath().normalize();
                    if(!Files.isDirectory(root,NOFOLLOW_LINKS) || !seen.add(root))continue;
                    try{
                        String name=version.apply(root);
                        if(name==null || !name.matches("[0-9]+(\\.[0-9]+)*"))continue;
                        Path current=root.resolve(name);
                        if(!Files.isRegularFile(current.resolve("mod.info"),NOFOLLOW_LINKS))continue;
                        if(Files.isDirectory(root.resolve("common").resolve(DIRECTORY),NOFOLLOW_LINKS)
                                || Files.isDirectory(current.resolve(DIRECTORY),NOFOLLOW_LINKS))
                            sources.add(new Source(root.getFileName().toString(),root,current,false));
                    }catch(RuntimeException e){warn(root.toString(),e);}
                }
            }catch(IOException|RuntimeException e){warn(dir,e);}
        }
    }
    private static void warn(String id,Throwable e){
        System.err.println("[PZA] Skipping provider "+id+": "+e);
    }
    private static Path safe(Path root,Path file,boolean directory)throws IOException{
        if(!file.startsWith(root) || file.equals(root))return null;
        if(directory?!Files.isDirectory(file,NOFOLLOW_LINKS):!Files.isRegularFile(file,NOFOLLOW_LINKS))return null;
        Path cursor=root;
        for(var part:root.relativize(file)){
            cursor=cursor.resolve(part);
            if(Files.isSymbolicLink(cursor))return null;
        }
        return file.toRealPath().startsWith(root.toRealPath())?file:null;
    }
    private static boolean relative(String file){
        if(file==null || file.length()>512 || !file.startsWith("media/") ||
            !file.toLowerCase(Locale.ROOT).endsWith(".pza") || file.indexOf('\\')>=0 || file.indexOf(':')>=0)return false;
        for(String p:file.split("/"))if(p.isBlank() || p.equals(".") || p.equals("..") || p.endsWith(".") || p.endsWith(" "))return false;
        return true;
    }
    private static Entry resolve(Source s,Path file,String label)throws IOException{
        Path pack=safe(s.root,file,false);
        if(pack==null)return null;
        var a=Files.readAttributes(pack,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(a.size()<32 || a.size()>PackFile.MODEL_LIMIT || Pack.displayName(pack,null)==null)return null;
        String filename=pack.getFileName().toString();
        String name=filename.substring(0,filename.length()-4);
        var motion=safe(s.root,pack.resolveSibling(name+".pzam"),false);
        return new Entry(s.id,label==null || label.isBlank()?name:label.strip(),pack,motion);
    }
    private static Entry explicit(Source s,Request req,String label)throws IOException{
        if(!s.active || !s.id.equals(req.mod))return null;
        for(Path base:List.of(s.version,s.root.resolve("common"))){
            Entry e=resolve(s,base.resolve(req.path),label);
            if(e!=null)return e;
        }
        return null;
    }
    Entry register(String mod,String path,String label){
        if(mod==null || mod.isBlank() || !relative(path) || label==null || label.length()>128 ||
            label.chars().anyMatch(Character::isISOControl))return null;
        var request=new Request(mod,path);
        if(sources.stream().noneMatch(s->s.active && s.id.equals(mod))){
            try{sources=List.copyOf(discover.get());}
            catch(RuntimeException|LinkageError e){warn(mod,e);return null;}
        }
        for(var s:sources)try{
            var entry=explicit(s,request,label);
            if(entry!=null){
                requests.put(request,label);
                return entry;
            }
        }catch(IOException|RuntimeException e){warn(mod,e);}
        return null;
    }
    List<Entry> scan(){
        try{sources=List.copyOf(discover.get());}
        catch(RuntimeException|LinkageError e){warn("mod list",e);sources=List.of();}
        var entries=new LinkedHashMap<Path,Entry>();
        for(var s:sources){
            for(var item:requests.entrySet())try{
                var entry=explicit(s,item.getKey(),item.getValue());
                if(entry!=null)entries.putIfAbsent(entry.pack,entry);
            }catch(IOException|RuntimeException e){warn(s.id,e);}
            var seen=new HashSet<String>();
            for(Path base:List.of(s.version,s.root.resolve("common")))try{
                Path dir=safe(s.root,base.resolve(DIRECTORY),true);
                if(dir==null)continue;
                try(var files=Files.list(dir)){
                    for(Path file:files.sorted().toList()){
                        String filename=file.getFileName().toString();
                        if(!filename.toLowerCase(Locale.ROOT).endsWith(".pza") || seen.contains(filename))continue;
                        try{
                            var e=resolve(s,file,null);
                            if(e!=null){entries.putIfAbsent(file,e);seen.add(filename);}
                        }catch(IOException|RuntimeException ex){warn(s.id+"/"+filename,ex);}
                    }
                }
            }catch(IOException|RuntimeException e){warn(s.id,e);}
        }
        return List.copyOf(entries.values());
    }
}
