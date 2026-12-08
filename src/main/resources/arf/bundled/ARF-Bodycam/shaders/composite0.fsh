#version 330 core
// Body-worn camera sensor: auto exposure that over-brightens the dark, a hard digital tonemap and cold colours.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/effects.glsl>
#include <arf/tonemap.glsl>
out vec4 fragColor;
void main(){
    // cheap sensors push the gain up in the dark: noisy but bright (the haze and beams are added after it)
    float gain=mix(ARF_OPT_NIGHT_GAIN,1.0,arf_DayFactor);
    vec3 c=texture(arf_Color,arf_UV).rgb*gain;
#if ARF_OPT_SSR
    c=arfApplySSR(c,arf_UV,ARF_OPT_SSR_STRENGTH);
#endif
#if ARF_OPT_VOLUMETRIC
    c=arfApplyVolumetric(c,arf_UV,ARF_OPT_VOLUMETRIC_STRENGTH,1.0);
#endif
    c+=texture(arf_Bloom,arf_UV).rgb*0.25;
    c*=exp2(ARF_OPT_EXPOSURE);
    c=arfTonemapACES(c);
    c=mix(vec3(arfLuma(c)),c,ARF_OPT_SATURATION);
    c*=vec3(0.96,1.0,1.04);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
