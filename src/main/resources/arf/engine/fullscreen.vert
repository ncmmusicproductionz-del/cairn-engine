#version 330 core
// One triangle that covers the screen; no vertex buffers.
out vec2 arf_UV;
void main(){
    vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));
    arf_UV=p;
    gl_Position=vec4(p*2.0-1.0,0.0,1.0);
}
