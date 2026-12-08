#version 330 core
in vec2 arf_UV;
uniform sampler2D src;
out vec4 fragColor;
void main(){fragColor=texture(src,arf_UV);}
