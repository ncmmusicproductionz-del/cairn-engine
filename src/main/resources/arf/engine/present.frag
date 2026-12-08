#version 330 core
// ARF engine pass: camera motion blur and the shader-pack crossfade, written to PZ3D's scene buffer.
in vec2 arf_UV;
uniform sampler2D src, depthTex, fadeTex;
uniform mat4 invViewProj, viewProjPlain, prevViewProj;
uniform float blur, fade, nearPlane, farPlane, time;
uniform vec2 texel;
out vec4 fragColor;
float hash12(vec2 p){vec3 p3=fract(vec3(p.xyx)*0.1031);p3+=dot(p3,p3.yzx+33.33);return fract((p3.x+p3.y)*p3.z);}
float lin(float d){float z=d*2.0-1.0;return 2.0*nearPlane*farPlane/(farPlane+nearPlane-z*(farPlane-nearPlane));}
void main(){
    vec3 c=texture(src,arf_UV).rgb;
    if(blur>0.0){
        float d=texture(depthTex,arf_UV).r;
        // your own arms and weapon (closer than ~1.2 tiles) stay sharp
        if(lin(d)>1.2){
            vec4 w=invViewProj*vec4(vec3(arf_UV,min(d,0.99999))*2.0-1.0,1.0);w/=w.w;
            vec4 cc=viewProjPlain*vec4(w.xyz,1.0),pc=prevViewProj*vec4(w.xyz,1.0);
            vec2 vel=(cc.xy/cc.w-pc.xy/pc.w)*0.5*blur;
            float len=length(vel);
            float maxLen=0.035;
            if(len>maxLen)vel*=maxLen/len;
            if(length(vel/texel)>1.0){
                vec3 sum=c;float wsum=1.0;
                float j=hash12(gl_FragCoord.xy+fract(time*11.0)*37.0)-0.5;
                for(int i=1;i<=10;i++){
                    float t=(float(i)+j)/10.0-0.5;
                    vec2 uv=arf_UV+vel*t;
                    // do not drag the near arms/weapon into the blur
                    if(lin(texture(depthTex,uv).r)<1.2)continue;
                    sum+=texture(src,uv).rgb;wsum+=1.0;
                }
                c=sum/wsum;
            }
        }
    }
    if(fade>0.0)c=mix(c,texture(fadeTex,arf_UV).rgb,fade);
    fragColor=vec4(c,1.0);
}
