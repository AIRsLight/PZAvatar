using System;
using System.IO;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;

namespace ZedAvatar
{
    // PZC1 | little-endian raw byte count | SHA-256 of the raw file | raw DEFLATE.
    // Shared with the Workshop packager. No Unity dependencies.
    public static class AvatarCompression
    {
        const int Magic=0x31435A50;
        public const int ModelLimit=384*1024*1024, MotionLimit=27*1024*1024;

        static void CheckSize(long size,bool motion)
        {
            if(size<(motion?240:32) || size>(motion?MotionLimit:ModelLimit))
                throw new InvalidDataException("Invalid avatar file size "+size);
        }

        static Stream Payload(FileStream file,bool motion,out int size,out byte[] expected)
        {
            if(file.Length<4 || file.Length>(motion?MotionLimit:ModelLimit))
                throw new InvalidDataException("Invalid avatar file size");
            var reader=new BinaryReader(file,Encoding.UTF8,true);
            if(reader.ReadInt32()!=Magic){
                CheckSize(file.Length,motion);
                file.Position=0;
                expected=null;
                size=(int)file.Length;
                return file;
            }
            size=reader.ReadInt32();
            CheckSize(size,motion);
            expected=reader.ReadBytes(32);
            if(expected.Length!=32 || file.Length<=40 || file.Length>=size)
                throw new InvalidDataException("Invalid PZC1 header");
            return new DeflateStream(file,CompressionMode.Decompress,true);
        }

        internal static BinaryReader ModelReader(FileStream file)
        {
            int size;
            byte[] expected;
            return new BinaryReader(Payload(file,false,out size,out expected));
        }

        // Verify the logical bytes, including the model fingerprint carried by PZM2.
        public static byte[] Verify(string path,bool motion,byte[] modelKey)
        {
            int size;
            byte[] expected;
            using(var file=File.OpenRead(path))
            using(var input=Payload(file,motion,out size,out expected))
            using(var sha=SHA256.Create()){
                var buffer=new byte[128*1024];
                int count=0;
                while(count<size){
                    int n=input.Read(buffer,0,Math.Min(buffer.Length,size-count));
                    if(n==0)throw new InvalidDataException("Truncated avatar");
                    if(count<36){
                        for(int i=0;i<n && count+i<36;i++){
                            int k=count+i;
                            if(k<3 && buffer[i]!=(motion?"PZM":"PZA")[k] ||
                               k==3 && (motion?buffer[i]!='2':buffer[i]<'1' || buffer[i]>'7'))
                                throw new InvalidDataException("Invalid avatar format");
                            if(motion && k>=4 && (modelKey==null || modelKey.Length!=32 || buffer[i]!=modelKey[k-4]))
                                throw new InvalidDataException("Motion and avatar do not match");
                        }
                    }
                    sha.TransformBlock(buffer,0,n,buffer,0);
                    count+=n;
                }
                if(input.ReadByte()!=-1)throw new InvalidDataException("Avatar exceeds declared size");
                sha.TransformFinalBlock(Array.Empty<byte>(),0,0);
                if(expected!=null && !Equal(expected,sha.Hash))
                    throw new InvalidDataException("PZC1 checksum mismatch");
                return sha.Hash;
            }
        }
        static bool Equal(byte[] a,byte[] b){
            if(a.Length!=b.Length)return false;
            for(int i=0;i<a.Length;i++)if(a[i]!=b[i])return false;
            return true;
        }

        // Only replace a newly generated file or a staged copy.
        public static long Compress(string path,bool motion,byte[] modelKey)
        {
            string temp=path+"."+Guid.NewGuid().ToString("N")+".deflate";
            long length=new FileInfo(path).Length;
            var key=Verify(path,motion,modelKey);
            try{
                using(var file=File.OpenRead(path)){
                    if(new BinaryReader(file,Encoding.UTF8,true).ReadInt32()==Magic)return length;
                    file.Position=0;
                    using(var output=new FileStream(temp,FileMode.CreateNew,FileAccess.Write))
                    using(var writer=new BinaryWriter(output)){
                        writer.Write(Magic);
                        writer.Write((int)length);
                        writer.Write(key);
                        using(var stream=new DeflateStream(output,CompressionLevel.Optimal,true))
                            file.CopyTo(stream,128*1024);
                    }
                }
                long packed=new FileInfo(temp).Length;
                if(packed>=length)return length;
                if(!Equal(key,Verify(temp,motion,modelKey)))
                    throw new InvalidDataException("Compression verification failed");
                File.Replace(temp,path,null);
                return packed;
            }finally{if(File.Exists(temp))File.Delete(temp);}
        }
    }
}
