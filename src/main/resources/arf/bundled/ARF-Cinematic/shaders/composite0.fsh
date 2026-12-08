#version 330 core
// Reflections and volumetric light (API 2), then a gentle depth of field: focus at the screen centre, blur
// radius from the circle of confusion. The effects go on every blur tap so out-of-focus areas keep them.
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include <arf/effects.glsl>
out vec4 fragColor;
// Circle of confusion 0..1. Everything within a wide band around the focus distance stays sharp; behind it
// the blur fades in slowly, in front of it only a little (a gentle, natural lens rather than a macro shot).
float coc(float d,float focus){
    float z=arfIsSky(d)?arf_Far:arfLinearDepth(d);
    float band=max(focus*0.45,4.0);                    // sharp zone, tiles either side of the focus
    float behind=smoothstep(band,band+max(focus*1.5,12.0),z-focus);
    float front=smoothstep(band,band+max(focus*0.8,6.0),focus-z)*0.5;
    return max(behind,front);
}
vec3 source(vec2 uv){
    vec3 c=texture(arf_Color,uv).rgb;
#if ARF_OPT_SSR
    c=arfApplySSR(c,uv,ARF_OPT_SSR_STRENGTH);
#endif
#if ARF_OPT_VOLUMETRIC
    c=arfApplyVolumetric(c,uv,ARF_OPT_VOLUMETRIC_STRENGTH,1.0);
#endif
    return c;
}
void main(){
    vec3 c=source(arf_UV);
#if ARF_OPT_DOF
    // focus distance: average of a few depth taps around the centre
    float f=0.0;
    for(int i=0;i<5;i++){vec2 o=vec2(float(i%3)-1.0,float(i/3)-0.5)*0.02;f+=arfLinearDepth(texture(arf_Depth,vec2(0.5)+o).r);}
    float focus=min(f/5.0,arf_Far*0.5);
    float d=texture(arf_Depth,arf_UV).r;
    float r=coc(d,focus)*ARF_OPT_DOF_STRENGTH*4.0*(arf_ScreenSize.y/1080.0);   // pixels, same look at any resolution
    if(r>0.5){
        vec3 sum=c;float w=1.0;
        for(int i=0;i<24;i++){
            float a=float(i)*2.39996,rr=sqrt((float(i)+0.5)/24.0)*r;
            vec2 uv=arf_UV+vec2(cos(a),sin(a))*rr*arf_TexelSize;
            float sd=texture(arf_Depth,uv).r;
            float sw=coc(sd,focus)>=coc(d,focus)*0.5?1.0:0.3;   // keep sharp foreground from bleeding
            sum+=source(uv)*sw;w+=sw;
        }
        c=sum/w;
    }
#endif
    fragColor=vec4(c,1.0);
}
