#version 330 core
// Stage 1: ambient occlusion from depth + reconstructed normals, written to aux0 (half resolution).
// arf:target aux0
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
out vec4 aoOut;
void main(){
#if ARF_OPT_AO
    float depth=texture(arf_Depth,arf_UV).r;
    if(arfIsSky(depth)){aoOut=vec4(1.0);return;}
    vec3 p=arfWorldPos(arf_UV,depth);
    vec3 n=texture(arf_GNormal,arf_UV).xyz;
    float radius=0.6,occlusion=0.0;
    vec4 rnd=arfNoise(gl_FragCoord.xy);
    for(int i=0;i<ARF_OPT_AO_SAMPLES;i++){
        float a=(float(i)+rnd.x)*2.39996;              // golden angle spiral
        float r=sqrt((float(i)+0.5)/float(ARF_OPT_AO_SAMPLES))*radius;
        vec3 t=normalize(cross(n,abs(n.z)<0.9?vec3(0,0,1):vec3(1,0,0))),b=cross(n,t);
        vec3 s=p+(t*cos(a)+b*sin(a))*r+n*0.08;
        vec4 q=arfProject(s);
        if(q.w<=0.0||any(lessThan(q.xy,vec2(0)))||any(greaterThan(q.xy,vec2(1))))continue;
        float sceneDepth=arfLinearDepth(texture(arf_Depth,q.xy).r);
        float sampleDepth=arfLinearDepth(q.z);
        float range=smoothstep(0.0,1.0,radius/abs(sceneDepth-sampleDepth+1e-4));
        occlusion+=(sceneDepth<sampleDepth-0.02?1.0:0.0)*range;
    }
    aoOut=vec4(1.0-occlusion/float(ARF_OPT_AO_SAMPLES)*0.8);
#else
    aoOut=vec4(1.0);
#endif
}
