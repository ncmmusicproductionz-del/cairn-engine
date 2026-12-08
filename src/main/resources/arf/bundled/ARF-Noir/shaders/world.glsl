// Noir: wet ground reflects more of the sky and lamps (runs in the world shaders).
vec3 arfWorldHook(vec3 lit,vec3 albedo,vec3 position,vec3 normal){
#if ARF_OPT_RAIN_SHINE
    float wet=arf_Wetness*smoothstep(0.8,0.98,normal.z);
    lit+=skyColor*0.25*wet;
#endif
    return lit;
}
