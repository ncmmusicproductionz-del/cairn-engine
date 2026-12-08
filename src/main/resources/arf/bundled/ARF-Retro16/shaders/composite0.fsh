#version 330 core
// Bright, clean game colours before the pixels are made, with optional ink outlines.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/tonemap.glsl>
out vec4 fragColor;
void main(){
    vec3 c=texture(arf_Color,arf_UV).rgb+texture(arf_Bloom,arf_UV).rgb*0.25;
    c=arfTonemapNeutral(c*exp2(ARF_OPT_EXPOSURE));
    c=mix(vec3(arfLuma(c)),c,ARF_OPT_SATURATION);
#if ARF_OPT_OUTLINES
    // outlines measured at the size of one big pixel, so they come out one retro pixel wide
    vec2 t=1.0/vec2(float(ARF_OPT_PIXEL_HEIGHT)*arf_Aspect,float(ARF_OPT_PIXEL_HEIGHT));
    float d0=arfLinearDepth(texture(arf_Depth,arf_UV).r);
    vec3 n0=texture(arf_GNormal,arf_UV).xyz;
    float edge=0.0;
    for(int i=0;i<4;i++){
        vec2 o=i==0?vec2(t.x,0):i==1?vec2(-t.x,0):i==2?vec2(0,t.y):vec2(0,-t.y);
        float d=arfLinearDepth(texture(arf_Depth,arf_UV+o).r);
        edge=max(edge,smoothstep(0.05,0.15,abs(d-d0)/max(d0,1.0)));
        edge=max(edge,smoothstep(0.3,0.7,1.0-dot(texture(arf_GNormal,arf_UV+o).xyz,n0)));
    }
    c=mix(c,c*0.25,edge*(1.0-smoothstep(80.0,160.0,d0)));
#endif
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
