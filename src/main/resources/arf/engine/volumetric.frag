#version 330 core
// ARF engine pass: volumetric light (arf_Volumetric), half resolution.
// Marches from the camera to the visible surface. Sun/moon light is shadowed by PZ3D's sun shadow map
// (shafts through windows, under trees, around buildings); without a shadow map, roofs from PZ3D's
// enclosure field block it. Lamps add glow with PZ3D's own falloff (lamps have no shadows here).
// Output: rgb = in-scattered light (HDR), a = transmittance of the air to the surface.
in vec2 arf_UV;
uniform sampler2D depthTex, shadowTex, encTex;
uniform mat4 invViewProj, shadowMatrix;
uniform vec3 cameraPos, lightDir, sunColor, ambientColor, encOrigin, encSize;
uniform int shadowOn, encOn, steps, lightCount;
uniform vec4 lightPos[32], lightColor[32];
uniform float density, anisotropy, maxDist, lamps, sunStrength, heightFalloff, time;
// flashlights / headlights (PZ3D Torch): xyz+range, dir+cos outer, rgb+power, shadow matrices, shadow atlas
uniform int torchCount;
uniform vec4 torchPos[6], torchDir[6], torchColor[6];
uniform mat4 torchMatrix[6];
uniform sampler2D torchTex;
uniform float beams, beamSteps;
out vec4 fragColor;

float hash12(vec2 p){vec3 p3=fract(vec3(p.xyx)*0.1031);p3+=dot(p3,p3.yzx+33.33);return fract((p3.x+p3.y)*p3.z);}
vec3 P(vec2 uv,float d){vec4 p=invViewProj*vec4(vec3(uv,d)*2.0-1.0,1.0);return p.xyz/p.w;}
float exterior(vec3 p){
    if(encOn==0)return 1.0;
    vec3 q=p-encOrigin;
    if(any(lessThan(q,vec3(0)))||any(greaterThanEqual(q,encSize)))return 1.0;
    ivec3 size=ivec3(round(encSize/vec3(1,1,2.44949)));
    ivec3 c=ivec3(floor(q/vec3(1,1,2.44949)));
    return texelFetch(encTex,ivec2(c.x+(c.z%8)*size.x,c.y+(c.z/8)*size.y),0).r>0.5?1.0:0.0;
}
float sunVisibility(vec3 x){
    if(shadowOn==0)return exterior(x);
    vec4 c=shadowMatrix*vec4(x,1.0);
    vec3 s=c.xyz/c.w*0.5+0.5;
    if(any(lessThanEqual(s,vec3(0.0)))||any(greaterThanEqual(s,vec3(1.0))))return exterior(x);
    return s.z-0.0004<=texture(shadowTex,s.xy).r?1.0:0.0;
}
float torchVisibility(int i,vec3 x,float dist){
    vec4 clip=torchMatrix[i]*vec4(x,1.0);
    if(clip.w<=0.0)return 1.0;                       // no shadow for this beam
    vec3 uv=clip.xyz/clip.w*0.5+0.5;
    if(any(lessThanEqual(uv.xy,vec2(0.0)))||any(greaterThanEqual(uv.xy,vec2(1.0))))return 0.0;  // outside the cone's map
    return (dist-0.03)/torchPos[i].w<=texture(torchTex,(uv.xy+vec2(float(i),0.0))/vec2(6.0,1.0)).r?1.0:0.0;
}
// Henyey-Greenstein, normalised so an isotropic medium gives 1
float phase(float c,float g){float g2=g*g;return (1.0-g2)/pow(max(1.0+g2-2.0*g*c,1e-4),1.5);}

void main(){
    float d=texture(depthTex,arf_UV).r;
    vec3 far=P(arf_UV,min(d,0.9999));
    vec3 ray=far-cameraPos;
    float len=length(ray);
    vec3 rd=ray/max(len,1e-4);
    float L=min(len,maxDist);
    int n=max(steps,4);
    float dt=L/float(n);
    float jitter=hash12(gl_FragCoord.xy+fract(time*13.0)*97.0);
    // the sky already carries PZ3D's own atmosphere: only a little of the extra haze in front of it
    float skyFactor=d>=0.999999?0.4:1.0;
    float sunPhase=min(phase(dot(rd,lightDir),anisotropy),6.0)*skyFactor;
    bool sunUp=dot(sunColor,vec3(1.0))>0.001&&sunStrength>0.0;
    // lamps whose glow sphere the ray actually crosses (at most 8), so the march only visits those
    int hits[8];int nh=0;
    if(lamps>0.0){
        for(int k=0;k<lightCount&&nh<8;k++){
            vec4 lp=lightPos[k];
            vec3 oc=lp.xyz-cameraPos;
            float t=clamp(dot(oc,rd),0.0,L);
            if(distance(cameraPos+rd*t,lp.xyz)<lp.w){hits[nh]=k;nh++;}
        }
    }
    vec3 scatter=vec3(0.0);
    float T=1.0;
    for(int i=0;i<n;i++){
        vec3 x=cameraPos+rd*((float(i)+jitter)*dt);
        float sigma=density*exp(-max(x.z,0.0)*heightFalloff);
        float tr=exp(-sigma*dt);
        vec3 light=ambientColor*0.15;
        if(sunUp)light+=sunColor*(sunPhase*sunStrength*sunVisibility(x));
        for(int h=0;h<nh;h++){
            {
                int k=hits[h];
                vec4 lp=lightPos[k];
                float f=max(0.0,1.0-distance(x,lp.xyz)/lp.w);
                light+=lightColor[k].rgb*(f*f*lamps*4.0);
            }
        }
        // energy-conserving integration over the step
        scatter+=T*light*(1.0-tr);
        T*=tr;
    }
    // beams: a second, finer march over the part of the ray inside any beam's range
    if(beams>0.0&&torchCount>0){
        float t0=L,t1=0.0;
        for(int i=0;i<torchCount;i++){
            vec3 oc=cameraPos-torchPos[i].xyz;
            float b=dot(oc,rd),c=dot(oc,oc)-torchPos[i].w*torchPos[i].w,h=b*b-c;
            if(h<=0.0)continue;
            h=sqrt(h);
            t0=min(t0,max(-b-h,0.0));t1=max(t1,min(-b+h,L));
        }
        if(t1>t0){
            int bn=int(max(beamSteps,4.0));
            float bdt=(t1-t0)/float(bn);
            // beams need thicker air than sunlight to read; rain and fog already raise density
            float sigma=max(density,0.003)*beams*3.0;
            vec3 bsum=vec3(0.0);
            for(int s=0;s<bn;s++){
                float t=t0+(float(s)+jitter)*bdt;
                vec3 x=cameraPos+rd*t;
                for(int i=0;i<torchCount;i++){
                    vec3 delta=x-torchPos[i].xyz;float dist=length(delta);
                    if(dist>=torchPos[i].w||dist<0.02)continue;
                    vec3 ray=delta/dist;
                    float cone=smoothstep(torchDir[i].w,mix(torchDir[i].w,1.0,0.3),dot(ray,torchDir[i].xyz));
                    if(cone<=0.0)continue;
                    float f=1.0-dist/torchPos[i].w;
                    // mostly even scattering so your own beam shows from behind, plus some glare into the light
                    float ph=mix(1.0,min(phase(dot(ray,-rd),0.5),3.0),0.3);
                    bsum+=torchColor[i].rgb*(torchColor[i].w*cone*f*f*ph*torchVisibility(i,x,dist))*exp(-sigma*t);
                }
            }
            scatter+=bsum*sigma*bdt;
        }
    }
    fragColor=vec4(max(scatter,vec3(0.0)),T);
}
