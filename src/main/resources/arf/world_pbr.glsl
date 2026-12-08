// ARF_LIGHTS_BEGIN - Atomics Render Framework PBR lighting (appended to PZ3D's lights.glsl)
// PZ3D's own lighting is kept as pz3dLitSurface(); litSurface() switches between the two on arf_Pbr.
// Diffuse stays on PZ3D's calibration (sun, ambient, enclosure, lamps, torch and every shadow map),
// and ARF adds a Cook-Torrance GGX specular lobe per light, metal/rough materials and wet surfaces.
uniform int arf_Pbr;               // 0 = PZ3D lighting exactly as before (also the default if ARF never uploads)
uniform float arf_SpecularScale;   // 0..2
uniform float arf_Wetness;         // 0..1, smoothed rain
// x roughness, y metalness, z specular occlusion, w wrap (thin foliage / fabric)
vec4 arfSurface=vec4(0.8,0.0,1.0,0.0);
const float ARF_PI=3.14159265;
float arfD(float NdotH,float a){float a2=a*a;float d=NdotH*NdotH*(a2-1.0)+1.0;return a2/(ARF_PI*d*d+1e-6);}
// Smith-GGX visibility (Schlick-k), already divided by 4*NdotL*NdotV
float arfV(float NdotV,float NdotL,float a){float k=a*0.5;return 0.25/((NdotV*(1.0-k)+k)*(NdotL*(1.0-k)+k));}
vec3 arfF(vec3 f0,float VdotH){return f0+(1.0-f0)*pow(1.0-VdotH,5.0);}
// Split-sum environment BRDF, analytic fit (Karis 2014)
vec3 arfEnvBRDF(vec3 f0,float rough,float NdotV){
    const vec4 c0=vec4(-1.0,-0.0275,-0.572,0.022);const vec4 c1=vec4(1.0,0.0425,1.04,-0.04);
    vec4 r=rough*c0+c1;float a004=min(r.x*r.x,exp2(-9.28*NdotV))*r.x+r.y;
    vec2 ab=vec2(-1.04,1.04)*a004+r.zw;return f0*ab.x+ab.y;
}
// Specular radiance for one light of unit intensity (includes NdotL and PI to match PZ3D's Lambert scale)
vec3 arfSpecular(vec3 n,vec3 v,vec3 l,vec3 f0,float a){
    float NdotL=dot(n,l);if(NdotL<=0.0)return vec3(0);
    vec3 h=normalize(l+v);float NdotV=max(dot(n,v),1e-3),NdotH=max(dot(n,h),0.0),VdotH=max(dot(v,h),0.0);
    return arfF(f0,VdotH)*(arfD(NdotH,a)*arfV(NdotV,NdotL,a)*NdotL*ARF_PI);
}
float arfWrap(float NdotL,float wrap){return max((NdotL+wrap)/(1.0+wrap),0.0);}
#ifdef ARF_WORLD_HOOK
vec3 arfWorldHook(vec3 lit,vec3 albedo,vec3 position,vec3 normal);
#endif
vec3 litSurface(vec3 color,vec3 position,vec3 normal,float legacy){
    if(arf_Pbr==0||!lightingEnabled)return pz3dLitSurface(color,position,normal,legacy);
    vec3 n=normalize(normal);
    vec3 toEye=eye-position;float eyeDistance=length(toEye);
    vec3 v=eyeDistance>1e-4?toEye/eyeDistance:n;
    float rough=clamp(arfSurface.x,0.045,1.0),metal=clamp(arfSurface.y,0.0,1.0),occlusion=clamp(arfSurface.z,0.0,1.0),wrap=max(arfSurface.w,0.0);
    vec2 enclosure=enclosureAt(position,n);
    // Rain: open-sky, up-facing surfaces darken and turn glossy; walls get a little.
    float wet=arf_Wetness*smoothstep(0.55,0.95,enclosure.y)*mix(0.25,1.0,smoothstep(0.45,0.9,n.z));
    vec3 albedo=color*mix(1.0,0.7,wet*(1.0-metal));
    rough=mix(rough,0.2,wet*0.8);
    float a=rough*rough;
    vec3 f0=mix(vec3(0.04),albedo,metal);
    vec3 kd=albedo*(1.0-metal);
    float NdotV=max(dot(n,v),1e-3);
    float specScale=clamp(arf_SpecularScale,0.0,2.0);
    // Ambient: PZ3D's sky fill for diffuse, split-sum sky reflection for specular.
    vec3 fill=ambientLight*(.72+.28*n.z)*mix(.08,1,enclosure.y);
    vec3 r=reflect(-v,n);
    vec3 envColor=mix(fill,skyColor*0.9,clamp(r.z*1.5+0.25,0.0,1.0)*enclosure.y);
    vec3 diffuse=fill;
    vec3 specular=arfEnvBRDF(f0,rough,NdotV)*envColor*occlusion;
    // Sun / moon with PZ3D's sky and actor shadow maps.
    vec3 sunL=dot(skyDirection,skyDirection)>1e-8?normalize(skyDirection):vec3(0,0,1);
    float sunN=dot(n,sunL);
    vec3 sunE=directLight*(wrap>0.0?arfWrap(sunN,wrap):max(0.0,sunN));
    if(any(greaterThan(sunE,vec3(0)))){
        float visibility=min(skyVisibility(position,n),actorVisibility(position,n));
        diffuse+=sunE*visibility;
        // rain means overcast: the sun's highlight spreads into the sky reflection instead of a hard glint
        specular+=min(directLight*visibility*arfSpecular(n,v,sunL,f0,a)*(1.0-0.75*arf_Wetness),vec3(3.0));
    }
    // Secondary (bounce) light, gated by the enclosure like PZ3D does.
    diffuse+=secondaryDirect*max(0.0,dot(n,secondaryDirection))*enclosure.x;
    if(dot(secondaryDirection,secondaryDirection)>1e-8)
        specular+=secondaryDirect*enclosure.x*arfSpecular(n,v,normalize(secondaryDirection),f0,a)*0.5;
    // Point lights (lamps, fires, car lights) through PZ3D's light grid and cube shadow atlas.
    vec3 pointDiffuse=vec3(0),pointSpecular=vec3(0);
    ivec2 span=lightSpan(position);
    for(int k=0;k<span.y;k++){
        int i=lightIndex(span,k);vec4 source=pointLight(i);vec4 lc=lightColor(i);
        if(pointShadowEnabled&&int(lc.w)<0&&int(lc.w)!=-2)continue;
        vec3 delta=source.xyz-position;float d2=dot(delta,delta);
        if(d2>=source.w*source.w)continue;
        float dist=sqrt(d2);float falloff=max(0.0,1.0-dist/source.w);
        if(falloff<=0.0)continue;
        vec3 l=delta/max(dist,.001);
        vec3 radiance=lc.rgb*falloff*falloff*.95*pointVisibility(i,position,n);
        pointDiffuse+=radiance*(.2+.8*max(0.0,dot(n,l)));
        pointSpecular+=radiance*arfSpecular(n,v,l,f0,max(a,0.02));
    }
    diffuse+=min(pointDiffuse,vec3(1.6));
    specular+=min(pointSpecular,vec3(6.0));
    // Flashlights, same cone and shadow test as PZ3D's torchIrradiance().
    for(int i=0;i<torchCount;i++){
        vec3 delta=position-torchPosition[i].xyz;float dist=length(delta),range=torchPosition[i].w;
        if(dist>=range||dist<.005)continue;
        vec3 ray=delta/dist;
        float cone=smoothstep(torchDirection[i].w,mix(torchDirection[i].w,1,.25),dot(ray,torchDirection[i].xyz));
        if(cone<=0.0)continue;
        vec4 clip=torchProjection[i]*vec4(position+n*.012,1);vec3 uv=clip.xyz/clip.w*.5+.5;
        if(clip.w<=0.0||any(lessThan(uv.xy,vec2(0)))||any(greaterThan(uv.xy,vec2(1))))continue;
        vec2 faceSize=vec2(textureSize(torchDepth,0))/vec2(6,1);float visibility=0.0;
        for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
            vec2 sampleUV=clamp(uv.xy+vec2(x,y)/faceSize,.5/faceSize,1-.5/faceSize);
            sampleUV=(sampleUV+vec2(i,0))/vec2(6,1);
            visibility+=(dist-.024)/range<=texture(torchDepth,sampleUV).r?1.0:0.0;
        }
        float falloff=max(0.0,1.0-dist/range);
        vec3 radiance=torchColor[i]*torchPower[i]*cone*falloff*falloff*1.30*visibility/9.0;
        diffuse+=radiance*(.15+.85*max(0.0,dot(n,-ray)));
        specular+=radiance*arfSpecular(n,v,-ray,f0,max(a,0.02));
    }
    vec3 lit=kd*diffuse+specular*specScale;
    #ifdef ARF_WORLD_HOOK
    lit=arfWorldHook(lit,albedo,position,n);
    #endif
    return lit;
}
// ARF_LIGHTS_END
