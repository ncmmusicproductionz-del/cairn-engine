#version 330 core
// Heat shimmer, dust haze, sun shafts, then a bleached amber grade.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/effects.glsl>
#include <arf/tonemap.glsl>
#include <arf/noise.glsl>
out vec4 fragColor;
void main(){
    vec2 uv=arf_UV;
    float d0=texture(arf_Depth,uv).r;
    float dist0=arfIsSky(d0)?arf_Far:arfLinearDepth(d0);
    // heat shimmer: far things wobble on hot, sunny days
    float heat=ARF_OPT_HEAT_HAZE*arf_DayFactor*(1.0-arf_Rain)*clamp((arf_AirTemperature-12.0)/18.0,0.25,1.0);
    float far=smoothstep(10.0,60.0,dist0);
    uv+=vec2(arfValueNoise(uv*vec2(40.0,90.0)+vec2(0.0,arf_Time*2.5))-0.5,arfValueNoise(uv*vec2(70.0,40.0)-arf_Time*1.7)-0.5)*0.004*heat*far;
    vec3 c=texture(arf_Color,uv).rgb;
#if ARF_OPT_SSR
    c=arfApplySSR(c,uv,ARF_OPT_SSR_STRENGTH);
#endif
#if ARF_OPT_VOLUMETRIC
    c=arfApplyVolumetric(c,uv,ARF_OPT_VOLUMETRIC_STRENGTH,1.0);
#endif
    float d=texture(arf_Depth,uv).r;
    float dist=arfIsSky(d)?arf_Far:arfLinearDepth(d);
    // dust in the air: warm haze that eats the distance, lit by the sun
    vec3 dust=vec3(0.78,0.62,0.42)*mix(0.12,1.0,arf_DayFactor)*(arf_SkyColor*0.5+0.5);
    float haze=1.0-exp(-dist*0.0045*ARF_OPT_DUST);
    if(arfIsSky(d))haze=0.35*ARF_OPT_DUST;
    c=mix(c,dust,clamp(haze,0.0,0.9));
    c+=texture(arf_Bloom,uv).rgb*0.45;
    c*=exp2(ARF_OPT_EXPOSURE);
    c=arfTonemapAgX(c);
    // bleached, sun-baked colours
    float l=arfLuma(c);
    vec3 graded=mix(vec3(l),c,0.55)*vec3(1.08,0.98,0.82);
    graded=mix(graded,graded*graded*(3.0-2.0*graded),0.35);
    c=mix(c,graded,ARF_OPT_GRADE);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
