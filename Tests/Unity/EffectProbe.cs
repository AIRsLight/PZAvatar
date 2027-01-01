using System;
using System.Linq;
using System.Reflection;
using UnityEditor;
using UnityEditor.Animations;
using UnityEditor.SceneManagement;
using UnityEngine;
using Object=UnityEngine.Object;

public static class EffectProbe {
    public static void Run(){
        string Get(string key)=>Environment.GetEnvironmentVariable("PZA_"+key);
        var scene=EditorSceneManager.OpenScene(Get("SCENE"));
        var avatar=Object.Instantiate(scene.GetRootGameObjects().Single(o=>o.name==Get("NAME")));
        avatar.SetActive(true);
        var sound=AudioClip.Create("Test Click",11025,1,22050,false);
        try{
            var target=new GameObject("EffectTest");
            target.transform.SetParent(avatar.transform,false);
            target.transform.localPosition=new Vector3(.25f,1.22f,.28f);
            var light=target.AddComponent<Light>();
            light.type=LightType.Point;light.intensity=2;light.range=2;light.color=new Color(1,.08f,.01f);
            var audio=target.AddComponent<AudioSource>();
            float[] click=new float[11025];
            for(int i=0;i<96;i++)click[i]=.5f*(1-i/96f)*(i%2==0?1:-1);
            sound.SetData(click,0);
            audio.playOnAwake=true;audio.loop=true;audio.clip=sound;
            var ps=target.AddComponent<ParticleSystem>();
            ps.Stop(true,ParticleSystemStopBehavior.StopEmittingAndClear);
            var main=ps.main;
            main.startSize=.055f;main.startSpeed=.35f;main.startLifetime=1;main.loop=true;
            main.startColor=new Color(0,.85f,1,1);
            main.simulationSpace=ParticleSystemSimulationSpace.World;
            var emission=ps.emission;
            emission.enabled=true;emission.rateOverTime=28;
            emission.SetBursts(new[]{new ParticleSystem.Burst(0, (short)8)});
            var shape=ps.shape;shape.shapeType=ParticleSystemShapeType.Sphere;shape.radius=.13f;
            ps.GetComponent<ParticleSystemRenderer>().sharedMaterial=null;
            var descriptor=avatar.GetComponents<Component>().Single(o=>o && o.GetType().Name=="VRCAvatarDescriptor");
            var field=descriptor.GetType().GetField("baseAnimationLayers");
            var layers=(Array)field.GetValue(descriptor);
            var ac=new AnimatorController{name="Effect Test"};
            var replace=avatar.GetComponentsInChildren<MonoBehaviour>(true).FirstOrDefault(o=>o &&
                o.GetType().Name=="ModularAvatarMergeAnimator" &&
                o.GetType().GetField("layerType")?.GetValue(o)?.ToString()=="FX" &&
                o.GetType().GetField("mergeAnimatorMode")?.GetValue(o)?.ToString()=="Replace");
            object owner=replace;
            int index=-1;
            if(!replace)for(int i=0;i<layers.Length;i++){
                var layer=layers.GetValue(i);
                if(layer.GetType().GetField("type").GetValue(layer).ToString()=="FX"){owner=layer;index=i;break;}
            }
            var control=owner.GetType().GetField(replace?"animator":"animatorController");
            if(control.GetValue(owner) is AnimatorController old){ac.parameters=old.parameters;ac.layers=old.layers;}
            control.SetValue(owner,ac);
            if(!replace){
                owner.GetType().GetField("isDefault").SetValue(owner,false);
                layers.SetValue(owner,index);field.SetValue(descriptor,layers);
                descriptor.GetType().GetField("customizeAnimationLayers").SetValue(descriptor,true);
            }
            ac.AddLayer("TestLamp");
            var all=ac.layers;
            var last=all[all.Length-1];last.defaultWeight=1;all[all.Length-1]=last;ac.layers=all;
            var state=last.stateMachine.AddState("TestEmission");last.stateMachine.defaultState=state;
            var clip=new AnimationClip{name="TestIntensity"};
            void Curve(Type type,string prop,float value){
                AnimationUtility.SetEditorCurve(clip,EditorCurveBinding.FloatCurve("EffectTest",type,prop),AnimationCurve.Constant(0,1,value));
            }
            Curve(typeof(Light),"m_Intensity",3);
            Curve(typeof(AudioSource),"m_Volume",.65f);
            Curve(typeof(ParticleSystem),"EmissionModule.rateOverTime.scalar",24);
            state.motion=clip;
            var exporter=typeof(ZedAvatar.AvatarExport);
            exporter.GetMethod("Build",BindingFlags.NonPublic|BindingFlags.Instance)
                .Invoke(Activator.CreateInstance(exporter),new object[]{avatar,Get("FIXTURE")});
        }finally{Object.DestroyImmediate(avatar);Object.DestroyImmediate(sound);}
    }
}
