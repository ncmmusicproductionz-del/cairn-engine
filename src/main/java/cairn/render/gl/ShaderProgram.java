/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.gl;

import org.lwjgl.system.MemoryStack;

import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.opengl.GL11.GL_FALSE;
import static org.lwjgl.opengl.GL20.*;

/** Compiles a vertex+fragment program with fixed attribute locations and caches uniform lookups. */
public final class ShaderProgram {

    public final int id;
    private final Map<String, Integer> uniforms = new HashMap<>();

    public ShaderProgram(String name, String vertexSrc, String fragmentSrc) {
        int vs = compile(name, GL_VERTEX_SHADER, vertexSrc);
        int fs = compile(name, GL_FRAGMENT_SHADER, fragmentSrc);
        id = glCreateProgram();
        glAttachShader(id, vs);
        glAttachShader(id, fs);
        glBindAttribLocation(id, GlBackend.A_POS, "a_pos");
        glBindAttribLocation(id, GlBackend.A_NRM, "a_nrm");
        glBindAttribLocation(id, GlBackend.A_UV, "a_uv");
        glBindAttribLocation(id, GlBackend.A_COL, "a_col");
        glBindAttribLocation(id, GlBackend.A_LIGHT, "a_light");
        glBindAttribLocation(id, GlBackend.A_RECT, "a_rect");
        for (int c = 0; c < 4; c++) glBindAttribLocation(id, GlBackend.A_I0 + c, "a_i" + c);
        glBindAttribLocation(id, GlBackend.A_ILIGHT, "a_ilight");
        glLinkProgram(id);
        glDeleteShader(vs);
        glDeleteShader(fs);
        if (glGetProgrami(id, GL_LINK_STATUS) == GL_FALSE) {
            String log = glGetProgramInfoLog(id);
            glDeleteProgram(id);
            throw new IllegalStateException("shader " + name + " failed to link: " + log);
        }
    }

    private static int compile(String name, int type, String src) {
        int s = glCreateShader(type);
        glShaderSource(s, src);
        glCompileShader(s);
        if (glGetShaderi(s, GL_COMPILE_STATUS) == GL_FALSE) {
            String log = glGetShaderInfoLog(s);
            glDeleteShader(s);
            throw new IllegalStateException("shader " + name + (type == GL_VERTEX_SHADER ? " (vertex)" : " (fragment)")
                    + " failed to compile: " + log);
        }
        return s;
    }

    public int loc(String uniform) {
        Integer l = uniforms.get(uniform);
        if (l == null) {
            l = glGetUniformLocation(id, uniform);
            uniforms.put(uniform, l);
        }
        return l;
    }

    public void mat4(String u, float[] m16) {
        try (MemoryStack st = MemoryStack.stackPush()) {
            FloatBuffer fb = st.mallocFloat(16);
            fb.put(m16).flip();
            glUniformMatrix4fv(loc(u), false, fb);
        }
    }

    /** Uploads {@code count} vec4s from {@code data} to the array uniform {@code u}. */
    public void vec4v(String u, float[] data, int count) {
        if (count <= 0) return;
        try (MemoryStack st = MemoryStack.stackPush()) {
            FloatBuffer fb = st.mallocFloat(count * 4);
            fb.put(data, 0, count * 4).flip();
            glUniform4fv(loc(u), fb);
        }
    }

    public void vec4(String u, float x, float y, float z, float w) { glUniform4f(loc(u), x, y, z, w); }
    public void vec3(String u, float x, float y, float z) { glUniform3f(loc(u), x, y, z); }
    public void vec2(String u, float x, float y) { glUniform2f(loc(u), x, y); }
    public void f(String u, float v) { glUniform1f(loc(u), v); }
    public void i(String u, int v) { glUniform1i(loc(u), v); }
}
