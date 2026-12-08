#version 330 core
// 3x3 tent upsample, added onto the next larger level (blending is additive).
in vec2 arf_UV;
uniform sampler2D src;
uniform vec2 texel;
uniform float radius;
out vec4 fragColor;
vec3 S(vec2 o){return texture(src,arf_UV+o*texel*radius).rgb;}
void main(){
    vec3 o=S(vec2(-1,-1))+S(vec2(1,-1))+S(vec2(-1,1))+S(vec2(1,1))
          +2.0*(S(vec2(0,-1))+S(vec2(-1,0))+S(vec2(1,0))+S(vec2(0,1)))+4.0*S(vec2(0,0));
    fragColor=vec4(o/16.0,1.0);
}
