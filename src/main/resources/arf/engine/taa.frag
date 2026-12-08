#version 330 core
// ARF engine pass: temporal anti-aliasing. Reprojects last frame's result with the camera (depth-based
// motion), clamps it to this frame's neighbourhood so moving things do not ghost, and blends.
in vec2 arf_UV;
uniform sampler2D cur, hist, depthTex;
uniform mat4 invViewProj, prevViewProj;
uniform vec2 texel, jitterUV;
uniform float feedback, sharpen;
uniform int reset;
out vec4 fragColor;
vec3 toYCoCg(vec3 c){return vec3(dot(c,vec3(0.25,0.5,0.25)),dot(c,vec3(0.5,0.0,-0.5)),dot(c,vec3(-0.25,0.5,-0.25)));}
vec3 fromYCoCg(vec3 c){return vec3(c.x+c.y-c.z,c.x+c.z,c.x-c.y-c.z);}
void main(){
    // nearest depth of the 3x3 block: edges take the foreground's motion
    float d=1.0;vec2 duv=arf_UV;
    for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
        vec2 o=arf_UV+vec2(x,y)*texel;float s=texture(depthTex,o).r;
        if(s<d){d=s;duv=o;}
    }
    vec4 w=invViewProj*vec4(vec3(duv,min(d,0.99999))*2.0-1.0,1.0);w/=w.w;
    vec4 pc=prevViewProj*vec4(w.xyz,1.0);
    vec2 prevUV=pc.xy/pc.w*0.5+0.5+(arf_UV-duv);
    // this frame, with the jitter taken back out
    vec2 cuv=arf_UV-jitterUV;
    vec3 c=texture(cur,cuv).rgb;
    vec3 mn=vec3(1e9),mx=vec3(-1e9),m1=vec3(0.0),m2=vec3(0.0);
    vec3 cross4=vec3(0.0);
    for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
        vec3 s=texture(cur,cuv+vec2(x,y)*texel).rgb;
        if(abs(x)+abs(y)==1)cross4+=s;
        vec3 q=toYCoCg(s);mn=min(mn,q);mx=max(mx,q);m1+=q;m2+=q*q;
    }
    // light sharpening of the current frame (TAA softens a little)
    c=max(c+(c-cross4*0.25)*sharpen*0.6,vec3(0.0));
    if(reset!=0||any(lessThan(prevUV,vec2(0.0)))||any(greaterThan(prevUV,vec2(1.0)))){fragColor=vec4(c,1.0);return;}
    // variance clipping
    vec3 mean=m1/9.0,sd=sqrt(max(m2/9.0-mean*mean,vec3(0.0)));
    vec3 lo=max(mn,mean-sd*1.25),hi=min(mx,mean+sd*1.25);
    vec3 h=toYCoCg(texture(hist,prevUV).rgb);
    vec3 center=0.5*(lo+hi),ext=max(0.5*(hi-lo),vec3(1e-4));
    vec3 v=h-center;vec3 a=abs(v/ext);float m=max(a.x,max(a.y,a.z));
    if(m>1.0)h=center+v/m;
    vec3 hc=fromYCoCg(h);
    // less history when the image moves a lot (less smearing)
    float speed=length((arf_UV-prevUV)/texel);
    float fb=mix(feedback,feedback*0.75,clamp(speed/24.0,0.0,1.0));
    // luminance weighting keeps highlights from flickering
    float wc=(1.0-fb)/(1.0+dot(c,vec3(0.2126,0.7152,0.0722)));
    float wh=fb/(1.0+dot(hc,vec3(0.2126,0.7152,0.0722)));
    fragColor=vec4((c*wc+hc*wh)/(wc+wh),1.0);
}
