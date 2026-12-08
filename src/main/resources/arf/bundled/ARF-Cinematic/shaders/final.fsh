#version 330 core
// Chromatic aberration, vignette, letterbox, dithering.
#include <arf/uniforms.glsl>
#include <arf/body.glsl>
#if ARF_OPT_BODY_FX
#define ARF_BODY_STRENGTH ARF_OPT_BODY_STRENGTH
#else
#define ARF_BODY_STRENGTH 0.0
#endif
#include <arf/common.glsl>
out vec4 fragColor;
void main(){
    vec2 bodyUV=arfBodyUV(arf_UV,ARF_BODY_STRENGTH);
    vec2 uv=bodyUV,d=uv-0.5;
    vec2 shift=d*dot(d,d)*0.025*ARF_OPT_CHROMATIC;
    vec3 c=vec3(texture(arf_Color,uv+shift).r,texture(arf_Color,uv).g,texture(arf_Color,uv-shift).b);
    vec2 v=d;v.x*=arf_Aspect;
    c*=1.0-ARF_OPT_VIGNETTE*smoothstep(0.15,0.8,dot(v,v));
#if ARF_OPT_LETTERBOX
    float bar=(1.0-arf_Aspect/2.39)*0.5;
    if(uv.y<bar||uv.y>1.0-bar)c=vec3(0.0);
#endif
    c+=(arfDither(gl_FragCoord.xy)-0.5)/255.0;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);   // tiredness, sickness, frost, pain, hit flash, breath
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
