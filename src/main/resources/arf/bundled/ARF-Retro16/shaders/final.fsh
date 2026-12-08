#version 330 core
// Big pixels, a limited palette with ordered dithering, optional scanlines.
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

float bayer4(vec2 p){
    ivec2 i=ivec2(mod(p,4.0));
    int m[16]=int[16](0,8,2,10,12,4,14,6,3,11,1,9,15,7,13,5);
    return (float(m[i.y*4+i.x])+0.5)/16.0-0.5;
}
vec3 quantize(vec3 c,vec2 cell){
    float dith=ARF_OPT_DITHER!=0?bayer4(cell):0.0;
#ifdef ARF_OPT_PALETTE_GAMEBOY
    float l=clamp(arfLuma(c)+dith*0.3,0.0,1.0);
    float s=floor(l*3.999);
    vec3 pal[4]=vec3[4](vec3(0.06,0.22,0.06),vec3(0.19,0.38,0.19),vec3(0.55,0.67,0.06),vec3(0.61,0.74,0.06));
    return pal[int(s)];
#elif defined(ARF_OPT_PALETTE_8BIT)
    vec3 levels=vec3(7.0,7.0,3.0);                      // 3-3-2 bits: 256 colours
    return floor(clamp(c+dith/levels,0.0,1.0)*levels+0.5)/levels;
#else
    vec3 levels=vec3(31.0);                             // 5 bits per channel, like 16-bit consoles
    return floor(clamp(c+dith*(4.0/levels),0.0,1.0)*levels+0.5)/levels;
#endif
}
void main(){
    vec2 bodyUV=arfBodyUV(arf_UV,ARF_BODY_STRENGTH);
    vec2 px=vec2(floor(float(ARF_OPT_PIXEL_HEIGHT)*arf_Aspect),float(ARF_OPT_PIXEL_HEIGHT));
    vec2 cell=floor(bodyUV*px);
    vec3 c=texture(arf_Color,(cell+0.5)/px).rgb;
    c=quantize(c,cell);
#if ARF_OPT_SCANLINES
    float row=fract(bodyUV.y*px.y);
    c*=0.82+0.18*smoothstep(0.0,0.35,row)*smoothstep(1.0,0.65,row);
#endif
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
