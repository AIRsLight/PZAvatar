using System;
using System.IO;
using System.Linq;
using System.Text;
using System.Collections.Generic;
using UnityEditor;
using UnityEngine;
using UnityEditor.SceneManagement;
using Object = UnityEngine.Object;
using H = UnityEngine.HumanBodyBones;

namespace ZedAvatar
{
    public sealed partial class AvatarExport
    {
        const string CompressMenu="Tools/PZ Avatar/Compress exports (Deflate)";
        const string CompressPref="PZAvatar.CompressExports";
        static bool CompressExports=>EditorPrefs.GetBool(CompressPref,true);
        [MenuItem(CompressMenu)]
        static void ToggleCompression(){EditorPrefs.SetBool(CompressPref,!CompressExports);}
        [MenuItem(CompressMenu,true)]
        static bool CompressionState(){UnityEditor.Menu.SetChecked(CompressMenu,CompressExports);return true;}

        void CompressOutput(string path,byte[] modelKey=null)
        {
            if(!CompressExports)return;
            long raw=new FileInfo(path).Length;
            long stored=AvatarCompression.Compress(path,modelKey!=null,modelKey);
            report.AppendLine($"DEFLATE {(modelKey==null?"PZA":"PZAM")} {raw} -> {stored} bytes");
        }
        [MenuItem("Tools/PZ Avatar/Export selected avatar...")]
        public static void ExportSelected()
        {
            try
            {
                var selected = Selection.activeGameObject;
                if (!selected || EditorUtility.IsPersistent(selected))
                    throw new Exception("请在场景中选择 Avatar 的根对象。");
                string folder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Zomboid", "AvatarBridge");
                Directory.CreateDirectory(folder);
                string file = EditorUtility.SaveFilePanel("导出当前外观", folder, "active", "pza");
                if (string.IsNullOrEmpty(file)) return;
                new AvatarExport().Build(selected, file);
                EditorUtility.RevealInFinder(file);
            }
            catch (Exception e) { Debug.LogException(e); EditorUtility.DisplayDialog("PZ Avatar",e.Message,"OK"); }
        }

        public static void Batch()
        {
            string Get(string name) => Environment.GetEnvironmentVariable("PZA_" + name);
            var scene = EditorSceneManager.OpenScene(Get("SCENE"));
            var root = scene.GetRootGameObjects().Single(o => o.name == Get("NAME"));
            new AvatarExport { defaultOverrides=Get("DEFAULTS") }.Build(root,Get("FILE"));
            var package=Get("PACKAGE");
            if (!string.IsNullOrEmpty(package))
                AssetDatabase.ExportPackage("Assets/PZAvatarBridge",package,ExportPackageOptions.Recurse);
        }

        Transform root;
        string defaultOverrides;
        Animator animator;
        Matrix4x4 toModel;
        float unit;
        Vector3 eye;
        readonly StringBuilder report = new StringBuilder();
        readonly Dictionary<Transform,string> body = new Dictionary<Transform,string>();
        readonly Dictionary<string,Transform> byName = new Dictionary<string,Transform>(StringComparer.OrdinalIgnoreCase);
        readonly List<Transform> nodes = new List<Transform>();
        readonly Dictionary<Transform,int> ids = new Dictionary<Transform,int>();
        readonly List<Texture> textures = new List<Texture>();
        BinaryWriter w;
        int totalVertices, totalTriangles, rigidFallback;
        bool Active(Transform t)
        {
            for (; t && t != root; t=t.parent)
                if (!t.gameObject.activeSelf || t.CompareTag("EditorOnly")) return false;
            return t == root;
        }

        int Id(Transform t)
        {
            if (!t || !t.IsChildOf(root)) return -1;
            if (!ids.TryGetValue(t,out int n))
            {
                if (t!=root) Id(t.parent);
                n=nodes.Count;
                nodes.Add(t);
                ids.Add(t,n);
            }
            return n;
        }
        Vector3 Point(Vector3 world) => toModel.MultiplyPoint3x4(world);
        void V(Vector3 v) { w.Write(v.x); w.Write(v.y); w.Write(v.z); }
        void Text(string s)
        {
            var bytes = Encoding.UTF8.GetBytes(s);
            w.Write(bytes.Length);
            w.Write(bytes);
        }
        void Map(H human,string name,bool required=true)
        {
            var t=animator.GetBoneTransform(human);
            if (!t)
            {
                if (required) throw new Exception("缺少 Humanoid 骨骼 " + human);
                return;
            }
            body[t]="Bip01_"+name;
            byName[t.name]=t;
            Id(t);
        }
        void Init()
        {
            animator=root.GetComponent<Animator>();
            if (!animator || !animator.avatar || !animator.avatar.isValid || !animator.avatar.isHuman)
                throw new Exception("需要根对象上有有效的 Humanoid Animator。");
            Map(H.Hips,"Pelvis"); Map(H.Spine,"Spine"); Map(H.Chest,"Spine1",false);
            Map(H.UpperChest,"Spine1",false); Map(H.Neck,"Neck",false); Map(H.Head,"Head");
            foreach (var side in new[]{"Left","Right"})
            {
                string prefix=side[0]+"_";
                void Side(string name,string target,bool required=true) => Map((H)Enum.Parse(typeof(H),side+name),prefix+target,required);
                Side("Shoulder","Clavicle",false); Side("UpperArm","UpperArm"); Side("LowerArm","Forearm");
                Side("Hand","Hand"); Side("UpperLeg","Thigh"); Side("LowerLeg","Calf"); Side("Foot","Foot");
            }
            var desc=root.GetComponents<Component>().FirstOrDefault(c=>c && c.GetType().Name=="VRCAvatarDescriptor");
            var view=desc ? new SerializedObject(desc).FindProperty("ViewPosition") : null;
            var head=animator.GetBoneTransform(H.Head);
            Vector3 localEye=view!=null ? view.vector3Value : Vector3.zero;
            if (localEye.y<0.1f)
            {
                var left=animator.GetBoneTransform(H.LeftEye);
                var right=animator.GetBoneTransform(H.RightEye);
                localEye=left && right ? root.InverseTransformPoint((left.position+right.position)*.5f) :
                    root.InverseTransformPoint(head.position)+Vector3.up*.06f+Vector3.forward*.065f;
                report.AppendLine("未读取到 ViewPosition，采用眼骨或头骨估算。");
            }
            float scale=.88f/localEye.y;
            unit=scale/Mathf.Max(.0001f,Mathf.Abs(root.lossyScale.y));
            toModel=Matrix4x4.Scale(new Vector3(-scale,scale,-scale))*root.worldToLocalMatrix;
            eye=Point(root.TransformPoint(localEye));
            report.AppendLine($"Unity ViewPosition {localEye:F5}   PZ {eye:F5}");
            foreach(var pair in body)
                report.AppendLine($"{pair.Key.name} -> {pair.Value}  {Point(pair.Key.position):F5}");
        }

        void Run(GameObject selected,string path)
        {
            root=selected.transform;
            report.AppendLine("PZ Avatar 0.8.3 • "+selected.name);
            Init();
            FindAnimations();
            var renderers = root.GetComponentsInChildren<Renderer>(true).Where(r=>CanEnable(r,r.enabled) && Available(r.transform) && !Helper(r)
                && (r is SkinnedMeshRenderer sk && sk.sharedMesh ||
                    r is MeshRenderer && r.GetComponent<MeshFilter>() && r.GetComponent<MeshFilter>().sharedMesh)).ToList();
            if (renderers.Count==0) throw new Exception("没有可见网格。");
            foreach(var r in renderers)
            {
                Id(r.transform);
                if (r is SkinnedMeshRenderer sk)
                    foreach(var t in sk.bones) Id(t);
            }
            PhysicsData();
            CollectEffects();
            CompileAnimations(renderers);
            report.AppendLine($"骨架节点 {nodes.Count}，可切换网格 {renderers.Count}，初始可见 {renderers.Count(r=>r.enabled && Active(r.transform))}");
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            string temp=path+"."+Guid.NewGuid().ToString("N")+".tmp";
            try
            {
                using (w=new BinaryWriter(new BufferedStream(File.Create(temp),131072)))
                {
                    w.Write(effects.Count>0?0x37415A50:0x36415A50);
                    Text(root.name); V(eye); w.Write(nodes.Count);
                    foreach(var t in nodes)
                    {
                        w.Write(t==root ? -1 : ids[t.parent]);
                        Text(t.name); V(Point(t.position));
                        if(body.TryGetValue(t,out var name)) Text(name);
                        else if(byName.TryGetValue(t.name,out var mapped) && (Point(t.position)-Point(mapped.position)).magnitude < .06f)
                            Text("@"+ids[mapped]);
                        else Text("");
                    }
                    WritePhysics();
                    w.Write(renderers.Count);
                    for(int i=0;i<renderers.Count;i++) WriteMesh(renderers[i],i);
                    w.Write(swaps.Count);
                    foreach(var mat in swaps) WriteMaterial(mat);
                    w.Write(textures.Count);
                    foreach(var tex in textures) WriteTexture(tex);
                    WriteAnimations();
                    WriteIcons();
                    if(effects.Count>0)WriteEffects();
                }
                if (new FileInfo(temp).Length>384L*1024*1024 || totalVertices>2000000 || nodes.Count>8192 ||
                    totalTriangles>3000000 || textures.Count>256 || renderers.Count>1024 || springs.Count>4096 || colliders.Count>1024)
                    throw new Exception("角色超出运行端上限，请先关闭不需要的对象或简化网格。");
                CompressOutput(temp);
                BakeMotions(temp,Path.ChangeExtension(path,".pzam"));
                if(File.Exists(path)) File.Replace(temp,path,null);
                else File.Move(temp,path);
            }
            finally
            {
                if(File.Exists(temp)) File.Delete(temp);
                foreach(var image in baked.Values) if(image) Object.DestroyImmediate(image);
                foreach(var image in converted.Values) if(image) Object.DestroyImmediate(image);
            }
            report.AppendLine($"lilToon Baker 成功烘焙 {baked.Count} 个材质。");
            report.AppendLine($"顶点 {totalVertices}  三角形 {totalTriangles}  纹理 {textures.Count}  回退权重 {rigidFallback}");
            report.AppendLine("FX 读取编译后的菜单、参数、状态和动画。未移植自定义脚本、约束和完整 ShaderLab。粒子、光照、空间音效、动态材质与物理采用近似求解。");
            File.WriteAllText(path+".txt",report.ToString(),new UTF8Encoding(false));
            Debug.Log("[PZA] Saved "+path+" "+totalVertices+" verts, "+springs.Count+" links");
        }

        bool Helper(Renderer r)
        {
            if(r.sharedMaterials.Any(m=>m && m.shader && m.shader.name.StartsWith("Hatch Menu/",StringComparison.OrdinalIgnoreCase)))
            {
                report.AppendLine("跳过手势菜单 "+AnimationUtility.CalculateTransformPath(r.transform,root));
                return true;
            }
            if (r is SkinnedMeshRenderer sk && sk.bones.Length>0 && r.name!="AntiCulling") return false;
            for(var p=r.transform;p && p!=root;p=p.parent)
            {
                if (body.ContainsKey(p)) return false;
                if (p.name=="AntiCulling" || p.name.EndsWith("_Icon",StringComparison.OrdinalIgnoreCase)
                    || p.name.IndexOf("pen system",StringComparison.OrdinalIgnoreCase)>=0
                    || p.name.IndexOf("palette",StringComparison.OrdinalIgnoreCase)>=0) break;
            }
            report.AppendLine("跳过无骨架绑定的辅助网格 "+AnimationUtility.CalculateTransformPath(r.transform,root));
            return true;
        }

        // Bone matrices already include scale. Blend-shape-only renderers have no
        // skinning matrices and BakeMesh(false) leaves their vertices in local space.
        static bool Weighted(SkinnedMeshRenderer sk) =>
            sk && sk.sharedMesh.bindposeCount>0 && sk.bones.Any(t=>t);
        Matrix4x4 MeshFrame(Renderer r) => toModel*(r is SkinnedMeshRenderer sk && Weighted(sk) ?
            Matrix4x4.TRS(r.transform.position,r.transform.rotation,Vector3.one) : r.transform.localToWorldMatrix);
        void WriteMesh(Renderer r,int meshId)
        {
            var sk=r as SkinnedMeshRenderer;
            Mesh source=sk ? sk.sharedMesh : r.GetComponent<MeshFilter>().sharedMesh;
            Mesh mesh=sk ? new Mesh() : source;
            try
            {
                if (sk) BakeShapes(sk,mesh,meshId);
                var pos=mesh.vertices;
                var norm=mesh.normals;
                var uv=mesh.uv;
                var weights=sk ? source.boneWeights : null;
                int[] bones=sk ? sk.bones.Select(t=>t && ids.TryGetValue(t,out var i) ? i : -1).ToArray() : Array.Empty<int>();
                int rigid=ids[r.transform];
                if(Weighted(sk) && sk.rootBone && ids.TryGetValue(sk.rootBone,out int baseIndex)) rigid=baseIndex;
                Matrix4x4 m=MeshFrame(r), nm=m.inverse.transpose;
                if(Mathf.Abs(m.determinant)<1e-12f)report.AppendLine($"    degenerate transform {r.name}");
                if(sk && !Weighted(sk))report.AppendLine($"    rigid attachment {r.name} scale={r.transform.lossyScale:F4}");
                Text(r.name); w.Write(pos.Length);
                var bi=new int[4]; var bw=new float[4];
                for (int i=0;i<pos.Length;i++)
                {
                    V(m.MultiplyPoint3x4(pos[i]));
                    V(norm.Length>i ? nm.MultiplyVector(norm[i]).normalized : Vector3.up);
                    w.Write(uv.Length>i ? uv[i].x : 0); w.Write(uv.Length>i ? uv[i].y : 0);
                    var b=weights!=null && weights.Length>i ? weights[i] : default;
                    bi[0]=b.boneIndex0; bi[1]=b.boneIndex1; bi[2]=b.boneIndex2; bi[3]=b.boneIndex3;
                    bw[0]=b.weight0; bw[1]=b.weight1; bw[2]=b.weight2; bw[3]=b.weight3;
                    float sum=0;
                    for(int j=0;j<4;j++)
                    {
                        int idx=bi[j];
                        bi[j]=idx>=0 && idx<bones.Length ? bones[idx] : -1;
                        if(bi[j]<0 || !(bw[j]>0)) { bi[j]=rigid; bw[j]=0; }
                        sum+=bw[j];
                    }
                    if(sum<1e-6f) { bi[0]=rigid; bw[0]=sum=1; if(sk) rigidFallback++; }
                    for(int j=0;j<4;j++) w.Write(bi[j]);
                    for(int j=0;j<4;j++) w.Write(bw[j]/sum);
                }
                totalVertices+=pos.Length;
                w.Write(SortingLayer.GetLayerValueFromID(r.sortingLayerID));
                w.Write(r.sortingOrder);
                w.Write(m.determinant<0);
                w.Write(mesh.subMeshCount);
                var materials=r.sharedMaterials;
                for(int i=0;i<mesh.subMeshCount;i++)
                {
                    Material mat=materials.Length>0 ? materials[Math.Min(i,materials.Length-1)] : null;
                    WriteMaterial(mat);
                    var indices=mesh.GetTopology(i)==MeshTopology.Triangles ? mesh.GetTriangles(i) : Array.Empty<int>();
                    w.Write(indices.Length); foreach(int k in indices) w.Write(k);
                    totalTriangles+=indices.Length/3;
                }
                report.AppendLine($"Mesh  {r.name}  {pos.Length} vertices  {mesh.subMeshCount} submeshes");
            }
            finally { if(sk) Object.DestroyImmediate(mesh); }
        }

        void WriteMaterial(Material mat)
        {
                    string key=mat && mat.HasProperty("_BaseMap") ? "_BaseMap" : "_MainTex";
                    bool has=mat && mat.HasProperty(key);
                    var tex=has ? mat.GetTexture(key) : null;
                    if(tex && tex.dimension!=UnityEngine.Rendering.TextureDimension.Tex2D) tex=null;
                    var layered=IsLil(mat)?BakeLil(mat,tex):null;
                    if(layered) tex=layered;
                    w.Write(TextureId(tex));
                    var col=mat && mat.HasProperty("_BaseColor") ? mat.GetColor("_BaseColor") :
                        mat && mat.HasProperty("_Color") ? mat.GetColor("_Color") : Color.white;
                    if(layered)col=Color.white;
                    C(col);
                    var st=has ? mat.GetTextureScale(key) : Vector2.one;
                    var off=has ? mat.GetTextureOffset(key) : Vector2.zero;
                    w.Write(st.x);w.Write(st.y);w.Write(off.x);w.Write(off.y);
                    int queue=mat?Mathf.Clamp(mat.renderQueue,0,5000):2000;
                    string tag=mat?mat.GetTag("RenderType",false,""):"";
                    string shader=mat && mat.shader?mat.shader.name.ToLowerInvariant():"";
                    bool clip=mat && (mat.IsKeywordEnabled("_ALPHATEST_ON") || tag=="TransparentCutout" ||
                        shader.Contains("cutout") || Float(mat,"_AlphaClip",0)>.5f);
                    int dst=mat?Mathf.RoundToInt(Float(mat,"_DstBlend",0)):0;
                    bool transparent=mat && (mat.IsKeywordEnabled("_ALPHABLEND_ON") || mat.IsKeywordEnabled("_ALPHAPREMULTIPLY_ON") ||
                        Float(mat,"_Surface",0)>.5f || Float(mat,"_Mode",0)>=2 || dst==10 ||
                        (!clip && (tag=="Transparent" || shader.Contains("transparent") ||
                        (queue>=3000 && tag!="Opaque" && !mat.HasProperty("_DstBlend")))));
                    if(IsLil(mat)){
                        if(shader.Contains("multi") && mat.HasProperty("_TransparentMode")){
                            int setting=Mathf.RoundToInt(Float(mat,"_TransparentMode"));
                            clip=setting==1 || setting==5;
                            transparent=setting==2 || setting==3 || setting==4 || setting==6;
                        }else{
                            clip=shader.Contains("cutout");
                            transparent=!clip && (shader.Contains("transparent") || shader.Contains("refraction") ||
                                shader.Contains("gem") || shader.Contains("fur") || dst==10);
                        }
                    }
                    int mode=transparent?(dst==1?3:2):clip?1:0;
                    bool write=!mat || Float(mat,"_ZWrite",transparent?0:1)>.5f;
                    float cut=clip || transparent && IsLil(mat)?Mathf.Clamp01(Float(mat,"_Cutoff",clip?.5f:0)):-1f;
                    w.Write(cut);
                    int cull=mat && mat.HasProperty("_Cull") ? Mathf.Clamp(Mathf.RoundToInt(mat.GetFloat("_Cull")),0,2) : 0;
                    w.Write(cull);
                    var tone=mat && !layered && mat.HasProperty("_MainTexHSVG") ? mat.GetVector("_MainTexHSVG") : new Vector4(0,1,1,1);
                    w.Write(tone.x); w.Write(tone.y); w.Write(tone.z); w.Write(tone.w);
                    Toon(mat);
                    w.Write(IsLil(mat)?TextureId(MapTex(mat,"_MainColorAdjustMask")):-1);
                    w.Write(queue); w.Write((byte)mode); w.Write(write);
                    report.AppendLine($"    pass={mode} queue={queue} zwrite={write} renderType={tag}");
                    if(mat)report.AppendLine($"    {mat.name} / {mat.shader.name}   {tex?.name}   tint={col:F2}   cut={cut:F2}   cull={cull}   HSVG={tone:F2}");
        }

        void WriteTexture(Texture tex)
        {
            if(tex is Texture2D packed && converted.ContainsValue(packed))
            {
                w.Write(packed.width); w.Write(packed.height);
                w.Write(packed.GetRawTextureData());
                return;
            }
            float s=Mathf.Min(1,1024f/Mathf.Max(tex.width,tex.height));
            int x=Mathf.Max(1,Mathf.RoundToInt(tex.width*s)),y=Mathf.Max(1,Mathf.RoundToInt(tex.height*s));
            var old=RenderTexture.active;
            bool priorSRGB=GL.sRGBWrite;
            var rt=RenderTexture.GetTemporary(x,y,0,RenderTextureFormat.ARGB32,RenderTextureReadWrite.sRGB);
            var read=new Texture2D(x,y,TextureFormat.RGBA32,false,false);
            try
            {
                GL.sRGBWrite=QualitySettings.activeColorSpace==ColorSpace.Linear;
                Graphics.Blit(tex,rt);
                RenderTexture.active=rt;
                read.ReadPixels(new Rect(0,0,x,y),0,0);
                read.Apply();
                w.Write(x); w.Write(y); w.Write(read.GetRawTextureData());
            }
            finally
            {
                RenderTexture.active=old;
                GL.sRGBWrite=priorSRGB;
                RenderTexture.ReleaseTemporary(rt);
                Object.DestroyImmediate(read);
            }
        }
    }
}
