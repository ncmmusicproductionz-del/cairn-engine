#version 330 core
// ARF engine pass: screen-space reflections (arf_SSR).
// Which pixels reflect: up-facing surfaces that are wet (outdoors in rain, with puddles from world-space
// noise), plus an optional dry gloss on every floor. Rays march through the depth buffer in world space.
// Output: rgb = reflected colour (HDR), a = how much of it the surface shows (0 = no reflection).
in vec2 arf_UV;
uniform sampler2D sceneTex, depthTex, normalTex, encTex;
uniform mat4 viewProj, invViewProj;
uniform vec3 cameraPos, worldOrigin, encOrigin, encSize, skyColor;
uniform int encOn, steps;
uniform float wetness, rain, dry, puddles, maxDist, thickness, nearPlane, farPlane, time;
out vec4 fragColor;

float hash12(vec2 p){vec3 p3=fract(vec3(p.xyx)*0.1031);p3+=dot(p3,p3.yzx+33.33);return fract((p3.x+p3.y)*p3.z);}
float vnoise(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.0-2.0*f);
    return mix(mix(hash12(i),hash12(i+vec2(1,0)),f.x),mix(hash12(i+vec2(0,1)),hash12(i+vec2(1,1)),f.x),f.y);}
vec3 P(vec2 uv,float d){vec4 p=invViewProj*vec4(vec3(uv,d)*2.0-1.0,1.0);return p.xyz/p.w;}
float linearDepth(float d){float z=d*2.0-1.0;return 2.0*nearPlane*farPlane/(farPlane+nearPlane-z*(farPlane-nearPlane));}
// 1 = outdoors, 0 = under a roof (PZ3D's enclosure field, as lights.glsl reads it)
float exterior(vec3 p){
    if(encOn==0)return 1.0;
    vec3 q=p+vec3(0,0,0.1)-encOrigin;
    if(any(lessThan(q,vec3(0)))||any(greaterThanEqual(q,encSize)))return 1.0;
    ivec3 size=ivec3(round(encSize/vec3(1,1,2.44949)));
    ivec3 c=ivec3(floor(q/vec3(1,1,2.44949)));
    return texelFetch(encTex,ivec2(c.x+(c.z%8)*size.x,c.y+(c.z/8)*size.y),0).r>0.5?1.0:0.0;
}

void main(){
    float d=texture(depthTex,arf_UV).r;
    if(d>=0.999999){fragColor=vec4(0.0);return;}
    vec4 nn=texture(normalTex,arf_UV);
    vec3 n=nn.xyz;
    float up=smoothstep(0.82,0.96,n.z)*nn.w;
    if(up<=0.0){fragColor=vec4(0.0);return;}
    vec3 p=P(arf_UV,d);
    float ext=exterior(p);
    vec2 w=p.xy+worldOrigin.xy;
    float pn=vnoise(w*0.17)*0.65+vnoise(w*0.53+7.3)*0.35;
    float puddle=smoothstep(0.76-0.20*wetness,0.84-0.18*wetness,pn)*puddles;
    float wet=wetness*ext;
    // No material IDs: tell plants (grass, leaves, moss - green through yellow-green, also the pale and
    // dry grass of the game's blend tiles) from roads, concrete and floors by hue and saturation.
    // Plants get puddles but never a sheen; before, pale grass counted as "not a plant" and shone white.
    vec3 sc=texture(sceneTex,arf_UV).rgb;
    float mx=max(sc.r,max(sc.g,sc.b)),mn=min(sc.r,min(sc.g,sc.b)),ch=mx-mn;
    float hue=0.0;
    if(ch>1e-4){
        if(mx==sc.r)hue=mod((sc.g-sc.b)/ch,6.0);
        else if(mx==sc.g)hue=(sc.b-sc.r)/ch+2.0;
        else hue=(sc.r-sc.g)/ch+4.0;
        hue*=60.0;
    }
    float sat=ch/max(mx,1e-3);
    float veg=smoothstep(38.0,55.0,hue)*(1.0-smoothstep(165.0,190.0,hue))*smoothstep(0.10,0.22,sat)*step(0.04,mx);
    wet*=mix(1.0,0.15+0.85*puddle,veg);
    float amount=max(dry*(1.0-veg),wet*(0.30+0.70*puddle))*up;
    if(amount<0.004){fragColor=vec4(0.0);return;}

    // rain ripples on puddles
    if(rain>0.0&&ext>0.5){
        vec2 rp=w*3.0;
        float r1=vnoise(rp+vec2(time*1.7,0.0)),r2=vnoise(rp*1.7-vec2(0.0,time*2.3));
        n=normalize(n+vec3(r1-0.5,r2-0.5,0.0)*0.05*rain*(0.3+0.7*puddle));
    }
    vec3 v=normalize(cameraPos-p);
    float cosT=max(dot(n,v),0.0);
    float fres=0.02+0.98*pow(1.0-cosT,5.0);
    float weight=amount*clamp(0.12+fres*1.25+0.25*puddle,0.0,1.0);

    vec3 r=reflect(-v,n);
    // a fixed per-pixel jitter: it changed every frame before, which made reflections crawl and flicker
    float jitter=hash12(gl_FragCoord.xy);
    vec3 hit=vec3(0.0);float conf=0.0;
    float tPrev=0.0;
    int n_=max(steps,4);
    for(int i=1;i<=n_;i++){
        float f=(float(i)-1.0+jitter)/float(n_);
        float t=maxDist*f*f+0.05;
        vec4 c=viewProj*vec4(p+r*t,1.0);
        if(c.w<=nearPlane)break;
        vec3 s=c.xyz/c.w*0.5+0.5;
        if(any(lessThan(s.xy,vec2(0.0)))||any(greaterThan(s.xy,vec2(1.0))))break;
        float sd=texture(depthTex,s.xy).r;
        float diff=c.w-linearDepth(sd);
        if(diff>0.0&&diff<thickness*(1.0+t*0.08)){
            // refine between the last two steps
            float a=tPrev,b=t;
            for(int k=0;k<5;k++){
                float m=(a+b)*0.5;
                vec4 cm=viewProj*vec4(p+r*m,1.0);
                vec3 sm=cm.xyz/cm.w*0.5+0.5;
                if(cm.w-linearDepth(texture(depthTex,sm.xy).r)>0.0)b=m;else a=m;
            }
            vec4 cb=viewProj*vec4(p+r*b,1.0);
            vec2 uv=cb.xy/cb.w*0.5+0.5;
            if(texture(depthTex,uv).r<0.999999){
                vec2 edge=min(uv,1.0-uv);
                conf=smoothstep(0.0,0.08,min(edge.x,edge.y))*(1.0-smoothstep(0.6,1.0,b/maxDist));
                hit=texture(sceneTex,uv).rgb;
            }
            break;
        }
        tPrev=t;
    }
    // missed rays see the sky outdoors
    vec3 sky=skyColor*ext*smoothstep(-0.05,0.25,r.z);
    vec3 col=mix(sky,hit,conf);
    // a missed ray only guesses the sky, so it counts for less than a real hit (no white glare on ground)
    float alpha=weight*mix(ext*0.55,1.0,conf);
    fragColor=vec4(max(col,vec3(0.0)),clamp(alpha,0.0,1.0));
}
