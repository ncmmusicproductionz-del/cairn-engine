#version 330 core
// Image intensifier: amplifies the scene (more in the dark), lights flare into halos, then phosphor colour.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/effects.glsl>
out vec4 fragColor;
void main(){
    vec3 c=texture(arf_Color,arf_UV).rgb;
    vec3 air=vec3(0.0);
#if ARF_OPT_VOLUMETRIC
    vec4 v=texture(arf_Volumetric,arf_UV);
    c*=v.a;air=v.rgb*ARF_OPT_VOLUMETRIC_STRENGTH;      // haze and beams get much less gain than the scene
#endif
    float d=texture(arf_Depth,arf_UV).r;
    // infrared illuminator: a soft spot of extra light in the middle, falling off with distance
    vec2 q=arf_UV-0.5;q.x*=arf_Aspect;
    float dist=arfIsSky(d)?arf_Far:arfLinearDepth(d);
    float ir=ARF_OPT_ILLUMINATOR*exp(-dot(q,q)*5.0)/(1.0+dist*dist*0.004);
    // automatic gain: strong at night, gentle by day
    float gain=mix(ARF_OPT_GAIN,ARF_OPT_GAIN*0.12,arf_DayFactor);
    float l=(arfLuma(c)+ir*0.08)*gain+arfLuma(air)*min(gain,3.0)*0.35;
    l+=arfLuma(texture(arf_Bloom,arf_UV).rgb)*ARF_OPT_HALO*min(gain,4.0)*0.5;   // bright lights bloom out
    l=1.0-exp(-l*1.4);                                                         // the tube saturates softly
    fragColor=vec4(vec3(l),1.0);
}
