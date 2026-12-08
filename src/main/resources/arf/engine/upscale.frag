#version 330 core
// ARF render scale: Catmull-Rom upscale of PZ3D's lower-resolution 3D image to the window, then
// contrast-adaptive sharpening (in the spirit of AMD FidelityFX CAS) so it stays crisp.
in vec2 arf_UV;
uniform sampler2D src;
uniform vec2 srcSize, dstTexel;
uniform float sharpen;
out vec4 fragColor;
vec3 catmull(vec2 uv){
    vec2 p=uv*srcSize-0.5,f=fract(p),i=floor(p);
    vec2 w0=f*(-0.5+f*(1.0-0.5*f)),w1=1.0+f*f*(-2.5+1.5*f),w2=f*(0.5+f*(2.0-1.5*f)),w3=f*f*(-0.5+0.5*f);
    vec2 w12=w1+w2,o12=w2/w12;
    vec2 t0=(i-0.5)/srcSize,t3=(i+2.5)/srcSize,t12=(i+0.5+o12)/srcSize;
    vec3 r=texture(src,vec2(t12.x,t0.y)).rgb*w12.x*w0.y
         +texture(src,vec2(t0.x,t12.y)).rgb*w0.x*w12.y
         +texture(src,t12).rgb*w12.x*w12.y
         +texture(src,vec2(t3.x,t12.y)).rgb*w3.x*w12.y
         +texture(src,vec2(t12.x,t3.y)).rgb*w12.x*w3.y;
    float ws=w12.x*w0.y+w0.x*w12.y+w12.x*w12.y+w3.x*w12.y+w12.x*w3.y;
    return max(r/ws,vec3(0.0));
}
void main(){
    vec3 c=catmull(arf_UV);
    if(sharpen>0.0){
        vec3 n=catmull(arf_UV+vec2(0,dstTexel.y)),s=catmull(arf_UV-vec2(0,dstTexel.y));
        vec3 e=catmull(arf_UV+vec2(dstTexel.x,0)),w=catmull(arf_UV-vec2(dstTexel.x,0));
        vec3 mn=min(c,min(min(n,s),min(e,w))),mx=max(c,max(max(n,s),max(e,w)));
        vec3 amp=sqrt(clamp(min(mn,1.0-mx)/max(mx,1e-4),0.0,1.0));
        vec3 wgt=-amp*mix(0.08,0.2,sharpen);
        c=clamp((c+(n+s+e+w)*wgt)/(1.0+4.0*wgt),0.0,1.0);
    }
    fragColor=vec4(c,1.0);
}
