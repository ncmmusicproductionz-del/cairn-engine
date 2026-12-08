#version 330 core
// Fisheye lens, edge fringing, compression blocks, sensor noise, and the REC / time overlay.
#include <arf/uniforms.glsl>
#include <arf/body.glsl>
#if ARF_OPT_BODY_FX
#define ARF_BODY_STRENGTH ARF_OPT_BODY_STRENGTH
#else
#define ARF_BODY_STRENGTH 0.0
#endif
#include <arf/common.glsl>
#include <arf/noise.glsl>
out vec4 fragColor;

// 3x5 pixel font, one int per glyph (bit row*3+col, row 0 at the top)
int glyphBits(int ch){
    if(ch<10){
        int d[10]=int[10](31599,29850,29671,31207,18925,31183,31695,18727,31727,31215);
        return d[ch];
    }
    if(ch==10)return 1040;   // :
    if(ch==11)return 23275;   // R
    if(ch==12)return 29391;   // E
    if(ch==13)return 29263;   // C
    if(ch==14)return 15211;   // D
    if(ch==15)return 23530;   // A
    if(ch==16)return 9389;   // Y
    return 0;
}
// "DAY 12  14:05:33" from the game clock
int stampChar(int i,int day,int hh,int mm,int ss){
    if(i==0)return 14;if(i==1)return 15;if(i==2)return 16;if(i==3)return -1;
    if(i==4)return (day/100)%10==0?-1:(day/100)%10;
    if(i==5)return (day/10)%10==0&&day<100?-1:(day/10)%10;
    if(i==6)return day%10;
    if(i==7||i==8)return -1;
    if(i==9)return hh/10;if(i==10)return hh%10;if(i==11)return 10;
    if(i==12)return mm/10;if(i==13)return mm%10;if(i==14)return 10;
    if(i==15)return ss/10;if(i==16)return ss%10;
    return -1;
}
// draws text with its top-left corner at "origin" (pixels); "px" = size of one font pixel
float text(vec2 frag,vec2 origin,float px,int which,int day,int hh,int mm,int ss){
    vec2 p=(frag-origin)/px;p.y=-p.y;                  // font space, y down
    if(p.x<0.0||p.y<0.0||p.y>=5.0)return 0.0;
    int cell=int(floor(p.x/4.0));
    float cx=p.x-float(cell)*4.0;
    if(cx>=3.0)return 0.0;
    int ch=which==0?(cell==0?11:cell==1?12:cell==2?13:-1):stampChar(cell,day,hh,mm,ss);
    if(ch<0)return 0.0;
    int bit=int(floor(p.y))*3+int(floor(cx));
    return float((glyphBits(ch)>>bit)&1);
}
void main(){
    vec2 bodyUV=arfBodyUV(arf_UV,ARF_BODY_STRENGTH);
    // fisheye: barrel distortion, zoomed so the corners stay filled
    vec2 p=bodyUV*2.0-1.0;p.x*=arf_Aspect;
    float r2=dot(p,p);
    float k=ARF_OPT_FISHEYE*0.18;
    vec2 q=p*(1.0+k*r2)/(1.0+k*(1.0+arf_Aspect*arf_Aspect));
    q.x/=arf_Aspect;vec2 uv=q*0.5+0.5;
    // compression: snap colour detail to 8x8 blocks a little (luma stays sharper than chroma)
    vec2 blk=arf_ScreenSize/(8.0*max(arf_ScreenSize.y/1080.0,0.5));
    vec2 buv=(floor(uv*blk)+0.5)/blk;
    vec3 c=texture(arf_Color,uv).rgb;
    vec3 cb=texture(arf_Color,buv).rgb;
    float l=arfLuma(c);
    c=mix(c,cb-arfLuma(cb)+l,ARF_OPT_COMPRESSION*0.6);
    // purple-green fringing at the edges of the lens
    vec2 f=(uv-0.5)*r2*0.004*ARF_OPT_FISHEYE;
    c.r=mix(c.r,texture(arf_Color,uv+f).r,0.8);c.b=mix(c.b,texture(arf_Color,uv-f).b,0.8);
    // sharpening halo typical of these cameras
    vec3 blur=(texture(arf_Color,uv+vec2(arf_TexelSize.x,0)).rgb+texture(arf_Color,uv-vec2(arf_TexelSize.x,0)).rgb+texture(arf_Color,uv+vec2(0,arf_TexelSize.y)).rgb+texture(arf_Color,uv-vec2(0,arf_TexelSize.y)).rgb)*0.25;
    c+=(c-blur)*0.8;
    // sensor noise, stronger in the dark and at night
    float n=arfHash12(gl_FragCoord.xy+fract(arf_Time*13.0)*vec2(1733.0,911.0))-0.5;
    c+=n*ARF_OPT_NOISE*mix(0.12,0.04,arf_DayFactor)*(1.2-arfLuma(c));
    // dark lens edge (r2 normalised so the corners are 1)
    c*=1.0-smoothstep(0.35,1.0,r2/(1.0+arf_Aspect*arf_Aspect))*0.55;
#if ARF_OPT_OVERLAY
    float px=max(2.0,floor(arf_ScreenSize.y/200.0));
    vec2 frag=gl_FragCoord.xy;
    float top=arf_ScreenSize.y-px*4.0;
    // blinking red dot + REC (top left)
    vec2 dot0=vec2(px*6.0,top-px*2.5);
    float on=step(0.5,fract(arf_Time*0.8));
    float dotMask=smoothstep(px*2.2,px*1.6,length(frag-dot0))*on;
    c=mix(c,vec3(0.95,0.1,0.08),dotMask);
    float hr=arf_GameTime;int hh=int(hr);float mf=fract(hr)*60.0;int mm=int(mf);int ss=int(fract(mf)*60.0);
    float t1=text(frag,vec2(px*10.0,top),px,0,0,0,0,0);
    float t2=text(frag,vec2(arf_ScreenSize.x-px*(17.0*4.0+4.0),px*9.0),px,1,arf_Day+1,hh,mm,ss);
    // text with a dark outline so it reads on any background
    float sh=max(text(frag+vec2(-px*0.5,px*0.5),vec2(px*10.0,top),px,0,0,0,0,0),text(frag+vec2(-px*0.5,px*0.5),vec2(arf_ScreenSize.x-px*(17.0*4.0+4.0),px*9.0),px,1,arf_Day+1,hh,mm,ss));
    c=mix(c,vec3(0.0),sh*0.6);
    c=mix(c,vec3(1.0,0.97,0.9),max(t1,t2)*0.95);
#endif
    c+=(arfDither(gl_FragCoord.xy)-0.5)/255.0;
    c=arfBodyColor(c,bodyUV,ARF_BODY_STRENGTH);
    fragColor=vec4(clamp(c,0.0,1.0),1.0);
}
