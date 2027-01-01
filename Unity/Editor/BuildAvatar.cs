using System;
using System.IO;
using System.Linq;
using System.Reflection;
using UnityEditor;
using UnityEngine;
using Object=UnityEngine.Object;

namespace ZedAvatar
{
    public sealed partial class AvatarExport
    {
        static Type FindType(string name) => AppDomain.CurrentDomain.GetAssemblies()
            .Select(a=>a.GetType(name,false)).FirstOrDefault(t=>t!=null);

        static int Modular(GameObject avatar) => avatar.GetComponentsInChildren<MonoBehaviour>(true)
            .Count(c=>c && (c.GetType().Namespace??"").StartsWith("nadena.dev.modular_avatar",StringComparison.Ordinal));
        static int Count(GameObject obj,string name) => obj.GetComponentsInChildren<Component>(true)
            .Count(c=>c && c.GetType().Name==name);

        static object RunLegacyBuild(Type processor,GameObject avatar)
        {
            const BindingFlags flags=BindingFlags.NonPublic|BindingFlags.Public|BindingFlags.Static;
            var method=processor.GetMethods(flags).FirstOrDefault(m=>m.Name=="ProcessAvatar" &&
                m.GetParameters().Length==3 && m.GetParameters()[0].ParameterType.Name=="BuildContext" &&
                m.GetParameters()[1].ParameterType.Name=="BuildPhase");
            if(method!=null)
            {
                var args=method.GetParameters();
                var type=args[0].ParameterType;
                var phase=args[1].ParameterType;
                var start=phase.GetField("Resolving",flags)?.GetValue(null);
                var end=phase.GetField("Optimizing",flags)?.GetValue(null);
                var finish=type.GetMethod("Finish",BindingFlags.NonPublic|BindingFlags.Public|BindingFlags.Instance,
                    null,Type.EmptyTypes,null);
                var ctor=type.GetConstructor(new[]{typeof(GameObject),typeof(string),typeof(bool)});
                if(start!=null && end!=null && finish!=null && ctor!=null && type.GetProperty("Successful")!=null)
                {
                    var context=ctor.Invoke(new object[]{avatar,null,true});
                    try{method.Invoke(null,new[]{context,start,end});}
                    finally{finish.Invoke(context,null);}
                    return context;
                }
            }
            throw new InvalidOperationException("无法验证当前 NDMF 的完整编译，请检查包版本及 VRChat 平台。");
        }

        void Build(GameObject original,string path)
        {
            var processor=FindType("nadena.dev.ndmf.AvatarProcessor");
            int before=Modular(original);
            if(processor==null && before>0)
                throw new InvalidOperationException("检测到 Modular Avatar 但 NDMF 未加载。请修复依赖后重试。");
            if(!original.GetComponent<Animator>())throw new InvalidOperationException("请选择 Avatar 根对象。");
            var clone=Object.Instantiate(original,original.transform.parent,false);
            try
            {
                clone.name=original.name;
                clone.SetActive(true);
                report.AppendLine("源对象 "+original.name+"   MA "+before+"   SkinnedMeshRenderer "+Count(original,"SkinnedMeshRenderer")+"   PhysBone "+Count(original,"VRCPhysBone"));
                if(processor!=null)
                {
                    var scope=FindType("nadena.dev.ndmf.OverrideTemporaryDirectoryScope");
                    var ambient=FindType("nadena.dev.ndmf.platform.AmbientPlatform");
                    var vrchat=FindType("nadena.dev.ndmf.vrchat.VRChatPlatform");
                    var platform=vrchat?.GetProperty("Instance",BindingFlags.Public|BindingFlags.Static)?.GetValue(null)
                        ?? ambient?.GetProperty("CurrentPlatform",BindingFlags.Public|BindingFlags.Static)?.GetValue(null);
                    var method=processor.GetMethods(BindingFlags.Public|BindingFlags.Static)
                        .FirstOrDefault(m=>m.Name=="ProcessAvatar" && m.GetParameters().Length==2 &&
                            m.GetParameters()[0].ParameterType==typeof(GameObject) &&
                            m.GetParameters()[1].ParameterType.Name=="INDMFPlatformProvider");
                    if(scope==null || (method!=null && platform==null))
                        throw new InvalidOperationException("当前 NDMF 不支持可验证的完整编译，请检查包版本及 VRChat 平台。");
                    using ((IDisposable)Activator.CreateInstance(scope,new object[]{null}))
                    {
                        var context=method!=null?method.Invoke(null,new object[]{clone,platform}):RunLegacyBuild(processor,clone);
                        if(context==null || !(context.GetType().GetProperty("Successful")?.GetValue(context) is bool ok) || !ok)
                            throw new InvalidOperationException("NDMF 编译失败。请在 Console 或 NDMF Error Report 查看具体错误。原角色包已保留。");
                    }
                    int remaining=Modular(clone);
                    string pathUsed=method==null?"Resolving..Optimizing":platform.GetType().Name;
                    report.AppendLine($"NDMF 完整编译成功   {pathUsed}   MA {before} -> {remaining}   SkinnedMeshRenderer {Count(clone,"SkinnedMeshRenderer")}   PhysBone {Count(clone,"VRCPhysBone")}");
                    Debug.Log("[PZA] "+report);
                    if(Count(clone,"ModularAvatarMergeArmature")!=0)
                        throw new InvalidOperationException("Modular Avatar 合骨未完成，已停止导出。");
                }
                else report.AppendLine("没有 NDMF 或 MA 组件，直接处理 Humanoid 副本。");
                report.AppendLine("Unity 色彩空间 "+QualitySettings.activeColorSpace);
                if(path.EndsWith(".pzam",StringComparison.OrdinalIgnoreCase))MotionOnly(clone,path);
                else Run(clone,path);
            }
            catch(Exception e)
            {
                Debug.LogError("[PZA] "+report+"\n"+e.GetBaseException());
                throw;
            }
            finally
            {
                if(clone)Object.DestroyImmediate(clone);
            }
        }
    }
}
