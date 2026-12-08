// world.glsl - runs inside PZ3D's world shaders for every lit pixel (after ARF's PBR lighting).
// Define arfWorldHook(lit, albedo, position, normal) and return the colour to draw.
// position/normal are PZ3D world space (Z up). Uniforms the world shaders have: arf_Wetness,
// arf_SpecularScale, eye, skyColor, ambientLight, directLight, skyDirection and PZ3D's own.
// This file is compiled into the world shaders when they are built: restart the game after editing it.
vec3 arfWorldHook(vec3 lit,vec3 albedo,vec3 position,vec3 normal){
#if ARF_OPT_PUDDLE_TINT
    float wetGround=arf_Wetness*smoothstep(0.8,0.98,normal.z);
    lit=mix(lit,lit*vec3(0.86,0.93,1.08),wetGround);
#endif
    return lit;
}
