#version 330 core
// Tonemap to display colours and soften like an old camcorder.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/tonemap.glsl>
out vec4 fragColor;
void main(){
    vec3 c=arfTonemapNeutral(texture(arf_Color,arf_UV).rgb+texture(arf_Bloom,arf_UV).rgb*0.4);
    c=mix(vec3(arfLuma(c)),c,0.85);
    c=c*0.92+0.04;   // lifted blacks, clipped whites
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
