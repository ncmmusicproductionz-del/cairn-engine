#version 330 core
// Rays, haze, bloom, tonemap, warm grade.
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
    vec3 sunColor=mix(vec3(1.0,0.78,0.5),vec3(1.0,0.92,0.8),clamp(arf_SunDir.z*2.0,0.0,1.0));
    float d=texture(arf_Depth,arf_UV).r;
    if(!arfIsSky(d)){
        float dist=arfLinearDepth(d);
        c=mix(c,sunColor*arf_SkyColor,(1.0-exp(-dist*0.004))*ARF_OPT_HAZE*arf_DayFactor);
    }
    c+=texture(arf_Aux0,arf_UV).r*sunColor*ARF_OPT_GODRAY_STRENGTH;
    c+=texture(arf_Bloom,arf_UV).rgb*ARF_OPT_BLOOM_STRENGTH;
    c*=exp2(ARF_OPT_EXPOSURE);
    c=arfTonemapAgX(c);
    c*=mix(vec3(1.0),vec3(1.08,1.0,0.86),ARF_OPT_WARMTH);
    c=mix(vec3(arfLuma(c)),c,ARF_OPT_SATURATION);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
