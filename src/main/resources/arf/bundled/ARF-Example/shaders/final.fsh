#version 330 core
// Stage 3: tonemap, film grain from a pack texture, dithering. Writes the display image.
#include <arf/uniforms.glsl>
#include <arf/body.glsl>
#if ARF_OPT_BODY_FX
#define ARF_BODY_STRENGTH ARF_OPT_BODY_STRENGTH
#else
#define ARF_BODY_STRENGTH 0.0
#endif
#include <arf/common.glsl>
#include <arf/tonemap.glsl>
uniform sampler2D grainTex;   // declared in pack.json "textures"
out vec4 fragColor;
void main(){
    vec2 bodyUV=arfBodyUV(arf_UV,ARF_BODY_STRENGTH);
    vec3 c=texture(arf_Color,bodyUV).rgb;
    c=arfTonemap(c,ARF_OPT_TONEMAP);   // NEUTRAL=0, ACES=1, AGX=2 - same order as arfTonemap's modes
    float grain=texture(grainTex,gl_FragCoord.xy/256.0+vec2(arf_FrameCount%64)*0.37).r-0.5;
    c+=grain*ARF_OPT_GRAIN*(1.0-arfLuma(c));
    c+=(arfDither(gl_FragCoord.xy)-0.5)/255.0;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);   // tiredness, sickness, frost, pain, hit flash, breath
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
