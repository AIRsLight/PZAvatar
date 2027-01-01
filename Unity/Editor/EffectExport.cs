using System;
using System.Linq;
using System.IO;
using System.Collections.Generic;
using UnityEngine;
using UnityEditor;

namespace ZedAvatar
{
    public sealed partial class AvatarExport
    {
        // PZA7 extends PZA6 with a bounded emitter table and mono PCM. No script or file names.
        [Serializable] sealed class Emitter
        {
            public int kind,node,gate=-1,image=-1,shape,limit;
            public bool loop,play,world,add,spot;
            public bool child,hidden;
            public float[] links=Array.Empty<float>();
            public float unit,duration,delay,radius,angle;
            public float[] forward,up,extent;
            public float[] v=new float[14];
            public float[] burst=Array.Empty<float>(),over=Array.Empty<float>(),spread=Array.Empty<float>();
            public float[] tint={1,1,1,1};
        }
        readonly List<Emitter> effects=new List<Emitter>();
        readonly Dictionary<Component,int> emitterIds=new Dictionary<Component,int>();
        readonly Dictionary<AudioClip,int> soundIds=new Dictionary<AudioClip,int>();
        readonly List<short[]> sounds=new List<short[]>();
        int sampleCount;
        const int SoundRate=22050;
        static float[] Rgba(Color c)=>new[]{c.r,c.g,c.b,c.a};
        static float Limit(float f,float a,float b)=>float.IsFinite(f)?Mathf.Clamp(f,a,b):a;
        int SoundId(AudioClip clip)
        {
            if(!clip)return -1;
            if(soundIds.TryGetValue(clip,out int old))return old;
            soundIds[clip]=-1;
            try{
                int count=(int)Math.Ceiling(clip.samples*(double)SoundRate/clip.frequency);
                if(clip.length>15 || count<1 || count>15*SoundRate || sampleCount+count>90*SoundRate ||
                    sounds.Count>=64 || clip.channels<1 || clip.channels>8 || clip.samples>3000000)
                    throw new InvalidDataException("clip budget");
                var values=new float[clip.samples*clip.channels];
                if(!ReadAudio(clip,values))throw new InvalidDataException("PCM unavailable");
                var pcm=new short[count];
                for(int i=0;i<count;i++){
                    double at=i*(double)clip.frequency/SoundRate;
                    int from=Math.Min((int)at,clip.samples-1),to=Math.Min(from+1,clip.samples-1);
                    float sum=0;
                    for(int j=0;j<clip.channels;j++)
                        sum+=Mathf.Lerp(values[from*clip.channels+j],values[to*clip.channels+j],(float)(at-from));
                    pcm[i]=(short)Mathf.RoundToInt(Limit(sum/clip.channels,-1,1)*32767);
                }
                sampleCount+=count;
                sounds.Add(pcm);
                return soundIds[clip]=sounds.Count-1;
            }catch(Exception e){
                report.AppendLine($"Sound skipped {clip.name} ({e.Message})");
                return -1;
            }
        }
        bool ReadAudio(AudioClip clip,float[] data)
        {
            if(clip.loadType==AudioClipLoadType.DecompressOnLoad){
                if(clip.loadState!=AudioDataLoadState.Loaded)clip.LoadAudioData();
                if(clip.loadState==AudioDataLoadState.Loaded && clip.GetData(data,0))return true;
            }
            var file=AssetDatabase.GetAssetPath(clip);
            if(string.IsNullOrEmpty(file))return clip.GetData(data,0);
            string ext=Path.GetExtension(file).ToLowerInvariant();
            if(ext==".wav" && ReadWave(file,clip,data))return true;
            // Background loading and headless editors can report a clip before PCM is accessible.
            string tool=Environment.GetEnvironmentVariable("PZA_FFMPEG");
            if(!string.IsNullOrEmpty(tool) && Path.IsPathRooted(tool) && File.Exists(tool) &&
                new[]{".wav",".mp3",".ogg",".flac",".aiff"}.Contains(ext) && File.Exists(file)){
                string full=Path.GetFullPath(file);
                if(full.Contains("\""))return false;
                var start=new System.Diagnostics.ProcessStartInfo{
                    FileName=tool,UseShellExecute=false,CreateNoWindow=true,RedirectStandardOutput=true,
                    Arguments="-v error -nostdin -protocol_whitelist file,pipe -f "+ext.Substring(1)+" -i \""+full+
                        "\" -t 15 -vn -ac "+clip.channels+" -ar "+clip.frequency+" -f f32le pipe:1"
                };
                using(var p=System.Diagnostics.Process.Start(start)){
                    byte[] bytes=new byte[data.Length*4];
                    int used=0;
                    var input=p.StandardOutput.BaseStream;
                    while(used<bytes.Length){
                        int n=input.Read(bytes,used,bytes.Length-used);
                        if(n==0)break;
                        used+=n;
                    }
                    input.CopyTo(Stream.Null);
                    if(p.WaitForExit(5000) && p.ExitCode==0 && used>=4){
                        Buffer.BlockCopy(bytes,0,data,0,used-used%4);
                        return true;
                    }
                }
            }
            ReadCompressed(clip,data);
            return true;
        }
        static bool ReadWave(string path,AudioClip source,float[] data)
        {
            if(!File.Exists(path))return false;
            using(var reader=new BinaryReader(File.OpenRead(path))){
                var stream=reader.BaseStream;
                if(stream.Length<44 || reader.ReadInt32()!=0x46464952)return false;
                stream.Position=8;
                if(reader.ReadInt32()!=0x45564157)return false;
                int format=0,channels=0,hz=0,bits=0;
                while(stream.Position+8<=stream.Length){
                    int tag=reader.ReadInt32(),n=reader.ReadInt32();
                    if(n<0 || n>stream.Length-stream.Position)return false;
                    long next=stream.Position+n+(n&1);
                    if(tag==0x20746d66 && n>=16){
                        format=reader.ReadUInt16();channels=reader.ReadUInt16();hz=reader.ReadInt32();
                        stream.Position+=6;bits=reader.ReadUInt16();
                    }else if(tag==0x61746164 && channels>0 && channels<=8 && hz>0 && hz<=384000 &&
                        (format==1 && (bits==8||bits==16||bits==24||bits==32) || format==3 && bits==32)){
                        int count=n/(bits/8)/channels;
                        if(count<=0 || count>3000000 || count>hz*16)return false;
                        var samples=new float[count*channels];
                        for(int i=0;i<samples.Length;i++){
                            if(format==3)samples[i]=reader.ReadSingle();
                            else if(bits==8)samples[i]=(reader.ReadByte()-128)/128f;
                            else if(bits==16)samples[i]=reader.ReadInt16()/32768f;
                            else if(bits==24)samples[i]=(reader.ReadByte() | reader.ReadByte()<<8 | reader.ReadSByte()<<16)/8388608f;
                            else samples[i]=reader.ReadInt32()/2147483648f;
                        }
                        for(int i=0;i<source.samples;i++){
                            int src=Math.Min(count-1,(int)((long)i*hz/source.frequency))*channels;
                            float sum=0;
                            for(int j=0;j<channels;j++)sum+=samples[src+j];
                            for(int j=0;j<source.channels;j++)data[i*source.channels+j]=sum/channels;
                        }
                        return true;
                    }
                    stream.Position=next;
                }
            }
            return false;
        }
        static void ReadCompressed(AudioClip source,float[] data)
        {
            // Import a disposable duplicate. Never change the original audio importer.
            var from=AssetDatabase.GetAssetPath(source);
            if(!(AssetImporter.GetAtPath(from) is AudioImporter))throw new InvalidDataException("missing audio importer");
            string to="Assets/PZA_TempSound_"+Guid.NewGuid().ToString("N")+Path.GetExtension(from);
            if(!AssetDatabase.CopyAsset(from,to))throw new IOException("temporary audio import");
            try{
                var importer=(AudioImporter)AssetImporter.GetAtPath(to);
                var opt=importer.defaultSampleSettings;
                opt.loadType=AudioClipLoadType.DecompressOnLoad;
                opt.compressionFormat=AudioCompressionFormat.PCM;
                opt.sampleRateSetting=AudioSampleRateSetting.OverrideSampleRate;
                opt.sampleRateOverride=(uint)source.frequency;
                importer.loadInBackground=false;
                importer.defaultSampleSettings=opt;
                importer.SetOverrideSampleSettings("Standalone",opt);
                importer.SaveAndReimport();
                var copy=AssetDatabase.LoadAssetAtPath<AudioClip>(to);
                if(!copy || copy.frequency!=source.frequency || copy.channels!=source.channels ||
                    !copy.LoadAudioData() || !copy.GetData(data,0))throw new InvalidDataException("compressed clip could not be decoded");
            }finally{AssetDatabase.DeleteAsset(to);}
        }
        Emitter NewEmitter(Component source,int kind)
        {
            var t=source.transform;
            var e=new Emitter{kind=kind,node=Id(t),unit=unit,
                forward=XYZ(toModel.MultiplyVector(t.forward).normalized),
                up=XYZ(toModel.MultiplyVector(t.up).normalized)};
            if(source is Behaviour b)e.gate=EnableGate(b).channel;
            emitterIds[source]=effects.Count;
            effects.Add(e);
            return e;
        }
        void CollectEffects()
        {
            foreach(var l in root.GetComponentsInChildren<Light>(true).Where(l=>Available(l.transform)&&CanEnable(l,l.enabled)&&
                (l.type==LightType.Point || l.type==LightType.Spot)).Take(24)){
                var e=NewEmitter(l,0);
                e.spot=l.type==LightType.Spot;
                Rgba(l.color).CopyTo(e.v,0);
                e.v[4]=l.intensity;e.v[5]=l.range;e.v[6]=l.spotAngle;e.v[7]=l.innerSpotAngle;
            }
            foreach(var a in root.GetComponentsInChildren<AudioSource>(true).Where(a=>Available(a.transform)&&CanEnable(a,a.enabled)).Take(48)){
                var e=NewEmitter(a,1);
                e.loop=a.loop;e.play=a.playOnAwake;
                e.v[4]=a.volume;e.v[5]=a.pitch;e.v[6]=a.minDistance;e.v[7]=a.maxDistance;
                e.v[8]=a.spatialBlend;e.v[10]=SoundId(a.clip);
            }
            var systems=root.GetComponentsInChildren<ParticleSystem>(true);
            var children=new HashSet<ParticleSystem>();
            foreach(var ps in systems){
                var sub=ps.subEmitters;
                if(sub.enabled)for(int i=0;i<sub.subEmittersCount;i++)children.Add(sub.GetSubEmitterSystem(i));
            }
            foreach(var p in systems.Where(p=>Available(p.transform))){
                if(effects.Count(x=>x.kind==2)>=256){report.AppendLine("Particle emitter limit 256");break;}
                var r=p.GetComponent<ParticleSystemRenderer>();
                bool hidden=!r || !CanEnable(r,r.enabled) || r.renderMode==ParticleSystemRenderMode.None;
                if((hidden && !p.subEmitters.enabled) || p.main.maxParticles<=0)continue;
                var e=NewEmitter(p,2);
                e.child=children.Contains(p);e.hidden=hidden;
                if(!hidden){
                    if(!enableIndex.TryGetValue(r,out int gate))
                        enableIndex.Add(r,gate=ChannelFor("enabled",enableIndex.Count,0,r.enabled?1:0));
                    e.gate=gate;
                }
                var m=p.main;var em=p.emission;var shape=p.shape;
                e.world=m.simulationSpace==ParticleSystemSimulationSpace.World;
                e.loop=m.loop;e.play=m.playOnAwake;
                e.duration=Limit(m.duration,.02f,600);e.delay=Limit(m.startDelay.Evaluate(0,.5f),0,60);
                e.limit=Mathf.Clamp(m.maxParticles,1,256);
                var mat=hidden?null:r.sharedMaterial;
                if(mat){
                    var tex=MapTex(mat,"_MainTex")??MapTex(mat,"_BaseMap");
                    if(tex is Texture2D && textures.Count<232)e.image=TextureId(tex);
                    e.add=(mat.HasProperty("_DstBlend") && mat.GetInt("_DstBlend")==1) ||
                           mat.shader.name.IndexOf("Additive",StringComparison.OrdinalIgnoreCase)>=0;
                    e.tint=Rgba(mat.HasProperty("_TintColor")?mat.GetColor("_TintColor"):
                        mat.HasProperty("_BaseColor")?mat.GetColor("_BaseColor"):
                        mat.HasProperty("_Color")?mat.GetColor("_Color"):Color.white);
                }
                var ls=p.transform.lossyScale;
                e.unit=Limit(unit*(m.scalingMode==ParticleSystemScalingMode.Shape?1:
                    Mathf.Max(Mathf.Abs(ls.x),Mathf.Abs(ls.y),Mathf.Abs(ls.z))),.00001f,10);
                if(shape.enabled){
                    string type=shape.shapeType.ToString();
                    e.shape=type.Contains("Box")?3:type.Contains("Cone")?2:type.Contains("Circle")?4:1;
                    e.radius=Limit(shape.radius,0,20);e.angle=Limit(shape.angle,0,90);
                    e.extent=XYZ(shape.scale);
                    var rot=Quaternion.Euler(shape.rotation);
                    e.forward=XYZ(toModel.MultiplyVector(p.transform.TransformDirection(rot*Vector3.forward)).normalized);
                    e.up=XYZ(toModel.MultiplyVector(p.transform.TransformDirection(rot*Vector3.up)).normalized);
                }

                Rgba(m.startColor.Evaluate(0,.5f)).CopyTo(e.v,0);
                e.v[4]=em.rateOverTime.Evaluate(0,.5f);
                e.v[5]=m.startLifetime.Evaluate(0,.5f);e.v[6]=m.startSpeed.Evaluate(0,.5f);
                e.v[7]=m.startSize.Evaluate(0,.5f);e.v[8]=em.enabled?1:0;e.v[9]=m.gravityModifier.Evaluate(0,.5f);
                e.v[11]=em.rateOverDistance.Evaluate(0,.5f);
                e.spread=new[]{m.startLifetime.Evaluate(0,1)-e.v[5],m.startSpeed.Evaluate(0,1)-e.v[6],m.startSize.Evaluate(0,1)-e.v[7]};
                var bursts=new List<float>();
                for(int i=0;i<em.burstCount && bursts.Count<128;i++){
                    var b=em.GetBurst(i);
                    for(int cycle=0;cycle<(b.cycleCount==0?64:b.cycleCount) && bursts.Count<128;cycle++){
                        float time=b.time+cycle*b.repeatInterval;
                        if(time>e.duration)break;
                        bursts.Add(time);
                        bursts.Add(Limit(b.count.Evaluate(0,.5f),0,e.limit));
                    }
                }
                e.burst=bursts.ToArray();
                if(e.burst.Length>=2)e.v[12]=e.burst[1];
                e.v[13]=p.collision.enabled?1:0;
                var grad=p.colorOverLifetime;
                var curve=p.sizeOverLifetime;
                var keys=new List<float>();
                for(int i=0;i<=8;i++){
                    float t=i/8f;
                    keys.AddRange(Rgba(grad.enabled?grad.color.Evaluate(t,.5f):Color.white));
                    keys.Add(curve.enabled?curve.size.Evaluate(t,.5f):1f);
                }
                e.over=keys.ToArray();
            }
            foreach(var p in systems){
                var sub=p.subEmitters;
                if(!sub.enabled || !emitterIds.TryGetValue(p,out int parent))continue;
                var events=new List<float>();
                for(int i=0;i<sub.subEmittersCount && events.Count<48;i++){
                    var other=sub.GetSubEmitterSystem(i);
                    if(!other || !emitterIds.TryGetValue(other,out int target))continue;
                    int trigger=(int)sub.GetSubEmitterType(i);
                    if(trigger>2 || parent==target)continue;
                    events.Add(target);events.Add(trigger);events.Add(sub.GetSubEmitterEmitProbability(i));
                }
                effects[parent].links=events.ToArray();
            }
            report.AppendLine($"Particle events={effects.Sum(e=>e.links.Length)/3} children={effects.Count(e=>e.child)} hidden emitters={effects.Count(e=>e.hidden)}");
        }
        bool EffectBinding(Component c,string key,out int channel)
        {
            channel=-1;
            if(!emitterIds.TryGetValue(c,out int id))return false;
            int slot=-1;
            string name=key.Replace(".scalar","").Replace(".maxColor.",".").Replace(".minColor.",".");
            if(c is Light){
                if(name.StartsWith("m_Color."))slot="rgba".IndexOf(name.Last());
                else if(name=="m_Intensity")slot=4;
                else if(name=="m_Range")slot=5;
                else if(name=="m_SpotAngle")slot=6;
                else if(name=="m_InnerSpotAngle")slot=7;
            }else if(c is AudioSource){
                if(name=="m_Volume")slot=4;
                else if(name=="m_Pitch")slot=5;
                else if(name=="MaxDistance"||name=="m_MaxDistance")slot=7;
                else if(name=="MinDistance"||name=="m_MinDistance")slot=6;
                else if(name=="m_audioClip"||name=="m_Resource")slot=10;
            }else if(c is ParticleSystem){
                if(name.StartsWith("InitialModule.startColor."))slot="rgba".IndexOf(name.Last());
                else if(name=="EmissionModule.rateOverTime"||name=="EmissionModule.rate")slot=4;
                else if(name=="InitialModule.startLifetime")slot=5;
                else if(name=="InitialModule.startSpeed")slot=6;
                else if(name=="InitialModule.startSize")slot=7;
                else if(name=="EmissionModule.enabled")slot=8;
                else if(name=="InitialModule.gravityModifier")slot=9;
                else if(name=="EmissionModule.rateOverDistance")slot=11;
                else if(name=="EmissionModule.m_Bursts.Array.data[0].countCurve")slot=12;
                else if(name=="CollisionModule.enabled")slot=13;
            }
            if(slot<0)return false;
            channel=ChannelFor(slot==10?"sound":"effect",id,slot,effects[id].v[slot]);
            return true;
        }
        void WriteEffects()
        {
            report.AppendLine($"PZA7 lights={effects.Count(e=>e.kind==0)} sources={effects.Count(e=>e.kind==1)} sounds={sounds.Count} seconds={sampleCount/(float)SoundRate:F2} particles={effects.Count(e=>e.kind==2)}");
            w.Write(effects.Count);
            foreach(var e in effects)Text(JsonUtility.ToJson(e));
            w.Write(sounds.Count);
            foreach(var audio in sounds){
                w.Write(audio.Length);
                foreach(var s in audio)w.Write(s);
            }
        }
    }
}
