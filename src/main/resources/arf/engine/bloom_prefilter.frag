#version 330 core
// Bright-pass with a soft knee, 13-tap downsample with Karis average (no fireflies).
in vec2 arf_UV;
uniform sampler2D src;
uniform vec2 texel;      // of src
uniform float threshold; // HDR level where bloom starts
out vec4 fragColor;
float L(vec3 c){return dot(c,vec3(0.2126,0.7152,0.0722));}
vec3 knee(vec3 c){float b=max(c.r,max(c.g,c.b));float k=threshold*0.5;float s=clamp(b-threshold+k,0.0,2.0*k);s=s*s/(4.0*k+1e-4);return c*max(s,b-threshold)/max(b,1e-4);}
vec3 S(vec2 o){return min(texture(src,arf_UV+o*texel).rgb,vec3(64.0));}
void main(){
    vec3 a=S(vec2(-2,-2)),b=S(vec2(0,-2)),c=S(vec2(2,-2)),d=S(vec2(-1,-1)),e=S(vec2(1,-1));
    vec3 f=S(vec2(-2,0)),g=S(vec2(0,0)),h=S(vec2(2,0)),i=S(vec2(-1,1)),j=S(vec2(1,1));
    vec3 k=S(vec2(-2,2)),l=S(vec2(0,2)),m=S(vec2(2,2));
    vec3 g0=(d+e+i+j)*0.25,g1=(a+b+g+f)*0.25,g2=(b+c+h+g)*0.25,g3=(f+g+l+k)*0.25,g4=(g+h+m+l)*0.25;
    float w0=1.0/(1.0+L(g0)),w1=1.0/(1.0+L(g1)),w2=1.0/(1.0+L(g2)),w3=1.0/(1.0+L(g3)),w4=1.0/(1.0+L(g4));
    vec3 o=(g0*w0*0.5+(g1*w1+g2*w2+g3*w3+g4*w4)*0.125)/(w0*0.5+(w1+w2+w3+w4)*0.125);
    fragColor=vec4(knee(o),1.0);
}
