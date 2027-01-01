Shader "Hidden/ZedAvatar/SurfaceBake"
{
    Properties
    {
        _Normal ("Normal", 2D) = "bump" {}
        _Env ("Environment", Cube) = "" {}
    }
    SubShader
    {
        Cull Off ZWrite Off ZTest Always
        Pass
        {
            CGPROGRAM
            #pragma vertex vert_img
            #pragma fragment frag
            #include "UnityCG.cginc"
            sampler2D _Normal;
            float4 frag(v2f_img input) : SV_Target
            {
                return float4(UnpackNormal(tex2D(_Normal,input.uv)) * .5 + .5, 1);
            }
            ENDCG
        }
        Pass
        {
            CGPROGRAM
            #pragma target 3.0
            #pragma vertex vert_img
            #pragma fragment frag
            #include "UnityCG.cginc"
            samplerCUBE _Env;
            float4 frag(v2f_img input) : SV_Target
            {
                float2 a=(input.uv-.5)*float2(6.283185307,3.141592654);
                float3 d=float3(sin(a.x)*cos(a.y),sin(a.y),cos(a.x)*cos(a.y));
                float3 radiance=max(0,texCUBElod(_Env,float4(d,0)).rgb);
                #ifdef UNITY_COLORSPACE_GAMMA
                    radiance=GammaToLinearSpace(radiance);
                #endif
                // Reinhard encoding keeps values above one without a nonportable HDR texture.
                return float4(radiance/(1+ radiance),1);
            }
            ENDCG
        }
    }
}
