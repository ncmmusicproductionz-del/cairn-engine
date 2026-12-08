#version 330 core
// Grain, vignette, panic pulse, injury blur, flicker.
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
    vec2 uv=bodyUV,d=uv-0.5;
    vec3 c=texture(arf_Color,uv).rgb;
#if ARF_OPT_INJURY_FX
    float hurt=smoothstep(0.55,0.15,arf_Health);
    if(hurt>0.0){
        vec3 b=vec3(0.0);
        for(int i=0;i<8;i++){b+=texture(arf_Color,uv-d*float(i)*0.006*hurt).rgb;}
        c=mix(c,b/8.0,hurt);
        c=mix(c,vec3(arfLuma(c)),hurt*0.6);
    }
#endif
    vec2 v=d;v.x*=arf_Aspect;
    float edge=smoothstep(0.1,0.85,dot(v,v));
    c*=1.0-ARF_OPT_VIGNETTE*edge;
#if ARF_OPT_PANIC_FX
    float beat=pow(0.5+0.5*sin(arf_Time*(5.0+4.0*arf_Panic)),3.0);
    c=mix(c,c*vec3(0.6,0.12,0.1),arf_Panic*beat*edge*0.9);
#endif
    float g=arfHash12(gl_FragCoord.xy+vec2(float(arf_FrameCount%97)*13.0,float(arf_FrameCount%89)*7.0))-0.5;
    c+=g*ARF_OPT_GRAIN;
#if ARF_OPT_FLICKER
    c*=0.94+0.06*arfHash12(vec2(floor(arf_Time*18.0),3.0));
#endif
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);   // tiredness, sickness, frost, pain, hit flash, breath
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
