#version 330 core
// Stage 2: apply AO, reflections, sun-shadow tint, height fog and volumetric light to the HDR image.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include "lib/fog.glsl"
#include <arf/shadows.glsl>
#include <arf/effects.glsl>
out vec4 fragColor;
void main(){
    vec3 c=texture(arf_Color,arf_UV).rgb;
    float depth=texture(arf_Depth,arf_UV).r;
    c*=texture(arf_Aux0,arf_UV).r;
#if ARF_OPT_SSR
    c=arfApplySSR(c,arf_UV,ARF_OPT_SSR_STRENGTH);       // engine reflections (API 2)
#endif
    if(ARF_OPT_SHADOW_TINT>0.0&&!arfIsSky(depth)){   // float options can't be tested with #if
        // PZ3D's sun shadow map: shade outdoors takes a little of the sky's colour
        vec3 wp=arfWorldPos(arf_UV,depth);
        vec3 n=texture(arf_GNormal,arf_UV).xyz;
        float shade=(1.0-arfSunShadow(wp,n))*arfOutdoors(wp)*arf_DayFactor;
        vec3 sky=arf_SkyColor/max(arfLuma(arf_SkyColor),0.05);
        c=mix(c,c*sky,shade*ARF_OPT_SHADOW_TINT);
    }
#if ARF_OPT_FOG
    if(!arfIsSky(depth)){
        vec3 world=arfWorldPos(arf_UV,depth);
        vec3 fogColor=mix(arf_SkyColor,vec3(arfLuma(arf_SkyColor)),0.4)*mix(0.35,1.0,arf_DayFactor);
        c=mix(c,fogColor,exampleFog(world,arf_CameraPos));
    }
#endif
#if ARF_OPT_VOLUMETRIC
    c=arfApplyVolumetric(c,arf_UV,ARF_OPT_VOLUMETRIC_STRENGTH,1.0);   // engine volumetric light (API 2)
#endif
    fragColor=vec4(c,1.0);
}
