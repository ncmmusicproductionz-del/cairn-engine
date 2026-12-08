/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.gl;

import cairn.asset.GpuBackend;
import cairn.asset.data.MeshData;
import cairn.asset.data.TextureData;
import cairn.asset.def.ColorSpace;
import cairn.asset.def.TextureDef;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL12.GL_UNPACK_ROW_LENGTH;
import static org.lwjgl.opengl.GL14.GL_MIRRORED_REPEAT;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.glEnableVertexAttribArray;
import static org.lwjgl.opengl.GL20.glVertexAttribPointer;
import static org.lwjgl.opengl.GL21.GL_SRGB8_ALPHA8;
import static org.lwjgl.opengl.GL30.*;

/**
 * OpenGL 3.3 implementation of the asset layer's {@link GpuBackend}. Render thread only;
 * always called inside a {@link GlStateGuard} so the game's GL state is restored afterwards.
 */
public final class GlBackend implements GpuBackend {

    public static final GlBackend INSTANCE = new GlBackend();

    /** Vertex attribute locations shared by every Cairn shader. */
    public static final int A_POS = 0, A_NRM = 1, A_UV = 2, A_TAN = 3, A_COL = 4, A_LIGHT = 5, A_RECT = 6;
    /** Per-instance attributes for instanced draws: the model matrix's four columns, then the copy's light. */
    public static final int A_I0 = 7, A_ILIGHT = 11;

    public record GlTexture(int id) {}

    public record GlMesh(int vao, int vbo, int ebo, int indexCount) {}

    private GlBackend() {}

    @Override
    public Object createTexture(TextureData d, TextureDef def) {
        int id = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        boolean srgb = def != null && def.colorSpace() == ColorSpace.SRGB;
        glTexImage2D(GL_TEXTURE_2D, 0, TextureCompression.format(srgb, d.width, d.height), d.width, d.height, 0,
                GL_RGBA, GL_UNSIGNED_BYTE, d.rgba.duplicate());
        boolean mips = def != null && def.mipmaps() && (d.width > 1 || d.height > 1);
        boolean nearest = def != null && def.filter() == TextureDef.Filter.NEAREST;
        if (mips) glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER,
                nearest ? (mips ? GL_NEAREST_MIPMAP_LINEAR : GL_NEAREST) : (mips ? GL_LINEAR_MIPMAP_LINEAR : GL_LINEAR));
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, nearest ? GL_NEAREST : GL_LINEAR);
        int wrap = def == null ? GL_REPEAT : switch (def.wrap()) {
            case CLAMP -> GL_CLAMP_TO_EDGE;
            case MIRROR -> GL_MIRRORED_REPEAT;
            default -> GL_REPEAT;
        };
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap);
        return new GlTexture(id);
    }

    @Override
    public Object createMesh(MeshData d) {
        int vao = glGenVertexArrays();
        glBindVertexArray(vao);
        int vbo = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, d.vertices, GL_STATIC_DRAW);
        int ebo = glGenBuffers();
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo);
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, d.indices, GL_STATIC_DRAW);
        int stride = MeshData.STRIDE * 4;
        glEnableVertexAttribArray(A_POS);
        glVertexAttribPointer(A_POS, 3, GL_FLOAT, false, stride, MeshData.OFF_POS * 4L);
        glEnableVertexAttribArray(A_NRM);
        glVertexAttribPointer(A_NRM, 3, GL_FLOAT, false, stride, MeshData.OFF_NRM * 4L);
        glEnableVertexAttribArray(A_UV);
        glVertexAttribPointer(A_UV, 2, GL_FLOAT, false, stride, MeshData.OFF_UV * 4L);
        glEnableVertexAttribArray(A_TAN);
        glVertexAttribPointer(A_TAN, 4, GL_FLOAT, false, stride, MeshData.OFF_TAN * 4L);
        glBindVertexArray(0);
        return new GlMesh(vao, vbo, ebo, d.indices.length);
    }

    @Override
    public void destroy(Object r) {
        if (r instanceof GlTexture t) {
            glDeleteTextures(t.id());
        } else if (r instanceof GlMesh m) {
            glDeleteVertexArrays(m.vao());
            glDeleteBuffers(m.vbo());
            glDeleteBuffers(m.ebo());
        }
    }
}
