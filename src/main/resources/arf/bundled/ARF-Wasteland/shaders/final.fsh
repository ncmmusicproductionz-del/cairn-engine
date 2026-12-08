#version 330 core
// Film grain, warm vignette, body effects.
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
    float g=arfHash12(gl_FragCoord.xy*0.7+fract(arf_Time*7.0)*vec2(311.0,173.0))-0.5;
    c+=g*ARF_OPT_GRAIN*0.07*(1.0-abs(arfLuma(c)-0.5)*1.4);
    vec2 v=bodyUV-0.5;v.x*=arf_Aspect;
    c*=mix(vec3(1.0),vec3(0.55,0.42,0.3),ARF_OPT_VIGNETTE*smoothstep(0.15,0.9,dot(v,v)));
    c+=(arfDither(gl_FragCoord.xy)-0.5)/255.0;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
