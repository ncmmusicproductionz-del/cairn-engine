#version 330 core
// Black and white with hard contrast; reds can survive.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/tonemap.glsl>
#include <arf/effects.glsl>
out vec4 fragColor;
void main(){
    vec3 h=texture(arf_Color,arf_UV).rgb;
#if ARF_OPT_SSR
    h=arfApplySSR(h,arf_UV,ARF_OPT_SSR_STRENGTH);
#endif
#if ARF_OPT_VOLUMETRIC
    h=arfApplyVolumetric(h,arf_UV,ARF_OPT_VOLUMETRIC_STRENGTH,1.0);
#endif
    vec3 c=arfTonemapNeutral(h+texture(arf_Bloom,arf_UV).rgb*0.5);
    float l=dot(c,vec3(0.3,0.59,0.11));
    l=pow(l,0.8);                                   // open up PZ's dark scene first
    l=clamp((l-0.32)*ARF_OPT_CONTRAST+0.32,0.0,1.0); // hard contrast around the mid-grey
    l=mix(l,smoothstep(0.0,1.0,l),0.6);
    vec3 bw=vec3(l);
#if ARF_OPT_KEEP_RED
    float red=smoothstep(0.12,0.3,c.r-max(c.g,c.b))*smoothstep(0.08,0.2,c.r);
    bw=mix(bw,vec3(c.r*1.1,c.g*0.4,c.b*0.4),red);
#endif
    fragColor=vec4(bw,1.0);
}
