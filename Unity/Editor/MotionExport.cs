using System;
using System.IO;
using System.Linq;
using System.Text;
using System.Collections.Generic;
using UnityEditor;
using UnityEditor.Animations;
using UnityEngine;
using UnityEngine.Animations;
using UnityEngine.Playables;
using H=UnityEngine.HumanBodyBones;


namespace ZedAvatar
{
    public sealed partial class AvatarExport
    {
        enum Slot { Action, Stand, Walk, Run, Sprint, Back, Left, Right, Crouch, Sneak, Jump, Fall, Land, RunBack, RunLeft, RunRight }
        [Serializable] class RigGraph {
            public List<Parameter> parameters;
            public List<Layer> layers;
            public List<Clip> clips;
            public List<Channel> channels;
            public List<int> origins=new List<int>();
            public int[] samples,emotes;
        }
        const string SdkFolder="Packages/com.vrchat.avatars/Samples/AV3 Demo Assets/Animation/";
        const int MaxFrames=22000, MaxActions=160;
        bool bodyProgram;
        readonly RigGraph rigGraph=new RigGraph();
        readonly Dictionary<int,AnimationClip> bodyClips=new Dictionary<int,AnimationClip>();
        readonly AnimationClip[] emotes=new AnimationClip[17];
        static readonly string[] proxyNames={"","stand_wave","stand_clap","stand_point","stand_cheer","dance","backflip","stand_sadkick","die",
            "seated_raise_hand","seated_clap","seated_point","seated_laugh","seated_drum","seated_shake_fist","seated_disapprove","seated_disbelief"};
        static readonly string[] managerNames={"","1] Wave","2] Clap","3] Point","4] Cheer","5] Dance","6] BackFlip","8] Sad","7] Die",
            "3] Raise Hand","5] Clap","2] Point","1] Laugh","4] Drum","6] Angry Fist","8] Disapprove","7] Disbelief"};
        const string ManagerPath="Packages/vrchat.blackstartx.gesture-manager/Resources/Gm/Animations/Emote/";
        void BodyClip(int index,Clip output,AnimationClip source)
        {
            var clip=source;
            string key=source.name.ToLowerInvariant().Replace("rebased ","");
            int emote=key.StartsWith("proxy_")?Array.IndexOf(proxyNames,key.Substring(6)):-1;
            if(emote>0 && source.length<.06f && emotes[emote])clip=emotes[emote];
            if(emote>0 && clip.length<.06f)return;
            if(clip.humanMotion){
                var b=AnimationUtility.GetCurveBindings(clip);
                if(!b.Any(x=>x.type==typeof(Animator) && (x.propertyName.StartsWith("Root") ||
                    x.propertyName.Contains("Spine") || x.propertyName.Contains("Arm") ||
                    x.propertyName.Contains("Leg") || x.propertyName.Contains("Chest"))))return;
                bool crawlStep=key.Contains("crawl") && !key.Contains("idle") && !key.Contains("still");
                if(clip.length<.06f && key.StartsWith("proxy_") && (key.Contains("walk") ||
                    key.Contains("strafe") || key.Contains("run") || key.Contains("sprint") || crawlStep))return;
                if(key.Contains("tpose") || key.Contains("ikpose"))return;
                output.length=Mathf.Max(clip.length,1f/60);
                output.loop=clip.isLooping;
                bodyClips[index]=clip;
            }
            foreach(var binding in AnimationUtility.GetCurveBindings(source)){
                if(binding.type!=typeof(Animator) || !paramsByName.TryGetValue(binding.propertyName,out int id))continue;
                var c=AnimationUtility.GetEditorCurve(source,binding);
                if(c==null || c.length==0)continue;
                try{output.curves.Add(new Curve{channel=ChannelFor("parameter",id,0,fx.parameters[id].initial),keys=Sample(c)});}
                catch(ArithmeticException){}
            }
        }
        void CollectProgram(List<ClipPlan> entries,StringBuilder log)
        {
            for(int id=1;id<emotes.Length;id++){
                var path=ManagerPath+"[EMOTE "+managerNames[id]+".anim";
                if(!File.Exists(path))continue;
                var clip=AssetDatabase.LoadAssetAtPath<AnimationClip>(path);
                if(clip && clip.humanMotion && clip.length>.05f)emotes[id]=clip;
            }
            Param("VRCEmote",1);
            foreach(string kind in new[]{"Base","Gesture","FX","Action"}){
                var layer=Many(descriptor,"baseAnimationLayers").FirstOrDefault(l=>NameOf(l,"type")==kind);
                var source=ReadField(layer,"animatorController") as RuntimeAnimatorController;
                if(!source || Flag(layer,"isDefault")){
                    if(kind!="Base" && kind!="Action")continue;
                    string type=kind=="Base"?"Locomotion":"Action";
                    source=AssetDatabase.LoadAssetAtPath<AnimatorController>(SdkFolder+"Controllers/vrc_AvatarV3"+type+"Layer.controller");
                }
                overrides.Clear();motionIndex.Clear();
                if(source is AnimatorOverrideController over){
                    var pairs=new List<KeyValuePair<AnimationClip,AnimationClip>>();
                    over.GetOverrides(pairs);
                    foreach(var pair in pairs)if(pair.Value)overrides[pair.Key]=pair.Value;
                    source=over.runtimeAnimatorController;
                }
                if(!(source is AnimatorController ctrl))continue;
                if((kind=="FX" || kind=="Gesture") && !ctrl.animationClips.Any(c=>c && c.humanMotion))continue;
                ControllerInputs(ctrl,kind,log);
                var layers=ctrl.layers;
                for(int j=0;j<layers.Length;j++){
                    int count=fx.layers.Count;
                    CompileLayer(layers[j],j);
                    if(fx.layers.Count==count)continue;
                    rigGraph.origins.Add(kind=="Action"?4:kind=="Base"?(j==0?1:2):kind=="FX"?3:5);
                }
            }
            foreach(var clip in emotes.Concat(bodyClips.Values)){
                if(!clip || entries.Any(c=>c.source==clip))continue;
                if(clip.length>180 || entries.Count(c=>c.slot==Slot.Action)>=MaxActions)continue;
                entries.Add(new ClipPlan{source=clip,slot=Slot.Action,label=clip.name,loop=clip.isLooping,speed=1});
            }
            log.AppendLine($"Humanoid layers={fx.layers.Count} clips={bodyClips.Count} defaultEmotes={emotes.Count(c=>c)}");
        }
        byte[] GraphBytes(List<ClipPlan> entries)
        {
            rigGraph.parameters=fx.parameters;rigGraph.layers=fx.layers;rigGraph.clips=fx.clips;rigGraph.channels=fx.channels;
            int Lookup(AnimationClip clip)=>clip?entries.FindIndex(p=>p.source==clip)+1:0;
            rigGraph.samples=new int[fx.clips.Count];
            foreach(var pair in bodyClips)rigGraph.samples[pair.Key]=Lookup(pair.Value);
            rigGraph.emotes=emotes.Select(Lookup).ToArray();
            byte[] json=Encoding.UTF8.GetBytes(JsonUtility.ToJson(rigGraph));
            if(json.Length>8*1024*1024)throw new InvalidDataException("Avatar motion graph too large");
            return json;
        }
        class ClipPlan
        {
            public Slot slot;
            public string label;
            public AnimationClip source;
            public bool loop,mirror;
            public float speed;
        }
        readonly List<ClipPlan> plan=new List<ClipPlan>();
        void AddMotion(Slot slot,AnimationClip clip,string label,bool loop,float speed,bool mirror=false)
        {
            if(!clip)return;
            if(!clip.humanMotion){

                return;
            }
            if(plan.Any(c=>slot==Slot.Action?c.slot==slot && c.source==clip && c.mirror==mirror:c.slot==slot))return;
            if(slot==Slot.Action && plan.Count(c=>c.slot==Slot.Action)>=MaxActions)return;
            if(slot!=Slot.Action && clip.length<=.05f &&
                slot!=Slot.Stand && slot!=Slot.Crouch && slot!=Slot.Jump && slot!=Slot.Fall)return;
            if(clip.length>180 || speed<=0 || float.IsNaN(speed) || float.IsInfinity(speed)){

                return;
            }
            string title=string.IsNullOrWhiteSpace(label)?clip.name:label;
            if(title.StartsWith("rebased ",StringComparison.Ordinal))title=title.Substring(8);
            if(title.Length>64)title=title.Substring(0,64);
            plan.Add(new ClipPlan{slot=slot,source=clip,label=title,loop=loop,speed=Mathf.Clamp(speed,.1f,4),mirror=mirror});
        }

        void CollectLayer(string type)
        {
            var l=Many(descriptor,"baseAnimationLayers").FirstOrDefault(v=>NameOf(v,"type")==type);
            var source=ReadField(l,"animatorController") as RuntimeAnimatorController;
            if(!source || Flag(l,"isDefault")){
                string name=type=="Base"?"Locomotion":"Action";
                source=AssetDatabase.LoadAssetAtPath<AnimatorController>(SdkFolder+"Controllers/vrc_AvatarV3"+name+"Layer.controller");
            }
            var clips=new Dictionary<AnimationClip,AnimationClip>();
            if(source is AnimatorOverrideController over){
                var pairs=new List<KeyValuePair<AnimationClip,AnimationClip>>();
                over.GetOverrides(pairs);
                foreach(var pair in pairs)if(pair.Value)clips[pair.Key]=pair.Value;
                source=over.runtimeAnimatorController;
            }
            if(!(source is AnimatorController ctrl))return;
            void Walk(Motion motion,string state,bool mirror,float speed,int depth,Vector2? at=null)
            {
                if(!motion || depth>12)return;
                if(motion is BlendTree tree){
                    bool locomotion=tree.blendParameter=="VelocityX" || tree.blendParameter=="MovementX";
                    foreach(var branch in tree.children)
                        Walk(branch.motion,state,mirror^branch.mirror,speed*Mathf.Abs(branch.timeScale),depth+1,locomotion?branch.position:at);
                    return;
                }
                if(!(motion is AnimationClip clip))return;
                if(clips.TryGetValue(clip,out var other))clip=other;
                if(!clip || !clip.humanMotion)return;
                var key=clip.name.ToLowerInvariant();
                bool proxy=key.StartsWith("proxy_") || key.StartsWith("rebased proxy_");
                bool crouch=state.Contains("crouch")||key.Contains("crouch");
                bool action=type=="Action" || state.Contains("override/") || state.Contains("fixedpose") || state.Contains("emote");
                if(action){
                    if(proxy || key.Contains("tpose") || key.Contains("ikpose") || key.Contains("empty"))return;
                    AddMotion(Slot.Action,clip,null,clip.isLooping,speed,mirror);
                    return;
                }
                Slot? slot=null;
                // CollectProgram keeps the stationary prone leaf in its original
                // blend tree. Do not reuse its (0,0) velocity as the standing slot.
                if(state.Contains("prone") || state.Contains("crawl"))return;
                if(state.Contains("land") || key.Contains("landing"))slot=Slot.Land;
                else if(state.Contains("hop") || state.EndsWith("/jump") || key.Contains("jump"))slot=Slot.Jump;
                else if(state.Contains("fall") || key.Contains("fall"))slot=Slot.Fall;
                else if(at.HasValue){
                    var xy=at.Value;
                    if(xy.sqrMagnitude<.0001f)slot=crouch?Slot.Crouch:Slot.Stand;
                    else if(Math.Abs(xy.x)<.001f){
                        if(crouch)slot=Slot.Sneak;
                        else if(xy.y<0)slot=xy.y< -2?Slot.RunBack:Slot.Back;
                        else slot=xy.y>4.5f?Slot.Sprint:xy.y>2.2f?Slot.Run:Slot.Walk;
                    }else if(Math.Abs(xy.y)<.001f && !crouch)
                        slot=xy.x< -2?Slot.RunLeft:xy.x>2?Slot.RunRight:xy.x<0?Slot.Left:Slot.Right;
                }else if(state.Contains("idle") || state.Contains("standing") || state.Contains("stand still"))slot=Slot.Stand;
                else if(state.Contains("sprint"))slot=Slot.Sprint;
                else if(state.Contains("run"))slot=Slot.Run;
                else if(state.Contains("walk"))slot=crouch?Slot.Sneak:Slot.Walk;
                else if(crouch)slot=Slot.Crouch;
                else if(state.Contains("pose") && !proxy)slot=Slot.Action;
                if(slot.HasValue)AddMotion(slot.Value,clip,null,clip.isLooping,speed,mirror);
            }
            void Machine(AnimatorStateMachine sm,string path,int depth)
            {
                if(!sm || depth>12)return;
                foreach(var entry in sm.states){
                    var state=entry.state;
                    Walk(state.motion,(path+"/"+state.name).ToLowerInvariant(),state.mirror,Math.Abs(state.speed),0);
                }
                foreach(var sub in sm.stateMachines)Machine(sub.stateMachine,path+"/"+sub.stateMachine.name,depth+1);
            }
            foreach(var layer in ctrl.layers)Machine(layer.stateMachine,layer.name,0);
        }

        static readonly H[] BodyOrder={
            H.Hips,H.Spine,H.Chest,H.UpperChest,H.Neck,H.Head,
            H.LeftShoulder,H.LeftUpperArm,H.LeftLowerArm,H.LeftHand,
            H.RightShoulder,H.RightUpperArm,H.RightLowerArm,H.RightHand,
            H.LeftUpperLeg,H.LeftLowerLeg,H.LeftFoot,H.RightUpperLeg,H.RightLowerLeg,H.RightFoot
        };
        static H[] Bones()
        {
            var list=BodyOrder.ToList();
            foreach(string side in new[]{"Left","Right"})
                foreach(string finger in new[]{"Thumb","Index","Middle","Ring","Little"})
                    foreach(string level in new[]{"Proximal","Intermediate","Distal"})
                        list.Add((H)Enum.Parse(typeof(H),side+finger+level));
            return list.ToArray();
        }
        static string ReadName(BinaryReader r){
            int n=r.ReadInt32();
            if(n<0 || n>32768)throw new InvalidDataException("Invalid node name");
            return Encoding.UTF8.GetString(r.ReadBytes(n));
        }
        int[] MatchSkeleton(string pack,Transform[] targets)
        {
            using(var source=File.OpenRead(pack))
            using(var r=AvatarCompression.ModelReader(source)){
                int version=r.ReadInt32();
                if((version!=0x36415A50 && version!=0x37415A50) || ReadName(r)!=root.name)
                    throw new InvalidDataException("请选择同一角色的 PZA6 或 PZA7 文件。");
                if(r.ReadBytes(12).Length!=12)throw new EndOfStreamException();
                int count=r.ReadInt32();
                if(count<1 || count>8192)throw new InvalidDataException("Invalid node count");
                int[] result=Enumerable.Repeat(-1,targets.Length).ToArray();
                for(int i=0;i<count;i++){
                    r.ReadInt32();
                    string name=ReadName(r);
                    Vector3 point=new Vector3(r.ReadSingle(),r.ReadSingle(),r.ReadSingle());
                    string driver=ReadName(r);
                    for(int j=0;j<targets.Length;j++){
                        var t=targets[j];
                        if(t && result[j]<0 && t.name==name && Vector3.Distance(point,Point(t.position))<.001f &&
                            (j>=BodyOrder.Length || body.TryGetValue(t,out var bone) && bone==driver))
                            result[j]=i;
                    }
                }
                for(int i=0;i<BodyOrder.Length;i++)
                    if(targets[i] && result[i]<0)throw new InvalidDataException("角色骨架不匹配 "+BodyOrder[i]);
                return result;
            }
        }
        static Quaternion ModelRotation(Transform root,Transform target){
            if(!target)return Quaternion.identity;
            var r=Quaternion.Inverse(root.rotation)*target.rotation;
            return new Quaternion(-r.x,r.y,-r.z,r.w).normalized;
        }
        void WriteClip(BinaryWriter dst,ClipPlan entry,Transform[] target,Quaternion[] rest,Vector3 hips,int samples)
        {
            var clip=entry.source;
            var graph=PlayableGraph.Create("PZA Humanoid");
            try{
                graph.SetTimeUpdateMode(DirectorUpdateMode.Manual);
                var output=AnimationPlayableOutput.Create(graph,"Body",animator);
                var playable=AnimationClipPlayable.Create(graph,clip);
                playable.SetApplyFootIK(false);
                playable.SetApplyPlayableIK(false);
                playable.SetSpeed(0);
                output.SetSourcePlayable(playable);
                graph.Play();
                dst.Write((byte)entry.slot);
                var title=Encoding.UTF8.GetBytes(entry.label);
                dst.Write(title.Length);dst.Write(title);
                dst.Write(entry.loop || samples==1);
                dst.Write(entry.mirror);
                var bindings=AnimationUtility.GetCurveBindings(clip);
                int fingers=0;
                foreach(var b in bindings)if(b.propertyName.Contains("Hand.")){
                    if(b.propertyName.StartsWith("Left"))fingers|=1;
                    if(b.propertyName.StartsWith("Right"))fingers|=2;
                }
                dst.Write((byte)fingers);
                dst.Write(samples);
                dst.Write(samples==1?0:clip.length/entry.speed);
                Quaternion[] first=new Quaternion[50];
                float change=0;
                for(int frame=0;frame<samples;frame++){
                    double t=samples==1?0:clip.length*(double)frame/(samples-1);
                    playable.SetTime(t);
                    graph.Evaluate(0);
                    Vector3 offset=Point(target[0].position)-hips;
                    if(!float.IsFinite(offset.sqrMagnitude) || offset.sqrMagnitude>4)
                        throw new InvalidDataException("无效骨盆位移 "+entry.label+" "+offset);
                    dst.Write(offset.x);dst.Write(offset.y);dst.Write(offset.z);
                    for(int j=0;j<target.Length;j++){
                        Quaternion q=ModelRotation(root,target[j])*Quaternion.Inverse(rest[j]);
                        if(!float.IsFinite(q.w))throw new InvalidDataException("无效旋转 "+entry.label);
                        if(frame==0)first[j]=q;
                        else if(j<20)change=Mathf.Max(change,Quaternion.Angle(first[j],q));
                        dst.Write(q.x);dst.Write(q.y);dst.Write(q.z);dst.Write(q.w);
                    }
                    if(frame==0)report.Append($" pelvis={offset:F4} arm={Quaternion.Angle(first[7],Quaternion.identity):F1}");
                }
                report.AppendLine($" rotationRange={change:F1}");
            }finally{graph.Destroy();}
        }

        void BakeMotions(string pack,string path)
        {
            CollectLayer("Base");
            var program=new AvatarExport { descriptor=descriptor, bodyProgram=true };
            program.CollectProgram(plan,report);
            var transforms=Bones().Select(b=>animator.GetBoneTransform(b)).ToArray();
            var modelKey=AvatarCompression.Verify(pack,false,null);
            var mapping=MatchSkeleton(pack,transforms);
            var rest=transforms.Select(t=>ModelRotation(root,t)).ToArray();
            var hips=Point(transforms[0].position);
            var temp=path+"."+Guid.NewGuid().ToString("N")+".tmp";
            try{
                using(var dst=new BinaryWriter(new BufferedStream(File.Create(temp),65536))){
                    dst.Write(0x324D5A50);
                    dst.Write(modelKey);
                    foreach(int id in mapping)dst.Write(id);
                    var entries=plan.OrderBy(c=>c.slot==Slot.Action?1:0).ToList();
                    byte[] graph=program.GraphBytes(entries);
                    dst.Write(graph.Length);dst.Write(graph);
                    dst.Write(entries.Count);
                    int total=0;
                    animator.enabled=true;
                    animator.applyRootMotion=false;
                    animator.cullingMode=AnimatorCullingMode.AlwaysAnimate;
                    animator.runtimeAnimatorController=null;
                    animator.fireEvents=false;
                    animator.Rebind();
                    foreach(var entry in entries){
                        int n=entry.source.length<=.00001f?1:Mathf.CeilToInt(entry.source.length*30)+1;
                        total+=n;
                        if(total>MaxFrames)throw new InvalidDataException("动作帧数超过上限 22000，请精简配置。");
                        report.Append($"Motion {entry.slot} {entry.label} frames={n}");
                        WriteClip(dst,entry,transforms,rest,hips,n);
                    }
                    report.AppendLine($"Motion clips={entries.Count} frames={total} fingers={mapping.Skip(20).Count(i=>i>=0)}");
                }
                CompressOutput(temp,modelKey);
                if(File.Exists(path))File.Replace(temp,path,null);
                else File.Move(temp,path);
            }finally{if(File.Exists(temp))File.Delete(temp);}
        }
        void MotionOnly(GameObject clone,string path)
        {
            root=clone.transform;
            Init();
            descriptor=root.GetComponents<Component>().FirstOrDefault(c=>c && c.GetType().Name=="VRCAvatarDescriptor");
            var source=Environment.GetEnvironmentVariable("PZA_MOTION_SOURCE");
            string pack=Path.ChangeExtension(path,".pza");
            if(!string.IsNullOrEmpty(source))pack=Path.Combine(source,Path.GetFileName(pack));
            BakeMotions(pack,path);
            File.WriteAllText(path+".txt",report.ToString(),new UTF8Encoding(false));
        }

        [MenuItem("Tools/PZ Avatar/Update motions only...")]
        public static void ExportMotionOnly()
        {
            try{
                var selected=Selection.activeGameObject;
                if(!selected || EditorUtility.IsPersistent(selected))throw new Exception("请在场景中选择角色的根对象。");
                string folder=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),"Zomboid","AvatarBridge");
                string pack=EditorUtility.OpenFilePanel("选择同一角色包",folder,"pza");
                if(string.IsNullOrEmpty(pack))return;
                string path=Path.ChangeExtension(pack,".pzam");
                new AvatarExport().Build(selected,path);
                EditorUtility.RevealInFinder(path);
            }catch(Exception e){Debug.LogException(e);EditorUtility.DisplayDialog("PZ Avatar",e.Message,"OK");}
        }
    }
}
