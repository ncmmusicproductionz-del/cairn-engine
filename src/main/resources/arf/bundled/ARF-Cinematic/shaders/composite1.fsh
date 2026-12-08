#version 330 core
// Bloom, exposure, tonemap and the colour grade.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/tonemap.glsl>
out vec4 fragColor;
void main(){
    vec3 c=texture(arf_Color,arf_UV).rgb+texture(arf_Bloom,arf_UV).rgb*ARF_OPT_BLOOM_STRENGTH;
    c*=exp2(ARF_OPT_EXPOSURE);
    c=arfTonemap(c,ARF_OPT_TONEMAP);
    float l=arfLuma(c);
#ifdef ARF_OPT_GRADE_TEAL_ORANGE
    c=mix(c,c*mix(vec3(0.85,1.0,1.08),vec3(1.1,1.0,0.86),smoothstep(0.15,0.75,l)),0.8);
#endif
#ifdef ARF_OPT_GRADE_BLEACH
    c=mix(c,vec3(l)*1.05,0.45);c=(c-0.5)*1.15+0.5;
#endif
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
