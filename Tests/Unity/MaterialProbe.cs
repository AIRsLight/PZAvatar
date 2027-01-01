using System;
using System.IO;
using System.Linq;
using System.Reflection;
using UnityEngine;
using UnityEditor;
using UnityEditor.Animations;
using UnityEditor.SceneManagement;
using Object=UnityEngine.Object;

public static class MaterialProbe
{
    public static void Run(){
        string Get(string key)=>Environment.GetEnvironmentVariable("PZA_"+key);
        var scene=EditorSceneManager.OpenScene(Get("SCENE"));
        var go=Object.Instantiate(scene.GetRootGameObjects().Single(o=>o.name==Get("NAME")));
        go.name="Material Test";go.SetActive(true);
        try{
            foreach(var r in go.GetComponentsInChildren<Renderer>(true))r.enabled=false;
            foreach(var b in go.GetComponentsInChildren<MonoBehaviour>(true))if(b && b.GetType().Name.StartsWith("VRCPhysBone"))b.enabled=false;
            var animator=go.GetComponent<Animator>();
            var host=animator.GetBoneTransform(HumanBodyBones.Chest);
            var obj=GameObject.CreatePrimitive(PrimitiveType.Cube);
            obj.name="Fixture";obj.transform.SetParent(host,false);
            obj.transform.rotation=go.transform.rotation;
            obj.transform.position=host.position;
            obj.transform.localScale=Vector3.one*.22f;
            string path=AnimationUtility.CalculateTransformPath(obj.transform,go.transform);
            var first=new Material(Shader.Find("Unlit/Color")){name="First",color=Color.red};
            var next=new Material(Shader.Find("Standard")){name="Second",color=new Color(0,1,0,.5f)};
            next.SetFloat("_Mode",2);
            next.SetFloat("_SrcBlend",5);next.SetFloat("_DstBlend",10);
            next.SetFloat("_ZWrite",0);
            next.SetOverrideTag("RenderType","Transparent");
            next.EnableKeyword("_ALPHABLEND_ON");
            next.renderQueue=3123;
            obj.GetComponent<MeshRenderer>().sharedMaterial=first;
            var clip=new AnimationClip{name="Step"};
            var matBinding=EditorCurveBinding.PPtrCurve(path,typeof(MeshRenderer),"m_Materials.Array.data[0]");
            AnimationUtility.SetObjectReferenceCurve(clip,matBinding,new[]{
                new ObjectReferenceKeyframe{time=0,value=first},new ObjectReferenceKeyframe{time=.5f,value=next},
                new ObjectReferenceKeyframe{time=1,value=first}});
            AnimationUtility.SetEditorCurve(clip,EditorCurveBinding.FloatCurve(path,typeof(MeshRenderer),"material._Color.b"),AnimationCurve.Linear(0,0,1,1));
            AnimationUtility.SetEditorCurve(clip,EditorCurveBinding.FloatCurve(path,typeof(GameObject),"m_IsActive"),new AnimationCurve(
                new Keyframe(0,1,0,float.PositiveInfinity),new Keyframe(.875f,0,0,float.PositiveInfinity),new Keyframe(1,1)));
            AnimationUtility.SetEditorCurve(clip,EditorCurveBinding.FloatCurve(path,typeof(Transform),"m_LocalPosition.x"),AnimationCurve.Linear(0,0,1,.06f));
            var ac=new AnimatorController{name="Fixture FX"};
            ac.AddParameter("Dial",AnimatorControllerParameterType.Float);
            ac.AddLayer("Base");
            var s=ac.layers[0].stateMachine.AddState("Material");
            s.timeParameterActive=true;s.timeParameter="Dial";s.motion=clip;
            var d=go.GetComponents<Component>().Single(x=>x && x.GetType().Name=="VRCAvatarDescriptor");
            var layers=(Array)d.GetType().GetField("baseAnimationLayers").GetValue(d);
            for(int i=0;i<layers.Length;i++){
                object layer=layers.GetValue(i);
                if(layer.GetType().GetField("type").GetValue(layer).ToString()!="FX")continue;
                layer.GetType().GetField("animatorController").SetValue(layer,ac);
                layers.SetValue(layer,i);
            }
            d.GetType().GetField("baseAnimationLayers").SetValue(d,layers);
            var exporter=new ZedAvatar.AvatarExport();
            typeof(ZedAvatar.AvatarExport).GetMethod("Run",BindingFlags.Instance|BindingFlags.NonPublic)
                .Invoke(exporter,new object[]{go,Get("FIXTURE")});
        }finally{Object.DestroyImmediate(go);}
    }
}
