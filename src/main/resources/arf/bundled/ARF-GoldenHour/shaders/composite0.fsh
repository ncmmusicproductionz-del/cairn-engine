#version 330 core
// God rays: blur the bright, unblocked sky toward the sun's screen position (half resolution, aux0).
// arf:target aux0
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
out vec4 rays;
void main(){
#if ARF_OPT_GODRAYS
    vec4 sun=arfProject(arf_CameraPos+arf_SunDir*500.0);
    float facing=dot(arf_CameraDir,arf_SunDir);
    if(sun.w<=0.0||facing<0.0||arf_DayFactor<0.05){rays=vec4(0.0);return;}
    vec2 delta=(sun.xy-arf_UV)/48.0;
    vec2 uv=arf_UV;float sum=0.0,decay=1.0;
    float jitter=arfNoise(gl_FragCoord.xy).r;
    uv+=delta*jitter;
    for(int i=0;i<48;i++){
        uv+=delta;
        if(any(lessThan(uv,vec2(0)))||any(greaterThan(uv,vec2(1))))break;
        float open=arfIsSky(texture(arf_Depth,uv).r)?1.0:0.0;
        sum+=open*decay;decay*=0.965;
    }
    float glow=sum/48.0*smoothstep(0.0,0.6,facing)*arf_DayFactor*(1.0-arf_CloudCover*0.7);
    rays=vec4(vec3(glow),1.0);
#else
    rays=vec4(0.0);
#endif
}
