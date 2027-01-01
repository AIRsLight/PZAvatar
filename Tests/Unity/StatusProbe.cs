using System;
using System.Linq;
using System.Reflection;
using UnityEditor;
using UnityEditor.Animations;
using UnityEditor.SceneManagement;
using UnityEngine;
using Object = UnityEngine.Object;

// Batch-only fixture. Add test layers to a scene clone, leaving the source controller and expressions intact.
public static class StatusProbe
{
    public static void Run()
    {
        string Get(string key)=>Environment.GetEnvironmentVariable("PZA_"+key);
        var scene=EditorSceneManager.OpenScene(Get("SCENE"));
        var go=Object.Instantiate(scene.GetRootGameObjects().Single(o=>o.name==Get("NAME")));
        go.SetActive(true);
        try
        {
            var descriptor=go.GetComponents<Component>().Single(o=>o && o.GetType().Name=="VRCAvatarDescriptor");
            var field=descriptor.GetType().GetField("baseAnimationLayers");
            var layers=(Array)field.GetValue(descriptor);
            var face=go.GetComponentsInChildren<SkinnedMeshRenderer>(true)
                .Where(r=>r.enabled && r.gameObject.activeInHierarchy && r.sharedMesh && r.sharedMesh.blendShapeCount>=3)
                .OrderByDescending(r=>r.sharedMesh.blendShapeCount).First();
            var path=AnimationUtility.CalculateTransformPath(face.transform,go.transform);
            var mesh=face.sharedMesh;
            var ac=new AnimatorController{name="Status Test"};
            // MA can intentionally replace all FX layers. Edit the effective controller in that case.
            var replace=go.GetComponentsInChildren<MonoBehaviour>(true).FirstOrDefault(o=>o &&
                o.GetType().Name=="ModularAvatarMergeAnimator" &&
                o.GetType().GetField("layerType")?.GetValue(o)?.ToString()=="FX" &&
                o.GetType().GetField("mergeAnimatorMode")?.GetValue(o)?.ToString()=="Replace");
            object owner=replace;
            int slot=-1;
            if(!replace){
                for(int i=0;i<layers.Length;i++){
                    var layer=layers.GetValue(i);
                    if(layer.GetType().GetField("type").GetValue(layer).ToString()!="FX")continue;
                    slot=i;owner=layer;break;
                }
            }
            if(owner==null)throw new InvalidOperationException("Missing FX layer");
            var fieldController=owner.GetType().GetField(replace?"animator":"animatorController");
            if(fieldController.GetValue(owner) is AnimatorController original){
                ac.parameters=original.parameters;
                ac.layers=original.layers;
            }
            fieldController.SetValue(owner,ac);
            if(!replace){
                owner.GetType().GetField("isDefault").SetValue(owner,false);
                layers.SetValue(owner,slot);
                field.SetValue(descriptor,layers);
                descriptor.GetType().GetField("customizeAnimationLayers").SetValue(descriptor,true);
            }
            Debug.Log("[StatusProbe] FX via "+(replace?"MA Replace "+replace.name:"descriptor"));
            AnimationClip Shape(int index,float value)
            {
                var clip=new AnimationClip{name="Status "+index+" "+value};
                var key=EditorCurveBinding.FloatCurve(path,typeof(SkinnedMeshRenderer),"blendShape."+mesh.GetBlendShapeName(index));
                AnimationUtility.SetEditorCurve(clip,key,AnimationCurve.Constant(0,1,value));
                return clip;
            }
            AnimatorStateMachine Add(string key,AnimatorControllerParameterType type)
            {
                ac.AddParameter(key,type);
                ac.AddLayer("Status "+key);
                var all=ac.layers;
                var layer=all.Last();
                layer.defaultWeight=1;
                layer.syncedLayerIndex=-1;
                ac.layers=all;
                return layer.stateMachine;
            }
            void Link(AnimatorState from,AnimatorState to,AnimatorConditionMode mode,int level,string name)
            {
                var t=from.AddTransition(to);
                t.hasExitTime=false;t.duration=0;
                t.AddCondition(mode,level,name);
            }
            var panic=Add("PZ_Panic",AnimatorControllerParameterType.Float);
            var tree=new BlendTree{name="Status Panic",blendType=BlendTreeType.Simple1D,
                blendParameter="PZ_Panic",useAutomaticThresholds=false};
            tree.AddChild(Shape(0,0),0);
            tree.AddChild(Shape(0,100),1);
            var p=panic.AddState("Panic Strength");
            p.motion=tree;panic.defaultState=p;
            var sad=Add("PZ_Sadness",AnimatorControllerParameterType.Int);
            var ok=sad.AddState("Neutral");
            ok.motion=Shape(1,0);sad.defaultState=ok;
            var unhappy=sad.AddState("Unhappy");
            unhappy.motion=Shape(1,87);
            Link(ok,unhappy,AnimatorConditionMode.Greater,1,"PZ_Sadness");
            Link(unhappy,ok,AnimatorConditionMode.Less,2,"PZ_Sadness");
            var pain=Add("PZ_Pain",AnimatorControllerParameterType.Bool);
            var off=pain.AddState("Relaxed");
            off.motion=Shape(2,0);pain.defaultState=off;
            var on=pain.AddState("Hurt");
            on.motion=Shape(2,63);
            Link(off,on,AnimatorConditionMode.If,0,"PZ_Pain");
            Link(on,off,AnimatorConditionMode.IfNot,0,"PZ_Pain");
            typeof(ZedAvatar.AvatarExport).GetMethod("Build",BindingFlags.Instance|BindingFlags.NonPublic)
                .Invoke(new ZedAvatar.AvatarExport(),new object[]{go,Get("FIXTURE")});
        }
        finally{Object.DestroyImmediate(go);}
    }
}
