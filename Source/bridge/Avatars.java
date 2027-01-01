package bridge;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import zombie.characters.IsoPlayer;
import zombie.core.opengl.RenderThread;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureID;

final class Avatars {
    static final class Asset {
        final String key;
        final Pack pack;
        private Sources files;
        final Renderer renderer=new Renderer();
        final Texture[] menu;
        final BitSet missing=new BitSet();
        Asset(String key,Pack p){this.key=key;pack=p;menu=new Texture[p.icons.length];}
        synchronized Texture icon(int id){
            if(id<0 || id>=menu.length || missing.get(id))return null;
            if(menu[id]==null)try{
                RenderThread.invokeOnRenderContext(()->{
                    var image=new TextureID(64,64,0,org.lwjgl.opengl.GL11.GL_RGBA,org.lwjgl.opengl.GL11.GL_RGBA8);
                    image.setData(pack.icons[id].duplicate());
                    menu[id]=new Texture(image,"PZA-"+key+"-"+id);
                });
            }catch(RuntimeException|LinkageError e){
                missing.set(id);
                System.err.println("[PZA] Menu icon "+id+" could not load: "+e);
            }
            return menu[id];
        }
        synchronized void dispose(){
            renderer.dispose();
            for(Texture t:menu)if(t!=null)t.destroy();
        }
    }
    static final class Actor {
        final Asset asset;
        final Animation fx;
        final MotionPlayer motion;
        final Effects effects;
        private Animation rest;
        boolean allows(int category){return id<0 || Avatars.allowed(category);}
        Animation visual(){
            if(fx==null || allows(ANIMATION))return fx;
            if(rest==null)rest=new Animation(asset.pack,false);
            return rest;
        }
        final String owner;
        final String profile;
        final int id;
        Rig iso,view,portrait;
        long lastIso,viewFrame=-1,updated,seen;
        boolean failed;
        int saved;
        final int[] quick={-1,-1};
        final float[] quickValue=new float[2];
        final boolean[] quickPulse=new boolean[2];
        long saveAt;
        volatile IsoPlayer player;
        int equipment(){
            IsoPlayer p=player;
            if(p==null)return 0;
            var main=p.getPrimaryHandItem();
            var off=p.getSecondaryHandItem();
            boolean both=main!=null && (main==off || p.isItemInBothHands(main));
            return (main!=null || p.primaryHandModel!=null?Hands.RIGHT:0) |
                (off!=null || p.secondaryHandModel!=null || both?Hands.LEFT:0) |
                (both?Hands.SHARED:0) |
                (main instanceof zombie.inventory.types.HandWeapon w && !w.isRanged()?Hands.SHAFT:0);
        }
        Actor(Asset asset,int id,String owner){
            this(asset,id,owner,asset.key);
        }
        Actor(Asset asset,int id,String owner,String profile){
            this.profile=profile;
            this.asset=asset;this.id=id;this.owner=owner;
            fx=asset.pack.fx==null?null:new Animation(asset.pack,id==-1);
            motion=new MotionPlayer(asset.pack.motions);
            effects=new Effects(this);
            seen=System.nanoTime();
        }
        synchronized void advance(long now){
            if(updated==0 || now-updated>=4000000L){
                if(fx!=null)fx.update(player,now);
                motion.advance(player,now);
                motion.resolve(fx,now);updated=now;
            }
        }
    }
    private record Choice(Path path,String label,String key,String profile,String source,Path bundled){}
    private record Companion(Path file,long size,java.nio.file.attribute.FileTime time,Object fileKey){}
    private record Sources(Companion model,List<Companion> motions){}
    private record Load(Choice choice,Sources files,FutureTask<Pack> task){}
    private static final Map<String,Load> pending=new LinkedHashMap<>();
    private static final Set<String> failedLoads=new HashSet<>();
    private static final ThreadPoolExecutor worker=new ThreadPoolExecutor(0,1,20,TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(),task->{
            var thread=new Thread(task,"PZ Avatar loader");
            thread.setDaemon(true);
            return thread;
        });
    private static Load running;
    private static Choice requested;
    private static Companion companion(Path path){
        if(path==null)return null;
        try{
            var a=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(a.isRegularFile())return new Companion(path,a.size(),a.lastModifiedTime(),a.fileKey());
        }catch(IOException e){return null;}
        return null;
    }
    private record FileStamp(long size,java.nio.file.attribute.FileTime time,Object fileKey,String hash){}
    private static final Map<Path,FileStamp> hashes=new HashMap<>();
    private static ModAvatars providers;
    private static final List<Choice> catalog=new ArrayList<>();
    private static final Map<Integer,Actor> remote=new HashMap<>();
    private static final Map<String,Asset> assets=new HashMap<>();
    private static final ConcurrentLinkedQueue<Asset> retired=new ConcurrentLinkedQueue<>();
    static volatile Actor self;
    static volatile boolean broadcast=true;
    static final int AVATAR=0,ANIMATION=1,LIGHTS=2,PARTICLES=3,SOUNDS=4,ALL=31;
    private static volatile int safety=ALL;
    private record Snapshot(String owner,String key,String schema,String data,long seen){}
    private static final Map<Integer,Snapshot> snapshots=new HashMap<>();
    static boolean allowed(int category){
        return category>=0 && category<=SOUNDS && (safety & (1<<category))!=0;
    }
    static synchronized boolean allow(int category,boolean on){
        if(category<AVATAR || category>SOUNDS || folder==null)return false;
        int next=on?safety|(1<<category):safety&~(1<<category);
        if(next==safety)return true;
        try{atomic(folder.resolve("safety.txt"),Integer.toString(next));}
        catch(IOException e){problem(e);return false;}
        safety=next;
        if(category==AVATAR){
            if(!on){remote.clear();retire();}
            else{
                long now=System.nanoTime();
                for(var item:new HashMap<>(snapshots).entrySet()){
                    Snapshot s=item.getValue();
                    if(now-s.seen<=18000000000L)receive(item.getKey(),s.owner,s.key,s.schema,s.data,s.seen);
                }
            }
        }else for(Actor a:remote.values())synchronized(a){
            if(category==ANIMATION){a.iso=a.view=null;a.viewFrame=-1;a.lastIso=0;a.rest=null;}
            if(category==PARTICLES || category==ANIMATION)a.effects.reset();
        }
        if(!on && (category==AVATAR || category==SOUNDS))EffectAudio.stopRemote();
        if(!on && (category==AVATAR || category==LIGHTS))SceneLights.clear(true);
        return true;
    }
    private static Path folder;
    static String message="";
    private static String selected="";
    static synchronized void open(Path dir){
        open(dir,new ModAvatars(List::of));
    }
    static synchronized void open(Path dir,ModAvatars mods){
        if(self!=null)save(self);
        cancelLoads();
        requested=null;
        folder=dir;
        providers=Objects.requireNonNull(mods);
        hashes.clear();
        snapshots.clear();EffectAudio.stopAll();SceneLights.clear(false);
        self=null;remote.clear();retire();
        selected="";
        broadcast=true;
        safety=ALL;
        Path prefs=dir.resolve("safety.txt");
        try{
            if(Files.isRegularFile(prefs,LinkOption.NOFOLLOW_LINKS)){
                int v=Files.size(prefs)<=16?Integer.parseInt(Files.readString(prefs).trim()):-1;
                safety=v>=0 && v<=ALL?v:0;
            }
        }catch(IOException | NumberFormatException e){safety=0;problem(e);}
        try {
            Files.createDirectories(dir);
            Path privacy=dir.resolve("broadcast.txt");
            if(Files.isRegularFile(privacy))broadcast=Files.size(privacy)<32 && Files.readString(privacy).trim().equals("on");
            Path choice=dir.resolve("selection.txt");
            if(Files.isRegularFile(choice) && Files.size(choice)<512)
                selected=Files.readString(choice,StandardCharsets.UTF_8).trim();
        }catch(IOException e){problem(e);}
        refresh();
    }
    private static void problem(Exception e){
        message=e.getClass().getSimpleName()+": "+e.getMessage();
        System.err.println("[PZA] "+message);
    }
    static synchronized void refresh(){
        Choice prior=requested;
        cancelLoads();
        requested=null;
        catalog.clear(); message="";
        var files=new ArrayList<Path>();
        for(Path dir:new Path[]{folder,folder.resolve("avatars")}){
            if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS))continue;
            try(var list=Files.list(dir)){
                list.filter(f->Files.isRegularFile(f,LinkOption.NOFOLLOW_LINKS) &&
                    f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pza")).sorted().forEach(files::add);
            }catch(IOException e){problem(e);}
        }
        Path first=folder.resolve("active.pza");
        files.sort(Comparator.comparing(p->!p.equals(first)));
        var unique=new HashSet<String>();
        for(Path file:files)try{
            String profile=indexed(file);
            String key=profile;
            Path active=file;
            // Keep preferences on the original key. Network identity always uses the loaded bytes.
            for(int revision=7;revision>=6;revision--){
                Path update=folder.resolve("revisions").resolve(profile+".pza"+revision);
                if(revision==7 && !Files.isRegularFile(update,LinkOption.NOFOLLOW_LINKS))
                    update=folder.resolve("revisions").resolve("7").resolve(profile+".pza7");
                if(!Files.isRegularFile(update,LinkOption.NOFOLLOW_LINKS))continue;
                try{
                    if(Pack.displayName(file,"").equals(Pack.displayName(update,null,revision))){
                        key=indexed(update);
                        active=update;
                        break;
                    }
                }catch(IOException ex){problem(ex);}
            }
            if(unique.add(key)){
                String label=file.getFileName().toString().replaceFirst("(?i)\\.pza$","");
                if(file.equals(first))label=Pack.displayName(file,label);
                else if(file.getParent().endsWith("avatars") && Files.isRegularFile(folder.resolve(file.getFileName())))
                    label="avatars/"+label;
                catalog.add(new Choice(active,label,key,profile,"",null));
            }
        }catch(Exception e){problem(e);}
        int local=catalog.size();
        for(var entry:providers.scan())include(entry);
        var available=new HashMap<String,Choice>();
        for(var c:catalog)available.put(c.key,c);
        // A workshop update can replace the companion without changing the model hash.
        // Drop stale renderers, then reload the local choice. Peers refresh on heartbeat.
        var expired=new HashSet<Asset>();
        for(var asset:assets.values()){
            var c=available.get(asset.key);
            if(c==null || !sources(c).equals(asset.files))expired.add(asset);
        }
        remote.values().removeIf(a->expired.contains(a.asset));
        if(self!=null && expired.contains(self.asset)){save(self);self=null;}
        retire();
        if(prior!=null && available.containsKey(prior.key) && select(catalog.indexOf(available.get(prior.key))))return;
        if(self==null && !selected.equals("none")){
            int choice=-1;
            for(int i=0;i<catalog.size();i++)if(catalog.get(i).profile.equals(selected) ||
                catalog.get(i).key.equals(selected)){choice=i;break;}
            if(choice>=0)select(choice);
            else if(selected.isEmpty())for(int i=0;i<local;i++)if(select(i))break;
        }
    }
    // A second scan at OnGameStart sees late workshop downloads. Avoid hashing unchanged
    // large packs twice. A newly loaded asset is always rechecked against its full hash.
    private static String indexed(Path path)throws Exception{
        var info=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!info.isRegularFile())throw new IOException("Not a regular avatar pack");
        var cached=hashes.get(path);
        if(cached!=null && cached.size==info.size() && info.lastModifiedTime().equals(cached.time) &&
            Objects.equals(cached.fileKey,info.fileKey()))return cached.hash;
        String hash=PackFile.key(path,true);
        hashes.put(path,new FileStamp(info.size(),info.lastModifiedTime(),info.fileKey(),hash));
        return hash;
    }
    private static int include(ModAvatars.Entry entry){
        try{
            String key=indexed(entry.pack());
            String label=entry.label()+" ["+entry.mod()+"]";
            for(int i=0;i<catalog.size();i++){
                var c=catalog.get(i);
                if(!c.key.equals(key))continue;
                if(!c.source.isEmpty() && c.path.equals(entry.pack()))
                    catalog.set(i,new Choice(c.path,label,key,c.profile,entry.mod(),entry.motion()));
                else if(c.bundled==null && entry.motion()!=null)
                    catalog.set(i,new Choice(c.path,c.label,key,c.profile,c.source,entry.motion()));
                return i;
            }
            catalog.add(new Choice(entry.pack(),label,key,key,entry.mod(),entry.motion()));
            return catalog.size()-1;
        }catch(Exception e){problem(e);return -1;}
    }
    static synchronized boolean register(String mod,String path,String label){
        if(providers==null || folder==null)return false;
        var entry=providers.register(mod,path,label);
        if(entry==null)return false;
        int i=include(entry);
        if(i<0)return false;
        if(self==null && selected.equals(catalog.get(i).key))return select(i);
        return true;
    }
    static String fingerprint(Path file) throws Exception{
        return PackFile.key(file,false);
    }
    static synchronized int count(){return catalog.size();}
    static synchronized boolean broadcast(boolean on){
        broadcast=on;
        try{atomic(folder.resolve("broadcast.txt"),on?"on":"off");return true;}
        catch(IOException e){problem(e);return false;}
    }
    static synchronized String label(int index){
        return index>=0 && index<catalog.size()?catalog.get(index).label:"";
    }
    static synchronized String source(int index){
        return index>=0 && index<catalog.size()?catalog.get(index).source:"";
    }
    static synchronized int selected(){
        if(self==null)return -1;
        for(int i=0;i<count();i++)if(catalog.get(i).key.equals(self.asset.key))return i;
        return -2;
    }
    private static Sources sources(Choice c){
        var files=new LinkedHashSet<Companion>();
        if(c.source.isEmpty())
            files.add(companion(c.path.resolveSibling(c.path.getFileName().toString().replaceFirst("(?i)\\.pza[67]?$",".pzam"))));
        else files.add(companion(c.bundled));
        files.add(companion(folder.resolve("motions").resolve(c.key+".pzam")));
        files.add(companion(c.bundled));
        files.remove(null);
        return new Sources(companion(c.path),List.copyOf(files));
    }
    private static Pack decode(Choice c,Sources files)throws Exception{
        Pack p=Pack.load(c.path,c.key);
        for(var motion:files.motions)try{
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            p.motions=MotionSet.read(p,motion.file,c.key);
            if(p.motions!=null)break;
        }catch(InterruptedIOException e){throw e;}
        catch(Exception ex){System.err.println("[PZA] Motion file ignored "+motion.file.getFileName()+" "+ex);}
        return p;
    }
    private static Asset cache(Choice c,Sources files,Pack pack){
        var asset=new Asset(c.key,pack);
        asset.files=files;
        assets.put(c.key,asset);
        return asset;
    }
    private static Asset load(Choice c)throws Exception{
        Asset cached=assets.get(c.key);
        if(cached!=null || pending.containsKey(c.key))return cached;
        var files=sources(c);
        if(files.model==null)throw new IOException("Missing avatar "+c.label);
        boolean async=PackFile.compressed(c.path);
        for(var motion:files.motions)if(PackFile.compressed(motion.file))async=true;
        if(!async)return cache(c,files,decode(c,files));
        pending.put(c.key,new Load(c,files,new FutureTask<>(()->decode(c,files))));
        return null;
    }
    static synchronized String loading(){return requested==null?"":requested.key;}
    private static void cancelLoads(){
        if(running!=null)running.task.cancel(true);
        pending.clear();failedLoads.clear();running=null;
    }
    private static boolean wanted(String key){
        if(requested!=null && requested.key.equals(key))return true;
        if(allowed(AVATAR))for(var s:snapshots.values())if(s.key.equals(key))return true;
        return false;
    }
    // Only a single decoded pack can wait for the game thread. Never join a
    // running task from a tick, a network callback or a renderer.
    private static void pump(){
        pending.values().removeIf(job->!wanted(job.choice.key));
        if(running!=null && !pending.containsKey(running.choice.key)){
            running.task.cancel(true);running=null;
        }
        if(running!=null && running.task.isDone()){
            Load done=running;
            running=null;
            String key=done.choice.key;
            pending.remove(key);
            boolean local=requested!=null && requested.key.equals(key);
            try{
                Pack p=done.task.get();
                if(!done.files.equals(sources(done.choice)))throw new IOException("Avatar files changed during loading");
                Asset asset=cache(done.choice,done.files,p);
                if(local)activate(asset,requested);
                // Apply all waiting peers before retiring unused assets. An invalid
                // snapshot must not evict the freshly decoded pack for the next peer.
                if(allowed(AVATAR))for(var it=snapshots.entrySet().iterator();it.hasNext();){
                    var entry=it.next();
                    Snapshot s=entry.getValue();
                    if(!s.key.equals(key))continue;
                    try{
                        if(!applyRemote(new Actor(asset,entry.getKey(),s.owner),s))it.remove();
                    }catch(RuntimeException ex){
                        it.remove();
                        System.err.println("[PZA] Peer state ignored "+ex);
                    }
                }
            }catch(Exception ex){
                hashes.remove(done.choice.path);
                failedLoads.add(key);
                if(local)problem(ex.getCause() instanceof Exception cause?cause:ex);
                else System.err.println("[PZA] Peer avatar ignored "+ex);
            }finally{
                if(local)requested=null;
                retire();
            }
        }
        if(running==null && !pending.isEmpty()){
            running=requested==null?null:pending.get(requested.key);
            if(running==null)running=pending.values().iterator().next();
            worker.execute(running.task);
        }
    }
    static synchronized boolean select(int index){
        if(index< -1 || index>=catalog.size())return false;
        requested=null;
        try{
            Choice choice=index<0?null:catalog.get(index);
            Asset asset=choice==null?null:load(choice);
            if(choice!=null && asset==null){
                requested=choice;
                failedLoads.remove(choice.key);
                message="";
                pump();
                return true;
            }
            activate(asset,choice);
            if(running!=null || !pending.isEmpty())pump();
            return true;
        }catch(Exception e){problem(e);retire();return false;}
    }
    private static void activate(Asset asset,Choice choice){
        Actor next=asset==null?null:new Actor(asset,-1,"",choice.profile);
        if(self!=null)save(self);
        if(next!=null)restore(next);
        self=next;selected=self==null?"none":self.profile;
        message="";
        try{atomic(folder.resolve("selection.txt"),selected);}catch(IOException e){problem(e);}
        if(self!=null)System.out.println("[PZA] "+self.asset.pack.name+" loaded, "+self.motion.count()+" body clips, "+self.asset.pack.vertices+" vertices, "+
            self.asset.pack.joints+" physics links, "+(self.fx==null?0:self.fx.graph.bits)+" sync bits");
        retire();
    }
    static synchronized void reset(){
        if(self==null)return;
        self=new Actor(self.asset,-1,"",self.profile);
        self.saved=-1;save(self);
    }
    private static Path settings(Actor a){return folder.resolve("settings").resolve(a.profile+".properties");}
    private static void restore(Actor a){
        if(a.fx==null || !Files.isRegularFile(settings(a)))return;
        try(var r=Files.newBufferedReader(settings(a))){
            var props=new Properties();
            props.load(r);
            a.motion.enabled=a.motion.set!=null && Boolean.parseBoolean(props.getProperty("pzav.baseMotion","false"));
            for(int i=0;i<2;i++){
                String name=props.getProperty("quick."+i+".name","");
                a.quick[i]=a.fx.graph.byName.getOrDefault(name,-1);
                try{a.quickValue[i]=Float.parseFloat(props.getProperty("quick."+i+".value","1"));}
                catch(NumberFormatException ignored){a.quick[i]=-1;}
                a.quickPulse[i]=Boolean.parseBoolean(props.getProperty("quick."+i+".pulse","false"));
            }
            for(int i=0;i<a.fx.parameters.length;i++){
                var q=a.fx.graph.parameters[i];
                if(q.expression && q.saved && props.containsKey(q.name)){
                    try{a.fx.set(i,Float.parseFloat(props.getProperty(q.name)),false);}
                    catch(NumberFormatException ignored){}
                }
            }
            a.fx.evaluate(0);
            a.saved=a.fx.dirty;
        }catch(Exception e){problem(e);}
    }
    private static void atomic(Path path,String content)throws IOException{
        Files.createDirectories(path.getParent());
        Path tmp=Files.createTempFile(path.getParent(),".pza-",".tmp");
        try{
            Files.writeString(tmp,content,StandardCharsets.UTF_8);
            try{Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
            catch(AtomicMoveNotSupportedException e){Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(tmp);}
    }
    static void save(Actor a){
        if(a.fx==null || a.id!=-1)return;
        synchronized(a){
            if(a.saved==a.fx.dirty)return;
            try{
                var props=new Properties();var writer=new StringWriter();
                if(a.motion.enabled)props.setProperty("pzav.baseMotion","true");
                for(int i=0;i<2;i++)if(a.quick[i]>=0){
                    props.setProperty("quick."+i+".name",a.fx.graph.parameters[a.quick[i]].name);
                    props.setProperty("quick."+i+".value",Float.toString(a.quickValue[i]));
                    props.setProperty("quick."+i+".pulse",Boolean.toString(a.quickPulse[i]));
                }
                for(int i=0;i<a.fx.parameters.length;i++){
                    var q=a.fx.graph.parameters[i];
                    if(q.saved && q.expression && !Builtins.is(q.name))props.setProperty(q.name,Float.toString(a.fx.parameters[i]));
                }
                props.store(writer,"PZ Avatar saved parameters");
                atomic(settings(a),writer.toString());
                a.saved=a.fx.dirty;
            }catch(IOException e){problem(e);}
        }
    }
    static synchronized void tick(long now,boolean flush){
        if(self!=null){
            synchronized(self){
                self.advance(now);
                if(now>=self.saveAt || flush){save(self);self.saveAt=now+900000000L;}
            }
        }
        snapshots.values().removeIf(s->flush || now-s.seen>18000000000L);
        if(remote.entrySet().removeIf(e->flush || now-e.getValue().seen>18000000000L))retire();
        if(running!=null || !pending.isEmpty())pump();
        if(flush){EffectAudio.stopAll();SceneLights.clear(false);}
        else{
            EffectAudio.tick(self,remote.values(),now);
            SceneLights.tick(self,remote.values(),now);
        }
    }
    private static boolean applyRemote(Actor a,Snapshot s){
        synchronized(a){
            if(!Sync.receive(a,s.schema,s.data,s.seen))return false;
            a.seen=s.seen;
            if(a.fx!=null)a.fx.evaluate(0);
            a.motion.resolve(a.fx,s.seen);
        }
        remote.put(a.id,a);
        return true;
    }
    static synchronized boolean receive(int id,String owner,String key,String schema,String data,long now){
        if(id<0 || id>32767 || owner==null || owner.length()>128 || !Sync.valid(key,schema,data))return false;
        Actor a=remote.get(id);
        if("none".equals(key)){snapshots.remove(id);remote.remove(id);retire();return true;}
        if(snapshots.size()>=128 && !snapshots.containsKey(id))return false;
        Snapshot state=new Snapshot(owner,key,schema,data,now);
        if(!allowed(AVATAR)){
            snapshots.put(id,state);return true;
        }
        if(a!=null && (!a.asset.key.equals(key) || !a.owner.equals(owner))){
            remote.remove(id);snapshots.remove(id);a=null;retire();
        }
        try{
            if(a==null){
                if(remote.size()>=128 && !remote.containsKey(id))return false;
                for(var c:catalog)if(c.key.equals(key)){
                    if(failedLoads.contains(key) || !assets.containsKey(key) && !pending.containsKey(key)
                        && assets.size()+pending.size()>=12)break;
                    Asset asset=load(c);
                    if(asset==null){
                        snapshots.put(id,state);
                        pump();
                        return true;
                    }
                    a=new Actor(asset,id,owner);break;
                }
            }
            if(a==null){remote.remove(id);snapshots.remove(id);retire();return false;}
            if(!applyRemote(a,state)){retire();return false;}
            snapshots.put(id,state);
            retire();return true;
        }catch(Exception e){
            if(a==null)remote.remove(id);
            problem(e);retire();return false;
        }
    }
    static synchronized Actor actor(int id){return id==-1?self:allowed(AVATAR)?remote.get(id):null;}
    static synchronized Actor forPlayer(IsoPlayer p){
        Actor a=p.isLocalPlayer()?p.getPlayerNum()==0?self:null:allowed(AVATAR)?remote.get((int)p.getOnlineID()):null;
        if(a==null || a.failed || a.id>=0 && !a.owner.equals(p.getUsername()))return null;
        a.player=p;
        return a;
    }
    private static void retire(){
        var used=new HashSet<Asset>();
        if(self!=null)used.add(self.asset);
        for(Actor a:remote.values())used.add(a.asset);
        assets.values().removeIf(a->!used.contains(a) && retired.add(a));
    }
    static void releaseGraphics(){
        Asset asset;
        while((asset=retired.poll())!=null)asset.dispose();
    }
}
