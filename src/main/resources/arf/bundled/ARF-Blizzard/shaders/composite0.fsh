#version 330 core
// Snow white-out, wind-driven streaks, cold grade, snow glow, AgX.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/effects.glsl>
#include <arf/tonemap.glsl>
#include <arf/noise.glsl>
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
    float snow=clamp(arf_Snow,0.0,1.0);
    vec3 white=vec3(0.86,0.90,0.97)*mix(0.18,1.0,arf_DayFactor);
    // distance past what the view is on (the middle of the screen); none in the 3D iso view, whose
    // camera is a long lens far away (distance from it would haze everything, and iso has no depth)
    float focus=arfLinearDepth(texture(arf_Depth,vec2(0.5)).r);
    float persp=smoothstep(0.2,0.45,arf_Fov);
    float dist=(arfIsSky(d)?arf_Far:max(arfLinearDepth(d)-focus*0.85,0.0))*persp;
    // the white-out: falling snow fills the distance, thick in a storm, a light chill on clear days
    float dens=(0.0012+snow*0.016+arf_FogDensity*0.008)*ARF_OPT_WHITEOUT;
    float h=1.0-exp(-dist*dens);
    if(arfIsSky(d))h=max(h,snow*0.7*min(ARF_OPT_WHITEOUT,1.0));
    c=mix(c,white,clamp(h,0.0,0.95));
    // wind-driven snow: soft streaks drifting across the screen with the wind
    if(ARF_OPT_STREAKS>0.0&&snow>0.01){
        vec2 q=arf_UV*vec2(arf_Aspect,1.0);
        float drift=arf_Time*(0.25+arf_Wind*1.3);
        float s1=arfValueNoise(vec2(q.x*2.0-drift*2.0,q.y*90.0+q.x*9.0));
        float s2=arfValueNoise(vec2(q.x*4.0-drift*3.1+9.0,q.y*150.0-q.x*14.0));
        float streak=smoothstep(0.78,0.97,s1)*0.6+smoothstep(0.82,0.98,s2)*0.4;
        c=mix(c,white*1.1,streak*snow*(0.25+arf_Wind*0.75)*0.22*ARF_OPT_STREAKS);
    }
    c+=texture(arf_Bloom,arf_UV).rgb*ARF_OPT_BLOOM_STRENGTH*vec3(0.92,0.96,1.0);
    c*=exp2(ARF_OPT_EXPOSURE);
    c=arfTonemapAgX(c);
    float l=arfLuma(c);
    c=mix(c,mix(vec3(l),c,0.6)*vec3(0.90,0.97,1.08),ARF_OPT_COLD);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
