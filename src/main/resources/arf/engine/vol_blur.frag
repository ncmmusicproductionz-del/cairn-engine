#version 330 core
// Depth-aware blur of the half-resolution volumetric light, to hide the march dither.
in vec2 arf_UV;
uniform sampler2D src, depthTex;
uniform vec2 texel;      // of src
uniform vec2 dir;        // (1,0) then (0,1)
uniform float nearPlane, farPlane;
out vec4 fragColor;
float lin(float d){float z=d*2.0-1.0;return 2.0*nearPlane*farPlane/(farPlane+nearPlane-z*(farPlane-nearPlane));}
void main(){
    float z0=lin(texture(depthTex,arf_UV).r);
    vec4 sum=vec4(0.0);float wsum=0.0;
    for(int i=-3;i<=3;i++){
        vec2 uv=arf_UV+dir*texel*float(i)*1.5;
        float z=lin(texture(depthTex,uv).r);
        float w=exp(-float(i*i)/8.0)/(1.0+abs(z-z0)/max(z0*0.05,0.05));
        sum+=texture(src,uv)*w;wsum+=w;
    }
    fragColor=sum/max(wsum,1e-5);
}
