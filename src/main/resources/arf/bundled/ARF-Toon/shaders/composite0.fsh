#version 330 core
// Ink outlines from depth and normal edges, then tonemap and punchy colour.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/tonemap.glsl>
out vec4 fragColor;
void main(){
    vec3 c=arfTonemapNeutral(texture(arf_Color,arf_UV).rgb);
    c=mix(vec3(arfLuma(c)),c,ARF_OPT_SATURATION);
#if ARF_OPT_POSTERIZE
    c=floor(c*6.0+0.5)/6.0;
#endif
#if ARF_OPT_OUTLINES
    vec2 t=arf_TexelSize*ARF_OPT_OUTLINE_WIDTH;
    float d0=arfLinearDepth(texture(arf_Depth,arf_UV).r);
    vec3 n0=texture(arf_GNormal,arf_UV).xyz;
    float edge=0.0;
    for(int i=0;i<4;i++){
        vec2 o=i==0?vec2(t.x,0):i==1?vec2(-t.x,0):i==2?vec2(0,t.y):vec2(0,-t.y);
        float d=arfLinearDepth(texture(arf_Depth,arf_UV+o).r);
        vec3 n=texture(arf_GNormal,arf_UV+o).xyz;
        edge=max(edge,smoothstep(0.04,0.12,abs(d-d0)/max(d0,1.0)));
        edge=max(edge,smoothstep(0.25,0.6,1.0-dot(n,n0)));
    }
    edge*=1.0-smoothstep(60.0,140.0,d0);   // thin out with distance
    c=mix(c,vec3(0.05,0.04,0.06),edge);
#endif
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
