using System;
using System.Linq;
using System.Collections.Generic;
using UnityEditor;
using UnityEngine;

namespace ZedAvatar
{
    public sealed partial class AvatarExport
    {
        class ColliderData { public int id,shape; public Vector3 a,b; public float radius; public bool inside; }
        class Link
        {
            public int id,limit,integration,immobileType;
            public Vector3 end,axis,right;
            public float pull,spring,stiffness,gravity,radius,angle,angleZ,falloff,immobile;
            public int[] hits;
        }
        readonly List<ColliderData> colliders=new List<ColliderData>();
        readonly List<Link> springs=new List<Link>();
        static Transform Target(Component c,SerializedObject obj)
        {
            var target=obj.FindProperty("rootTransform")?.objectReferenceValue as Transform;
            return target ? target : c.transform;
        }
        static IEnumerable<T> Refs<T>(SerializedObject obj,string key) where T:UnityEngine.Object
        {
            var p=obj.FindProperty(key);
            if(p!=null && p.isArray)
                for(int i=0;i<p.arraySize;i++)
                    if(p.GetArrayElementAtIndex(i).objectReferenceValue is T v && v) yield return v;
        }
        void PhysicsData()
        {
            var used=new HashSet<Transform>();
            var lookup=new Dictionary<Component,int>();
            int ignored=0, branches=0, count=0;
            var sdkAxis=FindType("VRC.Dynamics.PhysBoneManager")?.GetMethod("CalcLimitAxis",
                System.Reflection.BindingFlags.Static|System.Reflection.BindingFlags.Public);
            int sdkAxes=0;
            var components=root.GetComponentsInChildren<MonoBehaviour>(true)
                .Where(c=>c && CanEnable(c,c.enabled) && Available(c.transform)).ToArray();
            foreach(var c in components.Where(x=>x.GetType().Name=="VRCPhysBoneCollider"))
            {
                var obj=new SerializedObject(c);
                Transform t=Target(c,obj);
                int shape=obj.FindProperty("shapeType")?.intValue ?? 0;
                if(Id(t)<0 || shape<0 || shape>2) { ignored++; continue; }
                var center=obj.FindProperty("position")?.vector3Value ?? Vector3.zero;
                var q=obj.FindProperty("rotation")?.quaternionValue ?? Quaternion.identity;
                float r=obj.FindProperty("radius")?.floatValue ?? 0;
                float h=obj.FindProperty("height")?.floatValue ?? 0;
                Vector3 axis=q*Vector3.up*(shape==1 ? Mathf.Max(0,h*.5f-r) : 0);
                lookup.Add(c,colliders.Count);
                ColliderGate(c);
                if(shape==2)axis=q*Vector3.up;
                colliders.Add(new ColliderData { id=Id(t),shape=shape, a=Point(t.TransformPoint(shape==2 ? center : center-axis)), b=Point(t.TransformPoint(center+axis)),
                    radius=r*unit*Mathf.Abs(t.lossyScale.x),inside=obj.FindProperty("insideBounds")?.boolValue ?? false });
            }
            foreach(var c in components.Where(x=>x.GetType().Name=="VRCPhysBone"))
            {
                var o=new SerializedObject(c);
                var t=Target(c,o);
                if(Id(t)<0 || !Available(t)) continue;
                var skip=new HashSet<Transform>(Refs<Transform>(o,"ignoreTransforms"));
                int[] hits=Refs<Component>(o,"colliders").Where(lookup.ContainsKey).Select(x=>lookup[x]).Distinct().ToArray();
                var endpoint=o.FindProperty("endpointPosition")?.vector3Value ?? Vector3.zero;
                int multi=o.FindProperty("multiChildType")?.intValue ?? 0;
                int limit=o.FindProperty("limitType")?.intValue ?? 0;
                var orient=o.FindProperty("limitRotation")?.vector3Value ?? Vector3.zero;
                int integration=o.FindProperty("integrationType")?.intValue ?? 0;
                int immobileType=o.FindProperty("immobileType")?.intValue ?? 0;
                int previous=springs.Count;
                List<Transform> Children(Transform p) => p.Cast<Transform>().Where(x=>!skip.Contains(x) && Available(x)).ToList();
                int Depth(Transform p) => 1+Children(p).Select(Depth).DefaultIfEmpty(0).Max();
                int depth=Depth(t);
                float Curve(string key,float at)
                {
                    var curve=o.FindProperty(key+"Curve")?.animationCurveValue;
                    return curve!=null && curve.length>0 ? curve.Evaluate(at) : 1;
                }
                float Read(string key,float at,float fallback=0)
                {
                    return (o.FindProperty(key)?.floatValue ?? fallback)*Curve(key,at);
                }
                void Walk(Transform p,int d)
                {
                    if (p!=t && body.ContainsKey(p)) return;
                    var children=Children(p);
                    var tip=p.TransformPoint(endpoint);
                    if(children.Count>0)
                    {
                        tip=children[0].position;
                        if(children.Count>1 && multi==2)
                            tip=children.Aggregate(Vector3.zero,(sum,ch)=>sum+ch.position)/children.Count;
                    }
                    if(children.Count>1) branches++;
                    float u=(float)d/Math.Max(1,depth-(endpoint.sqrMagnitude>0?1:2));
                    if((children.Count<=1 || multi!=0) && !body.ContainsKey(p) &&
                        (tip-p.position).sqrMagnitude>1e-12f && used.Add(p))
                    {
                        var local=p.InverseTransformDirection((tip-p.position).normalized);
                        var angles=new Vector3(orient.x*Curve("limitRotationX",u),orient.y*Curve("limitRotationY",u),orient.z*Curve("limitRotationZ",u));
                        var limitSpace=Quaternion.FromToRotation(Vector3.up,local)*Quaternion.Euler(angles);
                        Vector3 right=limitSpace*Vector3.right,axis=limitSpace*Vector3.up;
                        if(sdkAxis!=null)
                        {
                            object[] args={local,angles,Vector3.zero,Vector3.zero};
                            sdkAxis.Invoke(null,args);
                            right=(Vector3)args[2];axis=(Vector3)args[3];sdkAxes++;
                        }
                        SpringGate(c,Id(p));
                        springs.Add(new Link {id=Id(p), end=Point(tip), pull=Read("pull",u,.2f),
                            spring=Read("spring",u,.4f), stiffness=Read("stiffness",u), gravity=Read("gravity",u),
                            radius=Mathf.Max(0,Read("radius",u)*unit*Mathf.Abs(p.lossyScale.x)),
                            limit=limit,integration=integration,immobileType=immobileType,
                            immobile=Read("immobile",u),falloff=Read("gravityFalloff",u),
                            angle=limit==0 ? 180 : Read("maxAngleX",u,90),angleZ=Read("maxAngleZ",u,90),
                            axis=toModel.MultiplyVector(p.rotation*axis).normalized,
                            right=toModel.MultiplyVector(p.rotation*right).normalized,hits=hits});
                    }
                    foreach(var ch in children) Walk(ch,d+1);
                }
                Walk(t,0); count++;
                report.AppendLine($"PB {t.name}  links={springs.Count-previous}  solver={integration}  limit={limit}  pull={Read("pull",0):F2}  spring={Read("spring",0):F2}  immobile={immobileType}/{Read("immobile",0):F2}  gravity={Read("gravity",0):F2}  hits={hits.Length}");
            }
            report.AppendLine($"PhysBone {count}  links {springs.Count}  colliders {colliders.Count}  branches {branches}  skipped colliders {ignored}");
            report.AppendLine($"SDK CalcLimitAxis 计算 {sdkAxes} 段。导出球体、胶囊、平面及局部限制轴。物理为近似求解，未移植抓取、拉伸或接触器。");
        }
        void WritePhysics()
        {
            w.Write(colliders.Count);
            foreach(var c in colliders) { w.Write(c.id); V(c.a); V(c.b); w.Write(c.radius); w.Write(c.inside); w.Write(c.shape); }
            w.Write(springs.Count);
            foreach(var l in springs)
            {
                w.Write(l.id); V(l.end); w.Write(l.pull); w.Write(l.spring); w.Write(l.stiffness);
                w.Write(l.gravity); w.Write(l.radius); w.Write(l.angle);
                w.Write(l.hits.Length); foreach(int n in l.hits) w.Write(n);
                w.Write(l.limit); w.Write(l.integration); w.Write(l.immobileType);
                w.Write(l.angleZ); w.Write(l.falloff); w.Write(l.immobile);
                V(l.axis); V(l.right);
            }
        }
    }
}
