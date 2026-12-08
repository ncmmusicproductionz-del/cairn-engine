#version 330 core
// World-space normals from depth: per axis, use the neighbour on the side with the smaller depth step,
// so edges between objects do not smear.
in vec2 arf_UV;
uniform sampler2D depthTex;
uniform mat4 invViewProj;
uniform vec3 cameraPos;
uniform vec2 texel;
out vec4 fragColor;
vec3 P(vec2 uv,float d){vec4 p=invViewProj*vec4(vec3(uv,d)*2.0-1.0,1.0);return p.xyz/p.w;}
void main(){
    float d=texture(depthTex,arf_UV).r;
    if(d>=0.999999){fragColor=vec4(0.0);return;}
    float dl=texture(depthTex,arf_UV-vec2(texel.x,0)).r,dr=texture(depthTex,arf_UV+vec2(texel.x,0)).r;
    float dd=texture(depthTex,arf_UV-vec2(0,texel.y)).r,du=texture(depthTex,arf_UV+vec2(0,texel.y)).r;
    vec3 c=P(arf_UV,d);
    vec3 dx=abs(dl-d)<abs(dr-d)?c-P(arf_UV-vec2(texel.x,0),dl):P(arf_UV+vec2(texel.x,0),dr)-c;
    vec3 dy=abs(dd-d)<abs(du-d)?c-P(arf_UV-vec2(0,texel.y),dd):P(arf_UV+vec2(0,texel.y),du)-c;
    vec3 n=cross(dx,dy);
    float len=length(n);
    if(len<1e-12){fragColor=vec4(0,0,1,1);return;}
    n/=len;
    if(dot(n,cameraPos-c)<0.0)n=-n;
    fragColor=vec4(n,1.0);
}
