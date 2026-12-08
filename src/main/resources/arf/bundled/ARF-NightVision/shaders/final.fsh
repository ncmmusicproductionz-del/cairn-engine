#version 330 core
// Phosphor colour, grain, faint scan texture and the tube / binocular mask.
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
    float l=texture(arf_Color,bodyUV).r;
    // grain: fine and lively, heavier where the image is dark
    float g=arfHash12(floor(gl_FragCoord.xy/max(1.0,floor(arf_ScreenSize.y/720.0)))+floor(arf_Time*30.0)*vec2(37.0,17.0))-0.5;
    l+=g*ARF_OPT_GRAIN*0.18*(1.1-l);
    l*=0.975+0.025*sin(gl_FragCoord.y*1.5);             // faint fibre-optic texture
    l*=1.0+0.03*sin(arf_Time*7.0);                      // power supply flicker
#ifdef ARF_OPT_PHOSPHOR_WHITE
    vec3 c=l*vec3(0.84,0.95,1.0);
    c=mix(c,vec3(1.0),smoothstep(0.85,1.0,l)*0.5);
#else
    vec3 c=vec3(l*l*0.45,l,l*0.35)*vec3(0.75,1.05,0.75);
    c=mix(c,vec3(0.9,1.0,0.85),smoothstep(0.85,1.0,l)*0.6);
#endif
    vec2 p=bodyUV-0.5;p.x*=arf_Aspect;
#ifdef ARF_OPT_MASK_TUBE
    float m=smoothstep(0.47,0.44,length(p));
#elif defined(ARF_OPT_MASK_BINOCULAR)
    float m=max(smoothstep(0.42,0.39,length(p-vec2(0.27,0.0))),smoothstep(0.42,0.39,length(p+vec2(0.27,0.0))));
#else
    float m=1.0-smoothstep(0.3,0.9,dot(p,p))*0.7;
#endif
    c*=m;
    c+=(arfDither(gl_FragCoord.xy)-0.5)/255.0;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
