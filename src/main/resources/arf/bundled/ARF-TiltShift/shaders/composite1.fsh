#version 330 core
// Tilt-shift blur, first direction (along the focus band).
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include "lib/tiltshift.glsl"
out vec4 fragColor;
void main(){ fragColor=vec4(tsBlur(0),1.0); }
