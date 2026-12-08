#version 330 core
// Local contrast, vibrance, reflections, light in the air, ACES.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/effects.glsl>
#include <arf/tonemap.glsl>
out vec4 fragColor;
void main(){
    vec3 c=texture(arf_Color,arf_UV).rgb;
#if ARF_OPT_SSR
    c=arfApplySSR(c,arf_UV,ARF_OPT_SSR_STRENGTH);
#endif
#if ARF_OPT_VOLUMETRIC
    c=arfApplyVolumetric(c,arf_UV,ARF_OPT_VOLUMETRIC_STRENGTH,1.0);
#endif
    if(ARF_OPT_CLARITY>0.0){
        // local contrast: the difference from a wide average around the pixel, on brightness only
        vec2 r=arf_TexelSize*7.0;
        vec3 avg=vec3(0.0);
        avg+=texture(arf_Color,arf_UV+vec2(r.x,0.0)).rgb+texture(arf_Color,arf_UV-vec2(r.x,0.0)).rgb;
        avg+=texture(arf_Color,arf_UV+vec2(0.0,r.y)).rgb+texture(arf_Color,arf_UV-vec2(0.0,r.y)).rgb;
        avg+=texture(arf_Color,arf_UV+r*0.7).rgb+texture(arf_Color,arf_UV-r*0.7).rgb;
        avg+=texture(arf_Color,arf_UV+vec2(r.x,-r.y)*0.7).rgb+texture(arf_Color,arf_UV+vec2(-r.x,r.y)*0.7).rgb;
        avg*=0.125;
        float l=arfLuma(c),la=arfLuma(avg);
        float detail=clamp(l-la,-0.25,0.25);
        float mid=1.0-abs(l-0.5)*1.6;
        c*=1.0+detail*ARF_OPT_CLARITY*2.0*max(mid,0.2)/max(l,0.05);
    }
    c+=texture(arf_Bloom,arf_UV).rgb*ARF_OPT_BLOOM_STRENGTH;
    c*=exp2(ARF_OPT_EXPOSURE);
    c=arfTonemapACES(c);
    // vibrance: dull colours gain the most
    float l=arfLuma(c);
    float sat=(max(c.r,max(c.g,c.b))-min(c.r,min(c.g,c.b)))/max(max(c.r,max(c.g,c.b)),1e-3);
    c=mix(vec3(l),c,1.0+ARF_OPT_VIBRANCE*(1.0-sat)*0.9);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
