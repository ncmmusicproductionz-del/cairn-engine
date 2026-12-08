#version 330 core
// ARF Default - FXAA (3.11 style), vignette, status effects, dithering. Runs on display colours (0..1).
// When a pack has no final.fsh this stage runs after the pack's composites - it does not tonemap.
#include <arf/uniforms.glsl>
#include <arf/body.glsl>
#if ARF_OPT_BODY_FX
#define ARF_BODY_STRENGTH ARF_OPT_BODY_STRENGTH
#else
#define ARF_BODY_STRENGTH 0.0
#endif
#include <arf/common.glsl>
out vec4 fragColor;
float L(vec2 uv){return sqrt(arfLuma(clamp(texture(arf_Color,uv).rgb,0.0,1.0)));}
vec3 fxaa(vec2 uv){
    vec2 px=arf_TexelSize;
    vec3 m=texture(arf_Color,uv).rgb;
    float lN=L(uv+vec2(0,px.y)),lS=L(uv-vec2(0,px.y));
    float lE=L(uv+vec2(px.x,0)),lW=L(uv-vec2(px.x,0));
    float lM=sqrt(arfLuma(clamp(m,0.0,1.0)));
    float lo=min(lM,min(min(lN,lS),min(lE,lW))),hi=max(lM,max(max(lN,lS),max(lE,lW)));
    float range=hi-lo;
    if(range<max(0.0312,hi*0.125))return m;
    float lNW=L(uv+vec2(-px.x,px.y)),lNE=L(uv+px);
    float lSW=L(uv-px),lSE=L(uv+vec2(px.x,-px.y));
    float edgeH=abs(lNW+lNE-2.0*lN)+2.0*abs(lW+lE-2.0*lM)+abs(lSW+lSE-2.0*lS);
    float edgeV=abs(lNW+lSW-2.0*lW)+2.0*abs(lN+lS-2.0*lM)+abs(lNE+lSE-2.0*lE);
    bool horizontal=edgeH>=edgeV;
    float l1=horizontal?lS:lW,l2=horizontal?lN:lE;
    float g1=abs(l1-lM),g2=abs(l2-lM);
    float stepLen=horizontal?px.y:px.x;
    float lEdge;
    if(g1>=g2){stepLen=-stepLen;lEdge=0.5*(l1+lM);}else lEdge=0.5*(l2+lM);
    float gScaled=0.25*max(g1,g2);
    vec2 cur=uv;if(horizontal)cur.y+=stepLen*0.5;else cur.x+=stepLen*0.5;
    vec2 off=horizontal?vec2(px.x,0):vec2(0,px.y);
    vec2 u1=cur-off,u2=cur+off;
    float e1=L(u1)-lEdge,e2=L(u2)-lEdge;
    bool d1=abs(e1)>=gScaled,d2=abs(e2)>=gScaled;
    const float Q[10]=float[10](1.0,1.0,1.0,1.0,1.5,2.0,2.0,2.0,4.0,8.0);
    for(int i=0;i<10&&!(d1&&d2);i++){
        if(!d1){u1-=off*Q[i];e1=L(u1)-lEdge;d1=abs(e1)>=gScaled;}
        if(!d2){u2+=off*Q[i];e2=L(u2)-lEdge;d2=abs(e2)>=gScaled;}
    }
    float dist1=horizontal?uv.x-u1.x:uv.y-u1.y,dist2=horizontal?u2.x-uv.x:u2.y-uv.y;
    bool closer1=dist1<dist2;float dist=min(dist1,dist2),total=dist1+dist2;
    bool centreSmaller=lM<lEdge;
    bool correct=((closer1?e1:e2)<0.0)!=centreSmaller;
    float edgeOffset=correct?0.5-dist/total:0.0;
    float sub=clamp(abs((2.0*(lN+lS+lE+lW)+lNW+lNE+lSW+lSE)/12.0-lM)/range,0.0,1.0);
    sub=smoothstep(0.0,1.0,sub);sub=sub*sub*0.75;
    float offset=max(edgeOffset,sub);
    vec2 f=uv;if(horizontal)f.y+=offset*stepLen;else f.x+=offset*stepLen;
    return texture(arf_Color,f).rgb;
}
void main(){
    vec2 bodyUV=arfBodyUV(arf_UV,ARF_BODY_STRENGTH);
    vec2 uv=bodyUV;
#if ARF_OPT_FXAA
    vec3 c=fxaa(uv);
#else
    vec3 c=texture(arf_Color,uv).rgb;
#endif
    vec2 d=uv-0.5;d.x*=arf_Aspect;
    float edge=dot(d,d);
    c*=1.0-ARF_OPT_VIGNETTE*smoothstep(0.1,0.9,edge);
#if ARF_OPT_STATUS_EFFECTS
    float pulse=arf_Panic*(0.6+0.4*sin(arf_Time*6.0));
    c=mix(c,c*vec3(0.55,0.35,0.35),pulse*smoothstep(0.15,0.75,edge)*0.8);
#endif
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);   // tiredness, sickness, frost, pain, hit flash, breath
    c+=(arfDither(gl_FragCoord.xy)-0.5)/255.0;
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
