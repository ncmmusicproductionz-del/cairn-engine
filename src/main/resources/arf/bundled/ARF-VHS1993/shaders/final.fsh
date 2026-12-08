#version 330 core
// Low-resolution tape: YIQ colour bleed, scanlines, noise, wobble, tracking, CRT curve.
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
#ifdef ARF_OPT_RESOLUTION_240p
const float LINES=240.0;
#elif defined(ARF_OPT_RESOLUTION_360p)
const float LINES=360.0;
#else
const float LINES=480.0;
#endif
vec3 toYIQ(vec3 c){return mat3(0.299,0.596,0.211,0.587,-0.274,-0.523,0.114,-0.322,0.312)*c;}
vec3 toRGB(vec3 y){return mat3(1.0,1.0,1.0,0.956,-0.272,-1.106,0.621,-0.647,1.703)*y;}
void main(){
    vec2 bodyUV=arfBodyUV(arf_UV,ARF_BODY_STRENGTH);
    vec2 uv=bodyUV;
#if ARF_OPT_CURVE
    vec2 cc=uv*2.0-1.0;cc*=1.0+dot(cc,cc)*0.06;uv=cc*0.5+0.5;
    if(any(lessThan(uv,vec2(0)))||any(greaterThan(uv,vec2(1)))){fragColor=vec4(0,0,0,1);return;}
#endif
    float line=floor(uv.y*LINES);
    float t=arf_Time;
    uv.x+=(arfValueNoise(vec2(line*0.05,t*3.0))-0.5)*0.004*ARF_OPT_WOBBLE;
#if ARF_OPT_TRACKING
    float band=fract(t*0.07);float dist=abs(uv.y-band);
    uv.x+=smoothstep(0.03,0.0,dist)*(arfHash12(vec2(line,floor(t*30.0)))-0.5)*0.03;
#endif
    vec2 px=vec2(LINES*arf_Aspect,LINES);
    vec2 q=(floor(uv*px)+0.5)/px;
    vec3 yiq=toYIQ(texture(arf_Color,vec2(uv.x,q.y)).rgb);
    // chroma is smeared sideways much more than brightness
    vec2 chroma=vec2(0.0);float w=0.0;
    for(int i=-4;i<=4;i++){float k=exp(-float(i*i)/8.0);chroma+=toYIQ(texture(arf_Color,vec2(uv.x+float(i)*0.004*ARF_OPT_CHROMA_BLEED+0.002*ARF_OPT_CHROMA_BLEED,q.y)).rgb).yz*k;w+=k;}
    yiq.yz=mix(yiq.yz,chroma/w,ARF_OPT_CHROMA_BLEED);
    vec3 c=toRGB(yiq);
    c*=1.0-ARF_OPT_SCANLINES*0.5*(0.5+0.5*cos(uv.y*LINES*6.28318));
    float n=arfHash12(vec2(floor(uv.x*px.x*0.5),line)+floor(t*24.0)*17.0);
    c+=(n-0.5)*ARF_OPT_NOISE*0.25;
#if ARF_OPT_TRACKING
    c+=smoothstep(0.012,0.0,dist)*n*0.5;
#endif
    vec2 v=bodyUV-0.5;c*=1.0-dot(v,v)*0.6;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);   // tiredness, sickness, frost, pain, hit flash, breath
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
