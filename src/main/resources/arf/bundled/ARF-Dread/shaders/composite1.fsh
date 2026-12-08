#version 330 core
// Tonemap, drained colour and tint.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/tonemap.glsl>
out vec4 fragColor;
void main(){
    vec3 c=arfTonemapReinhard(texture(arf_Color,arf_UV).rgb+texture(arf_Bloom,arf_UV).rgb*0.3);
    float l=arfLuma(c);
    c=mix(c,vec3(l),ARF_OPT_DESATURATE);
#ifdef ARF_OPT_TINT_GREEN
    c*=vec3(0.92,1.04,0.9);
#endif
#ifdef ARF_OPT_TINT_BLUE
    c*=vec3(0.88,0.97,1.1);
#endif
#ifdef ARF_OPT_TINT_SEPIA
    c=mix(c,vec3(l)*vec3(1.1,0.95,0.75),0.6);
#endif
    c=(c-0.5)*1.08+0.5;
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
