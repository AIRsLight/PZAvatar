package bridge;

import java.io.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import java.util.zip.*;

/** PZC1 wraps a single raw PZA or PZM with a length, SHA-256 and raw DEFLATE. */
final class PackFile {
    static final int MODEL_LIMIT=384<<20, MOTION_LIMIT=27<<20;
    private static final int MAGIC=0x31435a50, HEADER=40;
    private record Header(int length,byte[] digest){}

    private static MessageDigest sha(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static void size(long n,boolean motion)throws IOException{
        if(n<(motion?240:32) || n>(motion?MOTION_LIMIT:MODEL_LIMIT))
            throw new IOException("Invalid "+(motion?"motion":"model")+" size "+n);
    }
    private static Header header(InputStream in,long length,boolean motion)throws IOException{
        if(length<4 || length>(motion?MOTION_LIMIT:MODEL_LIMIT))throw new IOException("Invalid file size "+length);
        byte[] bytes=in.readNBytes(HEADER);
        if(bytes.length<4)throw new EOFException();
        var b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if(b.getInt()!=MAGIC){size(length,motion);return null;}
        if(bytes.length!=HEADER || length<=HEADER)throw new IOException("Incomplete PZC1 header");
        int raw=b.getInt();
        size(raw,motion);
        if(length>=raw)throw new IOException("Invalid PZC1 lengths");
        byte[] digest=new byte[32];
        b.get(digest);
        return new Header(raw,digest);
    }
    static boolean compressed(Path file)throws IOException{
        try(var in=Files.newInputStream(file)){
            byte[] tag=in.readNBytes(4);
            return tag.length==4 && ByteBuffer.wrap(tag).order(ByteOrder.LITTLE_ENDIAN).getInt()==MAGIC;
        }
    }
    // Scanning a library only needs the name. Limit the amount of input a
    // malformed stream can make the game thread consume before producing it.
    static byte[] nameBytes(Path file,int revision)throws IOException{
        try(var in=new BufferedInputStream(Files.newInputStream(file))){
            in.mark(HEADER);
            Header h=header(in,Files.size(file),false);
            if(h==null){in.reset();return nameBytes(in,revision);}
            var inflater=new Inflater(true);
            try(var data=new InflaterInputStream(new ByteArrayInputStream(in.readNBytes(32768)),inflater)){
                return nameBytes(data,revision);
            }finally{inflater.end();}
        }
    }
    private static byte[] nameBytes(InputStream in,int revision)throws IOException{
        var head=ByteBuffer.wrap(in.readNBytes(8)).order(ByteOrder.LITTLE_ENDIAN);
        if(head.remaining()<8)throw new EOFException();
        int version=head.getInt(),n=head.getInt();
        if((version&0xffffff)!=0x415a50 || revision>0 && version>>>24!='0'+revision ||
            n<=0 || n>8192)throw new IOException("Invalid PZA name");
        byte[] bytes=in.readNBytes(n);
        if(bytes.length!=n)throw new EOFException();
        return bytes;
    }
    // Header hashes are hints for discovery only. Never instantiate an asset
    // until both the stored digest and the requested key have been verified.
    static String key(Path path,boolean scan)throws IOException{
        try(var file=FileChannel.open(path,StandardOpenOption.READ)){
            InputStream in=Channels.newInputStream(file);
            Header h=header(in,file.size(),false);
            if(h!=null){
                if(!scan)inflate(in,h,false);
                return HexFormat.of().formatHex(h.digest);
            }
            file.position(0);
            var hash=sha();
            byte[] chunk=new byte[256<<10];
            for(int n;(n=in.read(chunk))!=-1;)hash.update(chunk,0,n);
            return HexFormat.of().formatHex(hash.digest());
        }
    }
    static ByteBuffer read(Path path,boolean motion,String expected)throws IOException{
        try(var file=FileChannel.open(path,StandardOpenOption.READ)){
            long length=file.size();
            var in=Channels.newInputStream(file);
            Header h=header(in,length,motion);
            if(h!=null){
                if(expected!=null && !HexFormat.of().formatHex(h.digest).equals(expected))throw changed();
                return inflate(in,h,motion);
            }
            ByteBuffer bytes;
            if(motion){
                file.position(0);
                bytes=ByteBuffer.wrap(in.readNBytes((int)length));
                if(bytes.remaining()!=length)throw new EOFException();
            }else bytes=file.map(FileChannel.MapMode.READ_ONLY,0,length);
            if(expected!=null){
                var hash=sha();
                hash.update(bytes.duplicate());
                if(!HexFormat.of().formatHex(hash.digest()).equals(expected))throw changed();
            }
            return bytes;
        }
    }
    private static IOException changed(){return new IOException("Pack changed, refresh the library");}
    private static ByteBuffer inflate(InputStream in,Header h,boolean motion)throws IOException{
        var output=motion?ByteBuffer.allocate(h.length):ByteBuffer.allocateDirect(h.length);
        var inflater=new Inflater(true);
        try{
            byte[] chunk=new byte[64<<10];
            ByteBuffer extra=ByteBuffer.allocate(1);
            while(!inflater.finished()){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Load cancelled");
                if(inflater.needsInput()){
                    int n=in.read(chunk);
                    if(n<0)throw new EOFException("Truncated PZC1 data");
                    inflater.setInput(chunk,0,n);
                }
                int n=inflater.inflate(output.hasRemaining()?output:extra);
                if(extra.position()!=0 || n==0 && !inflater.needsInput() && !inflater.finished())
                    throw new IOException("Invalid DEFLATE payload");
            }
            if(output.hasRemaining() || inflater.getRemaining()!=0 || in.read()!=-1)
                throw new IOException("Incorrect PZC1 length");
            output.flip();
            var hash=sha();
            hash.update(output.duplicate());
            if(!MessageDigest.isEqual(h.digest,hash.digest()))throw new IOException("PZC1 checksum mismatch");
            return output;
        }catch(DataFormatException e){throw new IOException("Invalid DEFLATE payload",e);}
        finally{inflater.end();}
    }
}
