#version 330 core
// Contrast-adaptive sharpen (light), dithering.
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
    vec2 t=arf_TexelSize;
    vec3 c=texture(arf_Color,bodyUV).rgb;
    vec3 n=texture(arf_Color,bodyUV+vec2(0,t.y)).rgb,s=texture(arf_Color,bodyUV-vec2(0,t.y)).rgb;
    vec3 e=texture(arf_Color,bodyUV+vec2(t.x,0)).rgb,w=texture(arf_Color,bodyUV-vec2(t.x,0)).rgb;
    vec3 mn=min(c,min(min(n,s),min(e,w))),mx=max(c,max(max(n,s),max(e,w)));
    vec3 amount=sqrt(clamp(min(mn,1.0-mx)/max(mx,1e-3),0.0,1.0))*ARF_OPT_SHARPEN*0.2;
    c=clamp(c+(4.0*c-n-s-e-w)*amount,0.0,1.0);
    c+=(arfDither(gl_FragCoord.xy)-0.5)/255.0;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);   // tiredness, sickness, frost, pain, hit flash, breath
    fragColor=vec4(c,1.0);
}
