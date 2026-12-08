#version 330 core
// Reflections, light in the air, aerial perspective, bloom, AgX.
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
    float d=texture(arf_Depth,arf_UV).r;
    // distance past what the view is on (the middle of the screen); none in the 3D iso view, whose
    // camera is a long lens far away (distance from it would haze everything, and iso has no depth)
    float focus=arfLinearDepth(texture(arf_Depth,vec2(0.5)).r);
    float persp=smoothstep(0.2,0.45,arf_Fov);
    if(!arfIsSky(d)){
        // aerial perspective: air scatters blue the most, so the distance goes blue and soft first
        float dist=max(arfLinearDepth(d)-focus*0.85,0.0)*persp;
        vec3 ext=vec3(0.0022,0.0030,0.0043)*ARF_OPT_AERIAL*(1.0+arf_FogDensity*3.0+arf_Rain*1.5);
        vec3 tr=exp(-dist*ext);
        c=c*tr+arf_SkyColor*mix(0.3,1.0,arf_DayFactor)*(1.0-tr);
    }
    c+=texture(arf_Bloom,arf_UV).rgb*ARF_OPT_BLOOM_STRENGTH;
    c*=exp2(ARF_OPT_EXPOSURE);
    c=arfTonemapAgX(c);
    c=mix(vec3(arfLuma(c)),c,ARF_OPT_SATURATION);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
