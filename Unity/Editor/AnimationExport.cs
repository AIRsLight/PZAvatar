using System;
using System.Linq;
using System.IO;
using System.Collections;
using System.Collections.Generic;
using System.Text;
using UnityEditor;
using UnityEditor.Animations;
using UnityEngine;
using Object=UnityEngine.Object;

namespace ZedAvatar
{
    public sealed partial class AvatarExport
    {
        [Serializable] class Graph
        {
            public List<Parameter> parameters=new List<Parameter>();
            public List<Page> pages=new List<Page>();
            public List<Channel> channels=new List<Channel>();
            public List<Gate> meshes=new List<Gate>(),links=new List<Gate>(),shapes=new List<Gate>();
            public List<Local> transforms=new List<Local>();
            public List<Clip> clips=new List<Clip>();
            public List<Layer> layers=new List<Layer>();
            public List<Face> faces=new List<Face>();
            public int[] active;
            public float height;
        }
        [Serializable] class Parameter { public string name; public int type; public float initial; public bool network,saved,expression; }
        [Serializable] class Defaults { public Parameter[] parameters; }
        [Serializable] class Page { public List<Control> items=new List<Control>(); }
        [Serializable] class Control { public string name,kind; public int param,page=-1,icon=-1; public float value; public int[] axes; }
        [Serializable] class Channel { public string kind; public int target,slot; public float initial; }
        [Serializable] class Gate { public int node,channel,bone=-1; }
        [Serializable] class Local { public int node; public float[] parent,position,rotation,angles,scale; }
        [Serializable] class Curve { public int channel; public float[] keys; }
        [Serializable] class Clip {
            public float length; public bool loop,normalize;
            public List<Curve> curves=new List<Curve>();
            public List<Branch> children=new List<Branch>();
            public int kind=-1,x=-1,y=-1;
        }
        [Serializable] class Branch { public int clip,param; public float at,x,y,speed,offset; }
        [Serializable] class Condition { public int param,mode; public float value; }
        [Serializable] class Route {
            public int to; public Condition[] conditions;
            public bool exit,self,fixedTime; public float after,fade,offset;
        }
        [Serializable] class Driver {
            public string kind; public int param,source; public bool local,convert;
            public float value,min,max,chance,srcMin,srcMax,dstMin,dstMax;
        }
        [Serializable] class State {
            public string name; public int clip,time,speedParam,entry; public float speed,offset; public bool defaults;
            public List<Route> next=new List<Route>();
            public List<Driver> drivers=new List<Driver>();
        }
        [Serializable] class Entry { public int start; public List<Route> routes=new List<Route>(); }
        [Serializable] class Layer {
            public string name; public float weight; public bool additive;
            public List<State> states=new List<State>();
            public List<Route> any=new List<Route>();
            public List<Entry> entries=new List<Entry>();
        }
        [Serializable] class Face { public int channel,viseme=-1; public bool blink; }

        readonly Graph fx=new Graph();
        readonly Dictionary<string,int> paramsByName=new Dictionary<string,int>(StringComparer.Ordinal);
        readonly Dictionary<object,int> menuIndex=new Dictionary<object,int>();
        readonly Dictionary<Motion,int> motionIndex=new Dictionary<Motion,int>();
        readonly Dictionary<Renderer,int> meshIndex=new Dictionary<Renderer,int>();
        readonly Dictionary<Component,int> enableIndex=new Dictionary<Component,int>();
        readonly Dictionary<Transform,int> localIndex=new Dictionary<Transform,int>();
        readonly Dictionary<(string,int,int),int> channelIndex=new Dictionary<(string,int,int),int>();
        readonly HashSet<Transform> switchable=new HashSet<Transform>();
        readonly HashSet<Component> enabledByFx=new HashSet<Component>();
        readonly List<Material> swaps=new List<Material>();
        readonly Dictionary<AnimationClip,AnimationClip> overrides=new Dictionary<AnimationClip,AnimationClip>();
        readonly Dictionary<string,int> unsupported=new Dictionary<string,int>();
        AnimatorController controller;
        Component descriptor;
        int keyCount;
        static object ReadField(object value,string key)
        {
            if(value==null || value is Object o && !o)return null;
            var type=value.GetType();
            return type.GetField(key)?.GetValue(value) ?? type.GetProperty(key)?.GetValue(value);
        }
        static string NameOf(object value,string key="name")=>ReadField(value,key)?.ToString()??"";
        static IEnumerable<object> Many(object value,string key)=>(ReadField(value,key) as IEnumerable)?.Cast<object>()??Enumerable.Empty<object>();
        static float Number(object value,string key,float fallback=0)=>Convert.ToSingle(ReadField(value,key)??fallback);
        static bool Flag(object value,string key,bool fallback=false)=>ReadField(value,key) is bool b?b:fallback;
        int Param(string name,int type=2,float initial=0)
        {
            if(string.IsNullOrEmpty(name))return -1;
            if(paramsByName.TryGetValue(name,out int id))return id;
            paramsByName[name]=id=fx.parameters.Count;
            fx.parameters.Add(new Parameter{name=name,type=type,initial=initial});
            return id;
        }
        readonly List<Texture2D> icons=new List<Texture2D>();
        int MenuIcon(object control){
            var image=ReadField(control,"icon") as Texture2D;
            if(!image || image.width<1 || image.height<1)return -1;
            int index=icons.IndexOf(image);
            if(index>=0)return index;
            if(icons.Count>=1024)throw new InvalidDataException("Too many distinct menu icons (1024 max)");
            icons.Add(image);
            return icons.Count-1;
        }
        void WriteIcons(){
            w.Write(icons.Count);
            const int dimension=64;
            foreach(var icon in icons){
                float k=(float)dimension/Mathf.Max(icon.width,icon.height);
                int width=Mathf.Max(1,Mathf.RoundToInt(k*icon.width));
                int height=Mathf.Max(1,Mathf.RoundToInt(k*icon.height));
                int left=(dimension-width)/2,top=(dimension-height)/2;
                var old=RenderTexture.active;
                bool prior=GL.sRGBWrite;
                var rt=RenderTexture.GetTemporary(width,height,0,RenderTextureFormat.ARGB32,RenderTextureReadWrite.sRGB);
                var tex=new Texture2D(width,height,TextureFormat.RGBA32,false,false);
                try{
                    GL.sRGBWrite=QualitySettings.activeColorSpace==ColorSpace.Linear;
                    Graphics.Blit(icon,rt);
                    RenderTexture.active=rt;
                    tex.ReadPixels(new Rect(0,0,width,height),0,0,false);
                    var data=tex.GetRawTextureData();
                    var square=new byte[dimension*dimension*4];
                    for(int y=0;y<height;y++)
                        Buffer.BlockCopy(data,(height-1-y)*width*4,square,((top+y)*dimension+left)*4,width*4);
                    w.Write(square);
                }finally{
                    RenderTexture.active=old; GL.sRGBWrite=prior;
                    RenderTexture.ReleaseTemporary(rt);
                    Object.DestroyImmediate(tex);
                }
            }
            report.AppendLine($"Expression icons {icons.Count} unique, {fx.pages.Sum(p=>p.items.Count(c=>c.icon>=0))} controls, 64x64 RGBA");
        }
        int Menu(object menu)
        {
            if(menu==null || menu is Object o && !o)return -1;
            if(menuIndex.TryGetValue(menu,out int id))return id;
            var page=new Page();
            menuIndex[menu]=id=fx.pages.Count;
            fx.pages.Add(page);
            if(id>=512)throw new InvalidDataException("Too many expression menus");
            foreach(var c in Many(menu,"controls")){
                string kind=NameOf(c,"type");
                int target=Param(NameOf(ReadField(c,"parameter")));
                var axes=Many(c,"subParameters").Select(a=>Param(NameOf(a))).Take(4).ToArray();
                int child=kind=="SubMenu"?Menu(ReadField(c,"subMenu")):-1;
                page.items.Add(new Control{name=NameOf(c).Trim(),icon=MenuIcon(c),
                    kind=kind,param=target,page=child,value=Number(c,"value",1),axes=axes});
            }
            return id;
        }
        static readonly HashSet<string> PlayerInputs=new HashSet<string>(StringComparer.Ordinal){
            "PZ_Panic","PZ_Sadness","PZ_Stress","PZ_Pain","PZ_Boredom","PZ_Anger","PZ_Fatigue",
            "PZ_Exhaustion","PZ_Hunger","PZ_Thirst","PZ_Wetness","PZ_Drunk","PZ_Discomfort",
            "PZ_Bleeding","PZ_Injury","PZ_Sickness","PZ_Cold","PZ_Heat","PZ_HeavyLoad"
        };
        void ControllerInputs(AnimatorController source,string layer,System.Text.StringBuilder log)
        {
            foreach(var p in source.parameters){
                bool isInt=p.type==AnimatorControllerParameterType.Int, isFloat=p.type==AnimatorControllerParameterType.Float;
                if(PlayerInputs.Contains(p.name)){
                    if(p.type==AnimatorControllerParameterType.Trigger)
                        throw new InvalidDataException(p.name+" 只支持 Bool、Int 或 Float，请修改 Animator 参数类型。");
                    int type=isInt?1:isFloat?2:0;
                    var input=fx.parameters[Param(p.name,type,0)];
                    if(input.type!=type)
                        throw new InvalidDataException(p.name+" 的 Animator 参数类型在多个控制器中不一致。");
                    log.AppendLine($"PZ local input {layer} {p.name} ({p.type}) 0 bits");
                }else Param(p.name,isInt?1:isFloat?2:0,isInt?p.defaultInt:isFloat?p.defaultFloat:p.defaultBool?1:0);
            }
        }
        void FindAnimations()
        {
            descriptor=root.GetComponents<Component>().FirstOrDefault(c=>c && c.GetType().Name=="VRCAvatarDescriptor");
            fx.height=descriptor?(new SerializedObject(descriptor).FindProperty("ViewPosition")?.vector3Value.y??1.6f):1.6f;
            var expr=ReadField(descriptor,"expressionParameters");
            var declared=Many(expr,"parameters").ToArray();
            if(declared.Length>8192)throw new InvalidDataException("Expression Parameters count exceeds 8192.");
            int bits=0,declaredBits=0;
            var unique=new HashSet<string>(StringComparer.Ordinal);
            foreach(var p in declared){
                string name=NameOf(p),type=NameOf(p,"valueType");
                if(string.IsNullOrEmpty(name))continue;
                if(!unique.Add(name))throw new InvalidDataException("Duplicate expression parameter "+name);
                if(type!="Bool" && type!="Int" && type!="Float")throw new InvalidDataException("Unexpected parameter type "+type);
                if(Flag(p,"networkSynced",true))declaredBits+=type=="Bool"?1:8;
                if(PlayerInputs.Contains(name)){
                    report.AppendLine($"{name} 是本地游戏输入，忽略同名 Expression Parameters 条目。请只在 Animator 声明。");
                    continue;
                }
                var param=fx.parameters[Param(name,type=="Bool"?0:type=="Int"?1:2,Number(p,"defaultValue"))];
                param.expression=true;
                param.saved=Flag(p,"saved");
                param.network=Flag(p,"networkSynced",true);
                if(param.network)bits+=param.type==0?1:8;
            }
            int sdkBits=expr?.GetType().GetMethod("CalcTotalCost",Type.EmptyTypes)?.Invoke(expr,null) is int cost?cost:declaredBits;
            if(declaredBits>256 || sdkBits>256)throw new InvalidDataException($"同步参数超限 {Math.Max(declaredBits,sdkBits)}/256 bits，已拒绝导出。");
            report.AppendLine($"VRC sync {bits}/256 bits   SDK {sdkBits}/256   entries {declared.Length}/8192");
            if(!string.IsNullOrWhiteSpace(defaultOverrides)){
                var overrides=JsonUtility.FromJson<Defaults>(defaultOverrides);
                foreach(var entry in overrides.parameters){
                    if(!paramsByName.TryGetValue(entry.name,out int i))throw new InvalidDataException("Unknown parameter "+entry.name);
                    var p=fx.parameters[i];
                    report.AppendLine($"Batch default {p.name} {p.initial} -> {entry.initial}");
                    p.initial=entry.initial;
                }
            }
            var fxLayer=Many(descriptor,"baseAnimationLayers").FirstOrDefault(l=>NameOf(l,"type")=="FX");
            var runtime=ReadField(fxLayer,"animatorController") as RuntimeAnimatorController;
            if(!runtime)runtime=animator.runtimeAnimatorController;
            if(runtime is AnimatorOverrideController over){
                var pairs=new List<KeyValuePair<AnimationClip,AnimationClip>>();
                over.GetOverrides(pairs);
                foreach(var pair in pairs)if(pair.Value)overrides[pair.Key]=pair.Value;
                runtime=over.runtimeAnimatorController;
            }
            controller=runtime as AnimatorController;
            if(controller){
                ControllerInputs(controller,"FX",report);
                foreach(var source in controller.animationClips.Distinct()){
                    if(!source)continue;
                    var clip=overrides.TryGetValue(source,out var other)?other:source;
                    foreach(var b in AnimationUtility.GetCurveBindings(clip)){
                        if(b.propertyName=="m_IsActive" && Bound(b) is GameObject go)switchable.Add(go.transform);
                        if(b.propertyName=="m_Enabled" && Bound(b) is Component c)enabledByFx.Add(c);
                    }
                }
            }
            Menu(ReadField(descriptor,"expressionsMenu"));
        }
        Object Bound(EditorCurveBinding b)
        {
            var t=string.IsNullOrEmpty(b.path)?root:root.Find(b.path);
            if(!t)return null;
            return b.type==typeof(GameObject)?(Object)t.gameObject:t.GetComponent(b.type);
        }
        bool Available(Transform t)
        {
            for(;t && t!=root;t=t.parent)
                if(t.CompareTag("EditorOnly") || !t.gameObject.activeSelf && !switchable.Contains(t))return false;
            return t==root;
        }
        bool CanEnable(Component c,bool current)=>current||enabledByFx.Contains(c);
        int ChannelFor(string kind,int target,int slot,float initial)
        {
            var key=(kind,target,slot);
            if(channelIndex.TryGetValue(key,out int i))return i;
            channelIndex[key]=i=fx.channels.Count;
            fx.channels.Add(new Channel{kind=kind,target=target,slot=slot,initial=initial});
            return i;
        }
        Gate EnableGate(Behaviour behaviour,int bone=-1)
        {
            if(!enableIndex.TryGetValue(behaviour,out int i))
                enableIndex.Add(behaviour,i=ChannelFor("enabled",enableIndex.Count,0,behaviour.enabled?1:0));
            return new Gate{node=Id(behaviour.transform),channel=i,bone=bone};
        }
        void SpringGate(Behaviour c,int bone)=>fx.links.Add(EnableGate(c,bone));
        void ColliderGate(Behaviour c)=>fx.shapes.Add(EnableGate(c));
        static float[] XYZ(Vector3 p)=>new[]{p.x,p.y,p.z};
        static float[] XYZW(Quaternion q)=>new[]{q.x,q.y,q.z,q.w};
        static float[] Columns(Matrix4x4 m)=>Enumerable.Range(0,16).Select(i=>m[i]).ToArray();
        static readonly string[] materialSlots={"_Color.r","_Color.g","_Color.b","_Color.a",
            "_MainTexHSVG.x","_MainTexHSVG.y","_MainTexHSVG.z","_MainTexHSVG.w",
            "_LightMinLimit","_LightMaxLimit","_Cutoff","_EmissionColor.r","_EmissionColor.g","_EmissionColor.b","_EmissionColor.a",
            "_MainTex_ST.x","_MainTex_ST.y","_MainTex_ST.z","_MainTex_ST.w"};
        int BindChannel(EditorCurveBinding b)
        {
            var obj=Bound(b);
            if(!obj)return -1;
            string key=b.propertyName;
            if(obj is Component component && EffectBinding(component,key,out int effect))return effect;
            if(obj==animator && paramsByName.TryGetValue(key,out int param))return ChannelFor("parameter",param,0,fx.parameters[param].initial);
            if(obj is GameObject go && key=="m_IsActive" && ids.TryGetValue(go.transform,out int node))
                return ChannelFor("active",node,0,go.activeSelf?1:0);
            if(obj is Component c && key=="m_Enabled" && enableIndex.TryGetValue(c,out int en))return en;
            if(obj is Renderer r && meshIndex.TryGetValue(r,out int i)){
                if(r is SkinnedMeshRenderer sk && key.StartsWith("blendShape.")){
                    int slot=sk.sharedMesh.GetBlendShapeIndex(key.Substring(11));
                    if(slot>=0)return ChannelFor("morph",i,slot,sk.GetBlendShapeWeight(slot));
                }
                if(key.StartsWith("material.")){
                    string prop=key.Substring(9).Replace("_BaseColor.","_Color.");
                    int slot=Array.IndexOf(materialSlots,prop);
                    if(slot>=0){
                        AnimationUtility.GetFloatValue(root.gameObject,b,out float v);
                        return ChannelFor("material",i,slot,v);
                    }
                }
                if(key.StartsWith("m_Materials.Array.data[") && int.TryParse(key.Split('[',']')[1],out int mat) &&
                    mat>=0 && mat<r.sharedMaterials.Length)return ChannelFor("swap",i,mat,-1);
            }
            if(obj is Transform t && t!=root && ids.TryGetValue(t,out int id) && !body.ContainsKey(t)){
                int axis="xyzw".IndexOf(key.Last());
                if(axis<0)return -1;
                int start=key.StartsWith("m_LocalPosition.")?0:key.StartsWith("m_LocalRotation.")?3:
                    key.StartsWith("localEulerAngles")?7:key.StartsWith("m_LocalScale.")?10:-1;
                if(start<0 || axis==3 && start!=3 || Mathf.Abs(t.localScale.sqrMagnitude)<1e-12f)return -1;
                if(!localIndex.TryGetValue(t,out int local)){
                    localIndex.Add(t,local=fx.transforms.Count);
                    fx.transforms.Add(new Local{node=id,parent=Columns(toModel*t.parent.localToWorldMatrix),position=XYZ(t.localPosition),
                        rotation=XYZW(t.localRotation),angles=XYZ(t.localEulerAngles),scale=XYZ(t.localScale)});
                }
                AnimationUtility.GetFloatValue(root.gameObject,b,out float v);
                return ChannelFor("transform",local,start+axis,v);
            }
            return -1;
        }
        void Skip(EditorCurveBinding b)
        {
            string kind=b.type.Name+"."+b.propertyName.Split('.')[0];
            unsupported[kind]=(unsupported.TryGetValue(kind,out var count)?count:0)+1;
        }
        float[] Sample(AnimationCurve curve)
        {
            var keys=curve.keys;
            var points=new List<float>();
            void Add(float time,float value){
                if(!float.IsFinite(time) || !float.IsFinite(value) || Mathf.Abs(value)>=1000000 || Mathf.Abs(time)>=1000000)
                    throw new ArithmeticException($"invalid FX sample ({time}, {value})");
                if(++keyCount>1000000)throw new InvalidDataException("FX key count exceeds 1000000");
                points.Add(time);points.Add(value);
            }
            Add(keys[0].time,keys[0].value);
            for(int i=1;i<keys.Length;i++){
                var a=keys[i-1];var b=keys[i];
                if(float.IsInfinity(a.outTangent) || float.IsInfinity(b.inTangent))Add(b.time,a.value);
                else if(a.value!=b.value || a.outTangent!=0 || b.inTangent!=0){
                    int steps=Mathf.Clamp(Mathf.CeilToInt((b.time-a.time)*60),2,300);
                    for(int k=1;k<steps;k++){
                        float t=Mathf.Lerp(a.time,b.time,(float)k/steps);
                        Add(t,curve.Evaluate(t));
                    }
                }
                Add(b.time,b.value);
            }
            return points.ToArray();
        }
        readonly Dictionary<int,int> visibilityTracks=new Dictionary<int,int>();
        bool ConvertVisibility(Clip output,int channel,AnimationCurve curve)
        {
            var c=fx.channels[channel];
            if(c.kind!="transform" || c.slot<10 || !curve.keys.Any(k=>float.IsNaN(k.value)))return false;
            if(!visibilityTracks.TryGetValue(channel,out int mask)){
                int bone=fx.transforms[c.target].node;
                visibilityTracks.Add(channel,mask=ChannelFor("masked",bone,c.slot-10,0));
            }
            var keys=curve.keys;
            var samples=new List<float>();
            for(int i=0;i<keys.Length;i++){
                if(!float.IsFinite(keys[i].time))throw new InvalidDataException("Invalid visibility key time");
                if(i!=0){
                    samples.Add(keys[i].time);samples.Add(float.IsNaN(keys[i-1].value)?1:0);
                }
                samples.Add(keys[i].time);samples.Add(float.IsNaN(keys[i].value)?1:0);
            }
            keyCount+=samples.Count/2;
            output.curves.Add(new Curve{channel=mask,keys=samples.ToArray()});
            return true;
        }
        int MotionId(Motion motion)
        {
            if(!motion)return -1;
            if(motionIndex.TryGetValue(motion,out int id))return id;
            motionIndex[motion]=id=fx.clips.Count;
            var output=new Clip();
            fx.clips.Add(output);
            if(motion is BlendTree tree){
                output.kind=(int)tree.blendType;
                output.x=Param(tree.blendParameter);output.y=Param(tree.blendParameterY);
                output.normalize=new SerializedObject(tree).FindProperty("m_NormalizedBlendValues")?.boolValue??false;
                foreach(var child in tree.children){
                    int k=MotionId(child.motion);
                    if(k<0)continue;
                    output.children.Add(new Branch{clip=k,param=Param(child.directBlendParameter),at=child.threshold,
                        x=child.position.x,y=child.position.y,speed=child.timeScale,offset=child.cycleOffset});
                    output.length=Mathf.Max(output.length,fx.clips[k].length);
                }
            }else if(motion is AnimationClip source){
                var clip=overrides.TryGetValue(source,out var replacement)?replacement:source;
                output.loop=clip.isLooping;
                output.length=clip.length;
                if(bodyProgram){BodyClip(id,output,clip);return id;}
                foreach(var b in AnimationUtility.GetCurveBindings(clip)){
                    int channel=BindChannel(b);
                    if(channel<0){Skip(b);continue;}
                    var curve=AnimationUtility.GetEditorCurve(clip,b);
                    if(curve==null || curve.length==0)continue;
                    if(ConvertVisibility(output,channel,curve))continue;
                    int before=keyCount;
                    try{
                        output.curves.Add(new Curve{channel=channel,keys=Sample(curve)});
                    }catch(ArithmeticException e){
                        keyCount=before;
                        Skip(b);
                        report.AppendLine($"FX invalid sample skipped {clip.name} {b.path} {b.propertyName}: {e.Message}");
                    }
                }
                foreach(var b in AnimationUtility.GetObjectReferenceCurveBindings(clip)){
                    int channel=BindChannel(b);
                    if(channel<0){Skip(b);continue;}
                    var values=new List<float>();
                    foreach(var point in AnimationUtility.GetObjectReferenceCurve(clip,b)){
                        int index=-2;
                        if(fx.channels[channel].kind=="sound"){
                            index=point.value is AudioClip audio?SoundId(audio):-1;
                        }else if(point.value is Material mat){
                            index=swaps.IndexOf(mat);
                            if(index<0){index=swaps.Count;swaps.Add(mat);}
                        }
                        values.Add(point.time);values.Add(index);
                    }
                    if(values.Count>0)output.curves.Add(new Curve{channel=channel,keys=values.ToArray()});
                }
            }
            return id;
        }
        void CompileLayer(AnimatorControllerLayer source,int index)
        {
            var layer=new Layer{name=source.name,weight=index==0?1:source.defaultWeight,
                additive=source.blendingMode==AnimatorLayerBlendingMode.Additive};
            var machines=new List<AnimatorStateMachine>();
            var states=new List<AnimatorState>();
            var entries=new List<int>();
            void Walk(AnimatorStateMachine sm){
                if(!sm || machines.Contains(sm))return;
                int e=machines.Count;
                machines.Add(sm);
                foreach(var c in sm.states)if(c.state){states.Add(c.state);entries.Add(e);}
                foreach(var c in sm.stateMachines)Walk(c.stateMachine);
            }
            Walk(source.stateMachine);
            if(states.Count==0)return;
            Route RouteFor(AnimatorTransitionBase tr,int owner){
                int to=tr.isExit?-2-owner:tr.destinationState?states.IndexOf(tr.destinationState):
                    tr.destinationStateMachine?-2-machines.IndexOf(tr.destinationStateMachine):-1;
                var r=new Route{to=to,conditions=tr.conditions.Select(c=>new Condition{
                    param=Param(c.parameter),mode=(int)c.mode,value=c.threshold}).ToArray()};
                if(tr is AnimatorStateTransition t){
                    r.exit=t.hasExitTime;r.after=t.exitTime;r.fade=t.duration;r.offset=t.offset;
                    r.fixedTime=t.hasFixedDuration;r.self=t.canTransitionToSelf;
                }
                return r;
            }
            void Routes(List<Route> routes,IEnumerable<AnimatorTransitionBase> sourceRoutes,int owner){
                bool solo=sourceRoutes.Any(t=>t && t.solo && !t.mute);
                foreach(var t in sourceRoutes)if(t && !t.mute && (!solo || t.solo)){
                    var r=RouteFor(t,owner);
                    if(r.to!=-1 && r.conditions.All(c=>c.param>=0))routes.Add(r);
                }
            }
            for(int i=0;i<machines.Count;i++){
                var m=machines[i];
                var e=new Entry{start=Mathf.Max(0,states.IndexOf(m.defaultState))};
                Routes(e.routes,m.entryTransitions,i);
                layer.entries.Add(e);
                Routes(layer.any,m.anyStateTransitions,i);
            }
            for(int i=0;i<states.Count;i++){
                var s=states[i];
                var state=new State{name=s.name,entry=entries[i],clip=MotionId(s.motion),speed=s.speed,
                    offset=s.cycleOffset,defaults=s.writeDefaultValues,time=s.timeParameterActive?Param(s.timeParameter):-1,
                    speedParam=s.speedParameterActive?Param(s.speedParameter):-1};
                Routes(state.next,s.transitions,entries[i]);
                foreach(var b in s.behaviours){
                    if(!b || !b.GetType().Name.EndsWith("ParameterDriver",StringComparison.Ordinal))continue;
                    foreach(var v in Many(b,"parameters")){
                        int param=Param(NameOf(v));
                        if(param<0)continue;
                        var d=new Driver{kind=NameOf(v,"type"),local=Flag(b,"localOnly"),param=param,source=-1};
                        if(d.kind=="Copy"){
                            d.source=Param(NameOf(v,"source"));d.convert=Flag(v,"convertRange");
                            if(d.convert){
                                d.srcMin=Number(v,"sourceMin");d.srcMax=Number(v,"sourceMax",1);
                                d.dstMin=Number(v,"destMin");d.dstMax=Number(v,"destMax",1);
                            }
                        }else if(d.kind=="Random"){
                            d.min=Number(v,"valueMin");d.max=Number(v,"valueMax",1);d.chance=Number(v,"chance",.5f);
                        }else d.value=Number(v,"value");
                        state.drivers.Add(d);
                    }
                }
                layer.states.Add(state);
            }
            fx.layers.Add(layer);
        }
        void CompileAnimations(List<Renderer> renderers)
        {
            foreach(var r in renderers){
                int i=meshIndex.Count;
                meshIndex.Add(r,i);
                int channel=ChannelFor("enabled",enableIndex.Count,0,r.enabled?1:0);
                enableIndex.Add(r,channel);
                fx.meshes.Add(new Gate{node=Id(r.transform),channel=channel});
            }
            if(controller){
                var layers=controller.layers;
                for(int i=0;i<layers.Length;i++)CompileLayer(layers[i],i);
            }
            // A finite scale key on the same binding clears the vertex mask, even with Write Defaults off.
            if(visibilityTracks.Count>0)foreach(var clip in fx.clips){
                foreach(var curve in clip.curves.ToArray())if(visibilityTracks.TryGetValue(curve.channel,out int id)){
                    clip.curves.Add(new Curve{channel=id,keys=new float[]{0,0}});
                    keyCount++;
                }
            }
            fx.active=nodes.Select(t=>t==root || t.gameObject.activeSelf?1:0).ToArray();
            if(ReadField(descriptor,"VisemeSkinnedMesh") is SkinnedMeshRenderer mouth && meshIndex.TryGetValue(mouth,out int m)){
                int v=0;
                foreach(var item in Many(descriptor,"VisemeBlendShapes")){
                    int index=string.IsNullOrEmpty(item as string)?-1:mouth.sharedMesh.GetBlendShapeIndex((string)item);
                    if(index>=0)fx.faces.Add(new Face{channel=ChannelFor("morph",m,index,mouth.GetBlendShapeWeight(index)),viseme=v});
                    v++;
                }
            }
            var eyes=ReadField(descriptor,"customEyeLookSettings");
            if(Flag(descriptor,"enableEyeLook") && ReadField(eyes,"eyelidsSkinnedMesh") is SkinnedMeshRenderer eyelids &&
               meshIndex.TryGetValue(eyelids,out int e) && Many(eyes,"eyelidsBlendshapes").FirstOrDefault() is int blink &&
               blink>=0 && blink<eyelids.sharedMesh.blendShapeCount)
                fx.faces.Add(new Face{channel=ChannelFor("morph",e,blink,eyelids.GetBlendShapeWeight(blink)),blink=true});
            report.AppendLine($"FX  parameters={fx.parameters.Count} expression={fx.parameters.Count(p=>p.expression)} synced={fx.parameters.Count(p=>p.network)} saved={fx.parameters.Count(p=>p.saved)}");
            report.AppendLine($"FX  menus={fx.pages.Count} items={fx.pages.Sum(p=>p.items.Count)} layers={fx.layers.Count} states={fx.layers.Sum(l=>l.states.Count)} motions={fx.clips.Count} curves={fx.clips.Sum(c=>c.curves.Count)} keys={keyCount}");
            foreach(var group in fx.channels.GroupBy(c=>c.kind))report.AppendLine($"FX channels {group.Key} {group.Count()}");
            foreach(var ignored in unsupported.OrderByDescending(k=>k.Value).Take(25))report.AppendLine($"FX skipped {ignored.Key} {ignored.Value}");
        }

        readonly MemoryStream morphs=new MemoryStream();
        int frames,deltaCount;
        void BakeShapes(SkinnedMeshRenderer sk,Mesh mesh,int meshId)
        {
            var affected=fx.channels.Select((c,i)=>(c,i)).Where(x=>x.c.kind=="morph" && x.c.target==meshId).ToArray();
            if(affected.Length==0){sk.BakeMesh(mesh,false);return;}
            var source=sk.sharedMesh;
            var scratch=new Mesh();
            try{
                foreach(var a in affected)sk.SetBlendShapeWeight(a.c.slot,0);
                sk.BakeMesh(mesh,false);
                var origin=mesh.vertices;var normals=mesh.normals;
                var m=MeshFrame(sk);
                var nm=m.inverse.transpose;
                using(var writer=new BinaryWriter(morphs,Encoding.UTF8,true)){
                    foreach(var a in affected){
                        int shape=a.c.slot;
                        for(int k=0;k<source.GetBlendShapeFrameCount(shape);k++){
                            float weight=source.GetBlendShapeFrameWeight(shape,k);
                            if(Mathf.Abs(weight)<1e-5f)continue;
                            sk.SetBlendShapeWeight(shape,weight);
                            sk.BakeMesh(scratch,false);
                            var pos=scratch.vertices;var n=scratch.normals;
                            frames++;writer.Write(a.i);writer.Write(weight);
                            long length=morphs.Position;
                            int count=0;writer.Write(0);
                            for(int j=0;j<origin.Length;j++){
                                var dp=m.MultiplyVector(pos[j]-origin[j]);
                                var dn=j<n.Length && j<normals.Length?nm.MultiplyVector(n[j]).normalized-nm.MultiplyVector(normals[j]).normalized:Vector3.zero;
                                if(dp.sqrMagnitude<1e-15f && dn.sqrMagnitude<1e-10f)continue;
                                writer.Write(j);
                                writer.Write(dp.x);writer.Write(dp.y);writer.Write(dp.z);
                                writer.Write(dn.x);writer.Write(dn.y);writer.Write(dn.z);
                                if(++deltaCount>4000000)throw new InvalidDataException("Too many morph deltas");
                                count++;
                            }
                            long end=morphs.Position;
                            morphs.Position=length;writer.Write(count);morphs.Position=end;
                            sk.SetBlendShapeWeight(shape,0);
                        }
                    }
                }
            }finally{
                foreach(var a in affected)sk.SetBlendShapeWeight(a.c.slot,a.c.initial);
                Object.DestroyImmediate(scratch);
            }
        }

        void WriteAnimations()
        {
            string json=JsonUtility.ToJson(fx);
            int size=Encoding.UTF8.GetByteCount(json);
            if(size>16*1024*1024 || frames>8192 || keyCount>1000000 || fx.channels.Count>32768 || fx.parameters.Count>16384 ||
               fx.clips.Count>8192 || fx.layers.Count>512 || swaps.Count>1024)
                throw new InvalidDataException("FX data exceeds player limit");
            Text(json);
            w.Write(frames);
            w.Write(morphs.GetBuffer(),0,(int)morphs.Length);
            report.AppendLine($"FX metadata {size} bytes, morph frames {frames}, vertex deltas {deltaCount}");
        }
    }
}
