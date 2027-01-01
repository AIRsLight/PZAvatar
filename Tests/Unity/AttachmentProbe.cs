using System;
using System.Linq;
using System.Reflection;
using UnityEngine;
using UnityEditor.SceneManagement;
using Object=UnityEngine.Object;
using nadena.dev.modular_avatar.core;

// Test-only fixture. Requires Modular Avatar in the scratch project.
public static class AttachmentProbe
{
    public static void Run()
    {
        string Env(string key)=>Environment.GetEnvironmentVariable("PZA_"+key);
        var scene=EditorSceneManager.OpenScene(Env("SCENE"));
        var source=scene.GetRootGameObjects().Single(o=>o.name==Env("NAME"));
        var root=Object.Instantiate(source);
        root.name="Attachment probe";
        root.SetActive(true);
        try
        {
            var anim=root.GetComponent<Animator>();
            foreach(var bone in new[]{HumanBodyBones.LeftHand,HumanBodyBones.RightHand})
            {
                var proxy=new GameObject("TestProxy"+bone);
                proxy.transform.SetParent(root.transform,false);
                proxy.transform.localPosition=new Vector3(.23f,.31f,.19f);
                var link=proxy.AddComponent<ModularAvatarBoneProxy>();
                link.target=anim.GetBoneTransform(bone);
                link.attachmentMode=BoneProxyAttachmentMode.AsChildAtRoot;
                var cube=GameObject.CreatePrimitive(PrimitiveType.Cube);
                cube.name="Probe"+bone;
                cube.transform.SetParent(proxy.transform,false);
                cube.transform.localScale=Vector3.one*.012f;
            }
            var exporter=new ZedAvatar.AvatarExport();
            typeof(ZedAvatar.AvatarExport).GetMethod("Build",BindingFlags.Instance|BindingFlags.NonPublic)
                .Invoke(exporter,new object[]{root,Env("FIXTURE")});
        }
        finally{Object.DestroyImmediate(root);}
    }
}
