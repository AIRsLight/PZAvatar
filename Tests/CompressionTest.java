package bridge;

import java.io.IOException;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import static bridge.DisplayTest.check;

/** The fixtures come from the same C# codec used by the Unity exporter. */
public final class CompressionTest {
    private static long await(BooleanSupplier ready)throws Exception{
        long limit=System.nanoTime()+15_000_000_000L;
        long peak=0;
        while(!ready.getAsBoolean()){
            check(System.nanoTime()<limit,"async load timed out "+Avatars.message);
            Thread.sleep(5);
            long frame=System.nanoTime();
            Avatars.tick(frame,false);
            peak=Math.max(peak,System.nanoTime()-frame);
        }
        return peak;
    }
    private static void reject(Path tmp,byte[] bytes,boolean motion)throws Exception{
        Files.write(tmp,bytes);
        try{
            PackFile.read(tmp,motion,null);
            throw new AssertionError("accepted damaged compressed file");
        }catch(IOException expected){}
    }
    private static void corruption(Path home,Path source,boolean motion)throws Exception{
        Path tmp=home.resolve("damaged.bin");
        byte[] original=Files.readAllBytes(source);
        check(PackFile.compressed(source),"missing compressed output");
        reject(tmp,Arrays.copyOf(original,39),motion);
        reject(tmp,Arrays.copyOf(original,original.length-1),motion);
        reject(tmp,Arrays.copyOf(original,original.length+1),motion);
        var b=ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN);
        int real=b.getInt(4);
        for(int length:new int[]{-1,0,real-1,real+1,(motion?PackFile.MOTION_LIMIT:PackFile.MODEL_LIMIT)+1}){
            b.putInt(4,length);
            reject(tmp,original,motion);
        }
        b.putInt(4,real);original[8]^=1;
        reject(tmp,original,motion);
        Files.delete(tmp);
    }
    private static void sameBytes(Path raw,Path packed,boolean motion)throws Exception{
        var decoded=PackFile.read(packed,motion,null);
        check(decoded.equals(PackFile.read(raw,motion,null)),"DEFLATE changed bytes");
        if(!motion)check(decoded.isDirect(),"GPU buffer is not direct");
    }
    private static void provider(Path home,Path model,Path motion,String key)throws Exception{
        Path root=ProviderTest.mod(home.resolve("mods"),"Compressed");
        Path file=root.resolve(ProviderTest.auto+"Model.pza");
        Path sidecar=file.resolveSibling("Model.pzam");
        ProviderTest.install(file,model);
        var source=new ModAvatars.Source("Compressed",root,root.resolve("42"),false);
        Avatars.open(home.resolve("client"),new ModAvatars(()->List.of(source)));
        check(Avatars.count()==1 && Avatars.self==null,"provider discovery");
        check(Avatars.select(0),"provider selection");
        await(()->Avatars.loading().isEmpty());
        check(Avatars.self.asset.key.equals(key) && Avatars.self.motion.count()==0,"provider fallback");
        ProviderTest.install(sidecar,motion);
        Avatars.refresh();
        check(Avatars.loading().equals(key),"new sidecar missed");
        await(()->Avatars.loading().isEmpty());
        check(Avatars.self.motion.count()>0,"provider motion missing");
        var before=Avatars.self;
        Avatars.refresh();
        check(before==Avatars.self && Avatars.loading().isEmpty(),"unnecessary reload");
        Files.delete(sidecar);
        Avatars.refresh();
        await(()->Avatars.loading().isEmpty());
        check(Avatars.self.asset.key.equals(key) && Avatars.self.motion.count()==0,"stale provider motion");
    }
    public static void main(String[] args)throws Exception{
        Path work=Path.of(args[0]),raw=Path.of(args[1]),motion=Path.of(args[2]);
        Path model=Path.of(args[3]),sidecar=Path.of(args[4]);
        Path home=Files.createTempDirectory(work,"compression-");
        sameBytes(raw,model,false);
        sameBytes(motion,sidecar,true);
        String key=Avatars.fingerprint(raw);
        check(Avatars.fingerprint(model).equals(key),"identity differs");
        check(Pack.displayName(model,"").equals(Pack.displayName(raw,"?")),"missing packed name");
        for(boolean packed:new boolean[]{false,true}){
            var p=Pack.load(packed?model:raw);
            check(MotionSet.read(p,packed?motion:sidecar,key)!=null,"mixed motion binding");
        }
        Path local=home.resolve("active.pza");
        ProviderTest.install(local,model);
        ProviderTest.install(home.resolve("active.pzam"),sidecar);
        long start=System.nanoTime();
        Avatars.open(home);
        long queued=System.nanoTime();
        check(Avatars.self==null && Avatars.loading().equals(key),"expected async selection");
        await(()->Avatars.loading().isEmpty());
        var self=Avatars.self;
        check(self!=null && self.asset.key.equals(key) && self.motion.count()>0,"compressed self missing");
        System.out.printf(Locale.ROOT,"PZC1 %s: queue %.2f ms, ready %.2f ms, %d -> %d bytes%n",
            self.asset.pack.name,(queued-start)*1e-6,(System.nanoTime()-start)*1e-6,
            Files.size(raw)+Files.size(motion),Files.size(model)+Files.size(sidecar));
        String[] packet=Sync.state(self).split(":");
        self.motion.enabled=true;
        String[] next=Sync.state(self).split(":");
        check(Avatars.select(-1) && Avatars.self==null,"vanilla");
        start=System.nanoTime();
        check(Avatars.select(0) && Avatars.self==null,"synchronous decode");
        queued=System.nanoTime();
        long tick=await(()->Avatars.loading().isEmpty());
        check(Avatars.self!=null && Avatars.self.asset.key.equals(key),"reselect");
        System.out.printf(Locale.ROOT,"PZC1 select %.2f ms, ready in %.2f ms, peak tick %.2f ms%n",
            (queued-start)*1e-6,(System.nanoTime()-start)*1e-6,tick*1e-6);
        check(Avatars.select(-1),"back to vanilla");
        check(Avatars.select(0) && !Avatars.loading().isEmpty(),"queued selection");
        check(Avatars.select(-1),"cancel");
        Avatars.tick(System.nanoTime(),false);
        check(Avatars.self==null && Avatars.loading().isEmpty(),"selection cancellation");
        check(Avatars.receive(8,"old",key,packet[1],packet[2],System.nanoTime()),"leaving session");
        Avatars.tick(System.nanoTime(),true);
        check(Avatars.receive(0,"wrong",key,"-","-",System.nanoTime()),"queued schema mismatch");
        for(int id=1;id<=4;id++)
            check(Avatars.receive(id,"user"+id,key,packet[1],packet[2],System.nanoTime()),"queued remote");
        check(Avatars.receive(1,"user1",key,next[1],next[2],System.nanoTime()),"new snapshot");
        check(Avatars.receive(4,"user4","none","-","-",System.nanoTime()),"peer left");
        await(()->Avatars.actor(1)!=null && Avatars.actor(3)!=null);
        check(Avatars.actor(0)==null && Avatars.actor(8)==null,"invalid or stale snapshot applied");
        check(Avatars.actor(1).asset==Avatars.actor(3).asset && Avatars.actor(1).fx!=Avatars.actor(3).fx,
            "peer assets or parameter isolation");
        check(Avatars.actor(1).motion.enabled==Sync.room(self) && !Avatars.actor(3).motion.enabled,
            "newest peer snapshot lost");
        check(Avatars.actor(4)==null && Avatars.self==null,"late application");
        check(Avatars.select(0) && Avatars.self.asset==Avatars.actor(1).asset,"cache miss");
        check(Avatars.allow(Avatars.AVATAR,false) && Avatars.actor(1)==null,"safety");
        check(Avatars.allow(Avatars.AVATAR,true) && Avatars.actor(1)!=null,"restore");
        Avatars.tick(System.nanoTime(),true);
        check(Avatars.actor(1)==null,"session clear");
        ProviderTest.install(home.resolve("same.pza"),raw);
        Avatars.refresh();
        check(Avatars.count()==1,"raw and compressed duplicate");
        byte[] broken=Files.readAllBytes(model);
        broken[8]^=1;
        Files.write(home.resolve("zzz.pza"),broken);
        Avatars.refresh();
        var previous=Avatars.self;
        check(Avatars.select(1),"damaged request");
        await(()->Avatars.loading().isEmpty());
        check(Avatars.self==previous && !Avatars.message.isEmpty(),"failed load replaced player");
        corruption(home,model,false);corruption(home,sidecar,true);
        provider(home,model,sidecar,key);
        System.out.println("PASS PZC1 round trip, legacy pairing, async selection, peers, safety, corruption, provider refresh");
    }
}
