using System;
using System.Collections.Generic;
using UnityEngine;
using UnityEditor;
using Object=UnityEngine.Object;

namespace ZedAvatar
{
    public sealed partial class AvatarExport
    {
        readonly Dictionary<(Texture,int),Texture2D> converted=new Dictionary<(Texture,int),Texture2D>();

        // Store tangent normals and a lat-long environment in portable 2D images.
        // The GPU can read packed normal maps and non-readable imported cubemaps.
        int Converted(Texture src,int pass)
        {
            if(!src)return -1;
            if(converted.TryGetValue((src,pass),out var saved))return TextureId(saved);
            var shader=Shader.Find("Hidden/ZedAvatar/SurfaceBake");
            if(!shader || !shader.isSupported || ShaderUtil.ShaderHasError(shader))
                throw new InvalidOperationException("SurfaceBake.shader is missing or unsupported.");
            bool cube=pass==1;
            if(cube && src.dimension!=UnityEngine.Rendering.TextureDimension.Cube)return -1;
            if(!cube && src.dimension!=UnityEngine.Rendering.TextureDimension.Tex2D)return -1;
            float ratio=Mathf.Min(1,512f/Mathf.Max(src.width,src.height));
            int x=cube?Mathf.Clamp(src.width*4,64,1024):Mathf.Max(1,Mathf.RoundToInt(src.width*ratio));
            int y=cube?x/2:Mathf.Max(1,Mathf.RoundToInt(src.height*ratio));
            var old=RenderTexture.active;
            bool srgb=GL.sRGBWrite;
            var material=new Material(shader);
            var temp=RenderTexture.GetTemporary(x,y,0,RenderTextureFormat.ARGB32,RenderTextureReadWrite.Linear);
            Texture2D image=null;
            try
            {
                GL.sRGBWrite=false;
                material.SetTexture(cube?"_Env":"_Normal",src);
                Graphics.Blit(Texture2D.whiteTexture,temp,material,pass);
                RenderTexture.active=temp;
                image=new Texture2D(x,y,TextureFormat.RGBA32,false,true);
                image.ReadPixels(new Rect(0,0,x,y),0,0);
                image.Apply(false);
                converted.Add((src,pass),image);
                return TextureId(image);
            }
            finally
            {
                RenderTexture.active=old;
                GL.sRGBWrite=srgb;
                RenderTexture.ReleaseTemporary(temp);
                if(image && !converted.ContainsKey((src,pass)))Object.DestroyImmediate(image);
                Object.DestroyImmediate(material);
            }
        }
        void CapSettings(Material m,string prefix)
        {
            TextureTransform(m,prefix+"Tex");
            TextureTransform(m,prefix+"BlendMask");
            w.Write(Mathf.Clamp01(Float(m,prefix+"EnableLighting",1)));
            w.Write(Mathf.Clamp01(Float(m,prefix+"NormalStrength",1)));
            w.Write(Float(m,prefix+"ZRotCancel")>.5f);
            w.Write(Float(m,prefix+"Perspective",1)>.5f);
            w.Write(Float(m,prefix+"ApplyTransparency")>.5f);
            w.Write(Float(m,prefix+"BackfaceMask")>.5f);
        }
        void WriteSurface(Material m,bool first)
        {
            bool second=Float(m,"_UseMatCap2nd")>.5f;
            bool enabled=Float(m,"_UseReflection")>.5f;
            bool direct=enabled && Float(m,"_ApplySpecular",1)>.5f;
            bool env=enabled && Float(m,"_ApplyReflection",1)>.5f;
            bool bump=(first||second||direct||env) && Float(m,"_UseBumpMap")>.5f;
            int normal=bump?Converted(MapTex(m,"_BumpMap"),0):-1;
            w.Write(normal);
            if(normal>=0){
                w.Write(Mathf.Clamp(Float(m,"_BumpScale",1),-8,8));
                TextureTransform(m,"_BumpMap");
            }
            CapSettings(m,"_MatCap");
            w.Write(second);
            if(second)
            {
                var tex=MapTex(m,"_MatCap2ndTex");
                C(Tint(m,"_MatCap2ndColor",Color.white));
                w.Write(Mathf.Clamp01(Float(m,"_MatCap2ndBlend",1)));
                w.Write(TextureId(tex));
                w.Write(TextureId(MapTex(m,"_MatCap2ndBlendMask")));
                w.Write((byte)Mathf.Clamp((int)Float(m,"_MatCap2ndBlendMode",1),0,3));
                w.Write(Mathf.Clamp01(Float(m,"_MatCap2ndMainStrength")));
                w.Write(Mathf.Clamp01(Float(m,"_MatCap2ndShadowMask")));
                w.Write(PackedLod(tex,Float(m,"_MatCap2ndLod")));
                CapSettings(m,"_MatCap2nd");
            }
            w.Write(direct||env);
            int cube=-1;
            if(direct||env)
            {
                w.Write(direct);
                w.Write(env);
                w.Write(Float(m,"_SpecularToon")>.5f);
                w.Write(Float(m,"_ReflectionApplyTransparency")>.5f);
                w.Write((byte)Mathf.Clamp((int)Float(m,"_ReflectionBlendMode",1),0,3));
                C(Tint(m,"_ReflectionColor",Color.white));
                w.Write(Mathf.Clamp01(Float(m,"_Metallic")));
                w.Write(Mathf.Clamp01(Float(m,"_Smoothness",.5f)));
                w.Write(Mathf.Clamp01(Float(m,"_Reflectance",.04f)));
                w.Write(Mathf.Clamp01(Float(m,"_SpecularBorder",.5f)));
                w.Write(Mathf.Clamp01(Float(m,"_SpecularBlur",.1f)));
                w.Write(Mathf.Clamp01(Float(m,"_SpecularNormalStrength",1)));
                w.Write(Mathf.Clamp01(Float(m,"_ReflectionNormalStrength",1)));
                foreach(string key in new[]{"_MetallicGlossMap","_SmoothnessTex","_ReflectionColorTex"})
                {
                    w.Write(TextureId(MapTex(m,key)));
                    TextureTransform(m,key);
                }
                cube=env?Converted(MapTex(m,"_ReflectionCubeTex"),1):-1;
                w.Write(cube);
                C(Tint(m,"_ReflectionCubeColor",Color.white));
            }
            report.AppendLine($"    PZA6 MatCap2={second} specular={direct} environment={env} metallic={Float(m,"_Metallic"):F3} normal={normal} cube={cube}");
        }
    }
}
