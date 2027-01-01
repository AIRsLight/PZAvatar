using System;
using System.Collections.Generic;
using UnityEngine;
using UnityEditor;
using Object=UnityEngine.Object;

namespace ZedAvatar
{
    public sealed partial class AvatarExport
    {
        readonly Dictionary<Material,Texture2D> baked=new Dictionary<Material,Texture2D>();
        static float Float(Material m,string key,float def=0)=>m && m.HasProperty(key)?m.GetFloat(key):def;
        static Color Tint(Material m,string key,Color def)=>m && m.HasProperty(key)?m.GetColor(key):def;
        static Texture MapTex(Material m,string key)=>m && m.HasProperty(key)?m.GetTexture(key):null;
        static bool IsLil(Material m)=>m && m.shader &&
            (m.shader.name.IndexOf("lilToon",StringComparison.OrdinalIgnoreCase)>=0 || (m.HasProperty("_MainTexHSVG") && m.HasProperty("_UseMain2ndTex")));
        int TextureId(Texture t)
        {
            if(!t || t.dimension!=UnityEngine.Rendering.TextureDimension.Tex2D)return -1;
            int id=textures.IndexOf(t);
            if(id<0){id=textures.Count;textures.Add(t);}
            return id;
        }
        void C(Color c){w.Write(c.r);w.Write(c.g);w.Write(c.b);w.Write(c.a);}
        void TextureTransform(Material m,string key)
        {
            var scale=m.HasProperty(key)?m.GetTextureScale(key):Vector2.one;
            var offset=m.HasProperty(key)?m.GetTextureOffset(key):Vector2.zero;
            w.Write(scale.x);w.Write(scale.y);w.Write(offset.x);w.Write(offset.y);
        }
        static float PackedLod(Texture tex,float lod)
        {
            if(!tex || tex.mipmapCount<=1)return 0;
            // WriteTexture limits the longest edge to 1024. Keep the mip's physical size.
            int edge=Mathf.Max(tex.width,tex.height);
            float dropped=Mathf.Max(0,Mathf.Log(edge/1024f,2));
            return Mathf.Clamp(Mathf.Min(tex.mipmapCount-1,lod)-dropped,0,10);
        }
        void Toon(Material m)
        {
            bool lil=IsLil(m);
            w.Write(lil);
            if(!lil)return;
            bool shadow=Float(m,"_UseShadow")>.5f;
            bool rim=Float(m,"_UseRim")>.5f;
            bool emit=Float(m,"_UseEmission")>.5f;
            bool cap=Float(m,"_UseMatCap")>.5f;
            w.Write(shadow?Float(m,"_ShadowStrength",1):0);
            C(Tint(m,"_ShadowColor",new Color(.8f,.76f,.85f,1)));
            C(Tint(m,"_Shadow2ndColor",Color.clear));
            w.Write(Float(m,"_ShadowBorder",.5f));w.Write(Float(m,"_ShadowBlur",.1f));
            w.Write(Float(m,"_Shadow2ndBorder",.25f));w.Write(Float(m,"_Shadow2ndBlur",.1f));
            w.Write(shadow?TextureId(MapTex(m,"_ShadowStrengthMask")):-1);
            C(rim?Tint(m,"_RimColor",Color.clear):Color.clear);
            w.Write(Float(m,"_RimBorder",.7f));w.Write(Float(m,"_RimBlur",.1f));
            w.Write(Float(m,"_RimFresnelPower",1));
            w.Write(rim?TextureId(MapTex(m,"_RimColorTex")):-1);
            Color emission=emit?Tint(m,"_EmissionColor",Color.clear):Color.clear;
            emission.a*=Float(m,"_EmissionBlend",1);
            C(emission);
            w.Write(emit?TextureId(MapTex(m,"_EmissionMap")):-1);
            C(cap?Tint(m,"_MatCapColor",Color.white):Color.clear);
            w.Write(cap?Float(m,"_MatCapBlend",1):0);
            var capTex=cap?MapTex(m,"_MatCapTex"):null;
            w.Write(TextureId(capTex));
            w.Write(cap?TextureId(MapTex(m,"_MatCapBlendMask")):-1);
            w.Write(Mathf.Clamp((int)Float(m,"_MatCapBlendMode",1),0,3));
            float capMain=Mathf.Clamp01(Float(m,"_MatCapMainStrength"));
            float rimMain=Mathf.Clamp01(Float(m,"_RimMainStrength"));
            float capShadow=Mathf.Clamp01(Float(m,"_MatCapShadowMask"));
            float rimShadow=Mathf.Clamp01(Float(m,"_RimShadowMask"));
            float lod=PackedLod(capTex,Float(m,"_MatCapLod"));
            w.Write(capMain); w.Write(rimMain); w.Write(capShadow); w.Write(rimShadow); w.Write(lod);
            int emitMask=emit?TextureId(MapTex(m,"_EmissionBlendMask")):-1;
            float emitMain=Mathf.Clamp01(Float(m,"_EmissionMainStrength"));
            float fluorescence=Mathf.Clamp01(Float(m,"_EmissionFluorescence"));
            w.Write(emitMask); w.Write(emitMain); w.Write(fluorescence);
            TextureTransform(m,"_EmissionMap");
            TextureTransform(m,"_EmissionBlendMask");
            WriteSurface(m,cap);
            if(emit)report.AppendLine($"    emissionMask={emitMask} main={emitMain:F3} fluorescence={fluorescence:F3}");
            report.AppendLine($"    lilToon   shadow={shadow}   rim={rim}   emission={emit}   MatCap={cap}   layers={Float(m,"_UseMain2ndTex")}/{Float(m,"_UseMain3rdTex")}   alphaMask={Float(m,"_AlphaMaskMode")}");
            report.AppendLine($"    MatCapMain={capMain:F3}   RimMain={rimMain:F3}   MatCapShadow={capShadow:F3}   RimShadow={rimShadow:F3}   MatCapLOD={lod:F3}");
            report.AppendLine($"    rim={Tint(m,"_RimColor",Color.clear):F2}   strength={Float(m,"_RimFresnelPower"):F2}   emission={emission:F2}   cap={Float(m,"_MatCapBlend"):F2}   capMode={Float(m,"_MatCapBlendMode")}");
        }
        Texture2D BakeLil(Material src,Texture main)
        {
            if(baked.TryGetValue(src,out var previous))return previous;
            Shader shader=Shader.Find("Hidden/ltsother_baker");
            if(!shader || !shader.isSupported || ShaderUtil.ShaderHasError(shader))
            {
                report.AppendLine("lilToon Baker 不可用，保留基础色 "+src.name);
                return null;
            }
            int width=main?main.width:1024, height=main?main.height:1024;
            float s=Mathf.Min(1,1024f/Mathf.Max(width,height));
            int x=Mathf.Max(1,Mathf.RoundToInt(width*s)),y=Mathf.Max(1,Mathf.RoundToInt(height*s));
            var baker=new Material(shader);
            var old=RenderTexture.active;
            bool srgb=GL.sRGBWrite;
            var output=RenderTexture.GetTemporary(x,y,0,RenderTextureFormat.ARGB32,RenderTextureReadWrite.sRGB);
            RenderTexture temp=null;
            try
            {
                baker.CopyPropertiesFromMaterial(src);
                baker.shaderKeywords=Array.Empty<string>();
                baker.SetTextureScale("_MainTex",Vector2.one);
                baker.SetTextureOffset("_MainTex",Vector2.zero);
                GL.sRGBWrite=QualitySettings.activeColorSpace==ColorSpace.Linear;
                Graphics.Blit(main?main:Texture2D.whiteTexture,output,baker,0);
                var final=output;
                if(Float(src,"_AlphaMaskMode")>0 && MapTex(src,"_AlphaMask"))
                {
                    temp=RenderTexture.GetTemporary(x,y,0,RenderTextureFormat.ARGB32,RenderTextureReadWrite.sRGB);
                    baker.EnableKeyword("_ALPHAMASK");
                    Graphics.Blit(output,temp,baker,0);
                    final=temp;
                }
                RenderTexture.active=final;
                var read=new Texture2D(x,y,TextureFormat.RGBA32,false,false);
                read.name=src.name+" (lilToon)";
                read.ReadPixels(new Rect(0,0,x,y),0,0);
                read.Apply();
                baked.Add(src,read);
                return read;
            }
            finally
            {
                RenderTexture.active=old;
                GL.sRGBWrite=srgb;
                RenderTexture.ReleaseTemporary(output);
                if(temp)RenderTexture.ReleaseTemporary(temp);
                Object.DestroyImmediate(baker);
            }
        }
    }
}
