#version 330 core
// Sharpen, frost creeping in from the corners, grain, body effects.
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
    // frost from the corners: crystalline, more when the character is freezing
    {
        vec2 fv=bodyUV-0.5;fv.x*=arf_Aspect;
        float r=length(fv);
        float crystal=arfValueNoise(bodyUV*vec2(arf_Aspect,1.0)*38.0)*0.6+arfValueNoise(bodyUV*vec2(arf_Aspect,1.0)*110.0)*0.4;
        float frost=smoothstep(0.58,0.98,r+crystal*0.12)*ARF_OPT_FROST*(0.4+0.6*clamp(arf_Cold+arf_Snow*0.3,0.0,1.0));
        c=mix(c,vec3(0.85,0.92,1.0),clamp(frost,0.0,0.55));
    }
    vec2 v=bodyUV-0.5;v.x*=arf_Aspect;
    c*=mix(vec3(1.0),vec3(0.55,0.62,0.75),ARF_OPT_VIGNETTE*smoothstep(0.18,0.95,dot(v,v)));
    float g=arfHash12(gl_FragCoord.xy*0.7+fract(arf_Time*7.0)*vec2(311.0,173.0))-0.5;
    c+=g*ARF_OPT_GRAIN*0.06*(1.0-abs(arfLuma(c)-0.5)*1.4);
    c+=(arfDither(gl_FragCoord.xy)-0.5)/255.0;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
