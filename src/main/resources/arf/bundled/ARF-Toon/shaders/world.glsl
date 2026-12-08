// Toon: quantise light into flat bands (runs in the world shaders, before outlines and post).
vec3 arfWorldHook(vec3 lit,vec3 albedo,vec3 position,vec3 normal){
    float base=max(dot(albedo,vec3(0.2126,0.7152,0.0722)),0.02);
    float shade=dot(lit,vec3(0.2126,0.7152,0.0722))/base;
    float bands=float(ARF_OPT_BANDS);
    float q=floor(shade*bands*0.75+0.5)/(bands*0.75);
    return albedo*max(q,0.08);
}
