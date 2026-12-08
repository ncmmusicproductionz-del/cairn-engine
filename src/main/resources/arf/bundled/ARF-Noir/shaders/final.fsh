#version 330 core
// Grain and vignette.
#include <arf/uniforms.glsl>
#include <arf/body.glsl>
#if ARF_OPT_BODY_FX
#define ARF_BODY_STRENGTH ARF_OPT_BODY_STRENGTH
#else
#define ARF_BODY_STRENGTH 0.0
#endif
#include <arf/common.glsl>
#include <arf/noise.glsl>
out vec4 fragColor;
void main(){
    vec2 bodyUV=arfBodyUV(arf_UV,ARF_BODY_STRENGTH);
    vec3 c=texture(arf_Color,bodyUV).rgb;
    vec2 v=bodyUV-0.5;v.x*=arf_Aspect;
    c*=1.0-ARF_OPT_VIGNETTE*smoothstep(0.05,0.75,dot(v,v));
    c+=(arfHash12(gl_FragCoord.xy+float(arf_FrameCount%251)*31.0)-0.5)*ARF_OPT_GRAIN;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);   // tiredness, sickness, frost, pain, hit flash, breath
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
