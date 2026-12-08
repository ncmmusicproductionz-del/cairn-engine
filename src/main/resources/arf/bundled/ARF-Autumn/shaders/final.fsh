#version 330 core
// Sharpen, a warm brown vignette, grain, body effects.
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
    vec2 t=arf_TexelSize;
    vec3 c=texture(arf_Color,bodyUV).rgb;
    // contrast-adaptive sharpen: strong on soft detail, gentle on edges that are already hard
    vec3 n=texture(arf_Color,bodyUV+vec2(0,t.y)).rgb,s=texture(arf_Color,bodyUV-vec2(0,t.y)).rgb;
    vec3 e=texture(arf_Color,bodyUV+vec2(t.x,0)).rgb,w=texture(arf_Color,bodyUV-vec2(t.x,0)).rgb;
    vec3 mn=min(c,min(min(n,s),min(e,w))),mx=max(c,max(max(n,s),max(e,w)));
    vec3 amount=sqrt(clamp(min(mn,1.0-mx)/max(mx,1e-3),0.0,1.0))*ARF_OPT_SHARPEN*0.2;
    c=clamp(c+(4.0*c-n-s-e-w)*amount,0.0,1.0);

    vec2 v=bodyUV-0.5;v.x*=arf_Aspect;
    c*=mix(vec3(1.0),vec3(0.45,0.30,0.18),ARF_OPT_VIGNETTE*smoothstep(0.18,0.95,dot(v,v)));
    float g=arfHash12(gl_FragCoord.xy*0.7+fract(arf_Time*7.0)*vec2(311.0,173.0))-0.5;
    c+=g*ARF_OPT_GRAIN*0.06*(1.0-abs(arfLuma(c)-0.5)*1.4);
    c+=(arfDither(gl_FragCoord.xy)-0.5)/255.0;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
