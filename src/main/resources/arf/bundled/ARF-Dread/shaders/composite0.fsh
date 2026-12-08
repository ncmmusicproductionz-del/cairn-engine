#version 330 core
// Fog that closes in at night and in rain, and darker nights.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/effects.glsl>
out vec4 fragColor;
void main(){
    vec3 c=texture(arf_Color,arf_UV).rgb;
#if ARF_OPT_SSR
    c=arfApplySSR(c,arf_UV,ARF_OPT_SSR_STRENGTH);
#endif
#if ARF_OPT_VOLUMETRIC
    c=arfApplyVolumetric(c,arf_UV,ARF_OPT_VOLUMETRIC_STRENGTH,1.0);
#endif
    float night=1.0-arf_DayFactor;
    c*=1.0-ARF_OPT_NIGHT_DARKNESS*night*0.7;
    float d=texture(arf_Depth,arf_UV).r;
    float dist=arfIsSky(d)?arf_Far:arfLinearDepth(d);
    float range=mix(140.0,28.0,clamp(ARF_OPT_FOG*(0.45+0.55*night)+arf_Rain*0.3+arf_FogDensity*0.5,0.0,1.0));
    float fog=ARF_OPT_FOG>0.0?1.0-exp(-dist/range):0.0;
    vec3 fogColor=mix(vec3(0.42,0.45,0.43),vec3(0.03,0.035,0.04),night);
    c=mix(c,fogColor,clamp(fog,0.0,0.97));
    fragColor=vec4(c,1.0);
}
