#version 330 core
// ARF Default - HDR to display: bloom, exposure, tonemap, grading.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/effects.glsl>
#include <arf/tonemap.glsl>
out vec4 fragColor;
void main(){
    vec3 c=texture(arf_Color,arf_UV).rgb;
#if ARF_OPT_SSR
    c=arfApplySSR(c,arf_UV,ARF_OPT_SSR_STRENGTH);
#endif
#if ARF_OPT_VOLUMETRIC
    c=arfApplyVolumetric(c,arf_UV,ARF_OPT_VOLUMETRIC_STRENGTH,1.0);
#endif
#if ARF_OPT_BLOOM
    c+=texture(arf_Bloom,arf_UV).rgb*ARF_OPT_BLOOM_STRENGTH;
#endif
    c*=exp2(ARF_OPT_EXPOSURE);
    c=arfTonemap(c,ARF_OPT_TONEMAP);
    float l=arfLuma(c);
    c=mix(vec3(l),c,ARF_OPT_SATURATION);
    c=(c-0.5)*ARF_OPT_CONTRAST+0.5;
#if ARF_OPT_STATUS_EFFECTS
    float hurt=smoothstep(0.5,0.1,arf_Health);
    c=mix(c,vec3(arfLuma(c))*vec3(1.0,0.92,0.9),hurt*0.7);
#endif
    c=clamp(c,0.0,1.0);
    fragColor=vec4(c,1.0);
}
