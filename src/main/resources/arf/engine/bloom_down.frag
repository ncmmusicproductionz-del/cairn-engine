#version 330 core
// 13-tap downsample (Jimenez 2014).
in vec2 arf_UV;
uniform sampler2D src;
uniform vec2 texel;
out vec4 fragColor;
vec3 S(vec2 o){return texture(src,arf_UV+o*texel).rgb;}
void main(){
    vec3 a=S(vec2(-2,-2)),b=S(vec2(0,-2)),c=S(vec2(2,-2)),d=S(vec2(-1,-1)),e=S(vec2(1,-1));
    vec3 f=S(vec2(-2,0)),g=S(vec2(0,0)),h=S(vec2(2,0)),i=S(vec2(-1,1)),j=S(vec2(1,1));
    vec3 k=S(vec2(-2,2)),l=S(vec2(0,2)),m=S(vec2(2,2));
    vec3 o=(d+e+i+j)*0.125+(a+c+k+m)*0.03125+(b+f+h+l)*0.0625+g*0.125;
    fragColor=vec4(o,1.0);
}
