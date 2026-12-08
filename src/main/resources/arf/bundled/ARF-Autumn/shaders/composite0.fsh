#version 330 core
// Autumn foliage colours (steady in world space), golden light and haze, AgX.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/effects.glsl>
#include <arf/tonemap.glsl>
#include <arf/noise.glsl>
out vec4 fragColor;
void main(){
    vec3 c=texture(arf_Color,arf_UV).rgb;
    float d=texture(arf_Depth,arf_UV).r;
#if ARF_OPT_ALL_YEAR
    float season=1.0;
#else
    float season=arf_Season==2?1.0:0.0;
#endif
    if(!arfIsSky(d)&&season>0.0){
        // green turns red, orange or gold; the colour of each patch comes from where it is in the
        // world, so it stays put as the camera moves and turns
        float green=clamp((c.g-max(c.r,c.b))*7.0,0.0,1.0)*smoothstep(0.02,0.08,c.g);
        vec3 wp=arfWorldPos(arf_UV,d)+arf_WorldOrigin;
        float n=arfValueNoise(wp.xy*0.31+wp.z*0.05);
        float n2=arfValueNoise(wp.xy*1.1+17.0);
        vec3 tint=mix(vec3(0.94,0.40,0.10),vec3(0.98,0.74,0.16),n);
        tint=mix(tint,vec3(0.70,0.13,0.07),smoothstep(0.62,0.9,n2));
        float l=arfLuma(c);
        c=mix(c,tint*l*2.2,green*ARF_OPT_FOLIAGE*season);
    }
#if ARF_OPT_SSR
    c=arfApplySSR(c,arf_UV,ARF_OPT_SSR_STRENGTH);
#endif
#if ARF_OPT_VOLUMETRIC
    c=arfApplyVolumetric(c,arf_UV,ARF_OPT_VOLUMETRIC_STRENGTH,1.0);
#endif
    vec3 sunColor=mix(vec3(1.0,0.70,0.38),vec3(1.0,0.88,0.70),clamp(arf_SunDir.z*1.8,0.0,1.0));
    // distance past what the view is on (the middle of the screen); none in the 3D iso view, whose
    // camera is a long lens far away (distance from it would haze everything, and iso has no depth)
    float focus=arfLinearDepth(texture(arf_Depth,vec2(0.5)).r);
    float persp=smoothstep(0.2,0.45,arf_Fov);
    if(!arfIsSky(d)){
        float dist=max(arfLinearDepth(d)-focus*0.85,0.0)*persp;
        float h=(1.0-exp(-dist*0.0035*ARF_OPT_HAZE))*(0.6+0.4*arf_DayFactor);
        c=mix(c,mix(arf_SkyColor,sunColor*arf_SkyColor*1.2,0.5),h);
    }
    c+=texture(arf_Bloom,arf_UV).rgb*ARF_OPT_BLOOM_STRENGTH*sunColor;
    c*=exp2(ARF_OPT_EXPOSURE);
    c=arfTonemapAgX(c);
    c*=mix(vec3(1.0),vec3(1.07,0.98,0.84),ARF_OPT_GOLDEN*mix(0.4,1.0,arf_DayFactor));
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
