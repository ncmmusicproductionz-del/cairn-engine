#version 330 core
// Vignette, optional stop-motion frame hold, body effects.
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
#if ARF_OPT_STOP_MOTION
    // hold every frame for 1/FPS of a second like a stop-motion toy film: between steps show last frame
    float fps=float(ARF_OPT_STOP_MOTION_FPS);
    if(arf_FrameCount>2&&floor(arf_Time*fps)==floor((arf_Time-arf_FrameTime)*fps)){
        fragColor=vec4(texture(arf_History,arf_UV).rgb,1.0);
        return;
    }
#endif
    vec2 bodyUV=arfBodyUV(arf_UV,ARF_BODY_STRENGTH);
    vec3 c=texture(arf_Color,bodyUV).rgb;
    vec2 v=bodyUV-0.5;v.x*=arf_Aspect;
    c*=1.0-ARF_OPT_VIGNETTE*smoothstep(0.2,0.9,dot(v,v));
    c+=(arfDither(gl_FragCoord.xy)-0.5)/255.0;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
