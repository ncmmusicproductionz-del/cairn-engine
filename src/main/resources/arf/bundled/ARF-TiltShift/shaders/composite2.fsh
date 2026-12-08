#version 330 core
// Tilt-shift blur, second direction (across the focus band).
#include <arf/uniforms.glsl>
#include <arf/common.glsl>
#include "lib/tiltshift.glsl"
out vec4 fragColor;
void main(){ fragColor=vec4(tsBlur(1),1.0); }
