#version 330 core
// Toy colours: reflections and light shafts, bloom, a bright tonemap, then saturated, glossy "painted plastic".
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
    c+=texture(arf_Bloom,arf_UV).rgb*ARF_OPT_BLOOM_STRENGTH;
    c*=exp2(ARF_OPT_EXPOSURE);
    c=arfTonemapNeutral(c);
    // toys are brighter and cleaner than the world: lift the shadows a little, push saturation and contrast
    c=mix(c,1.0-(1.0-c)*(1.0-c),0.25);
    c=mix(vec3(arfLuma(c)),c,ARF_OPT_SATURATION);
    c=(c-0.5)*ARF_OPT_CONTRAST+0.5;
    // glossy highlights, like a lacquered model
    float l=arfLuma(c);
    c+=smoothstep(0.7,1.0,l)*0.08*ARF_OPT_GLOSS;
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
