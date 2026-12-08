/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.host.DlssFiles;
import cairn.render.gl.ShaderProgram;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.EXTMemoryObject;
import org.lwjgl.opengl.EXTMemoryObjectWin32;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.JNI;
import org.lwjgl.system.Library;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.vulkan.VK13.*;

/**
 * NVIDIA DLSS for an OpenGL renderer. DLSS has no OpenGL path, so a Vulkan device on the same graphics
 * card shares four images with OpenGL: this frame's colour, its depth, its motion and the upscaled
 * result. Each frame OpenGL fills the first three, finishes, DLSS runs through NVIDIA's Streamline, and
 * OpenGL carries on from the result. Any failure turns DLSS off for the session and the renderer goes
 * on without it. Render thread.
 */
final class DlssBridge {

    private static final String VERT = """
            #version 330
            out vec2 v_uv;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                v_uv = p;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;
    /** Mode 0 copies colour, 1 copies depth, 2 works out each pixel's motion in pixels from depth and the camera. */
    private static final String FRAG = """
            #version 330
            in vec2 v_uv;
            out vec4 o;
            uniform sampler2D u_src;
            uniform int u_mode;
            uniform mat4 u_reproj;
            uniform vec2 u_size;
            void main() {
                vec4 s = textureLod(u_src, v_uv, 0.0);
                if (u_mode == 0) { o = vec4(s.rgb, 1.0); return; }
                if (u_mode == 1) { o = vec4(s.r); return; }
                vec4 c = u_reproj * vec4(v_uv * 2.0 - 1.0, s.r * 2.0 - 1.0, 1.0);
                vec2 prev = c.xy / c.w * 0.5 + 0.5;
                o = vec4((prev - v_uv) * u_size, 0.0, 1.0);
            }
            """;

    private static final int FMT_COLOR = VK_FORMAT_R8G8B8A8_UNORM, FMT_DEPTH = VK_FORMAT_R32_SFLOAT, FMT_MOTION = VK_FORMAT_R16G16_SFLOAT;
    private static final int USAGE = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT
            | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;

    /** One image both APIs can use. */
    private final class Shared {
        long image, memory, view, handle;
        int memoryObject, texture, fbo, width, height, format;

        Shared(int format, int glFormat, int w, int h) {
            this.format = format;
            width = w;
            height = h;
            try (MemoryStack s = MemoryStack.stackPush()) {
                VkExternalMemoryImageCreateInfo ext = VkExternalMemoryImageCreateInfo.calloc(s).sType$Default().handleTypes(VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_WIN32_BIT);
                VkImageCreateInfo c = VkImageCreateInfo.calloc(s).sType$Default().pNext(ext.address()).imageType(VK_IMAGE_TYPE_2D).format(format).mipLevels(1).arrayLayers(1)
                        .samples(VK_SAMPLE_COUNT_1_BIT).tiling(VK_IMAGE_TILING_OPTIMAL).usage(USAGE).sharingMode(VK_SHARING_MODE_EXCLUSIVE).initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
                c.extent().set(w, h, 1);
                LongBuffer lp = s.mallocLong(1);
                vk(vkCreateImage(device, c, null, lp), "vkCreateImage");
                image = lp.get(0);
                VkMemoryRequirements r = VkMemoryRequirements.calloc(s);
                vkGetImageMemoryRequirements(device, image, r);
                VkPhysicalDeviceMemoryProperties mp = VkPhysicalDeviceMemoryProperties.calloc(s);
                vkGetPhysicalDeviceMemoryProperties(physical, mp);
                int type = -1;
                for (int i = 0; i < mp.memoryTypeCount() && type < 0; i++)
                    if ((r.memoryTypeBits() & (1 << i)) != 0 && (mp.memoryTypes(i).propertyFlags() & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) != 0) type = i;
                VkExportMemoryAllocateInfo exp = VkExportMemoryAllocateInfo.calloc(s).sType$Default().handleTypes(VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_WIN32_BIT);
                vk(vkAllocateMemory(device, VkMemoryAllocateInfo.calloc(s).sType$Default().pNext(exp.address()).allocationSize(r.size()).memoryTypeIndex(type), null, lp), "vkAllocateMemory");
                memory = lp.get(0);
                vk(vkBindImageMemory(device, image, memory, 0), "vkBindImageMemory");
                VkImageViewCreateInfo v = VkImageViewCreateInfo.calloc(s).sType$Default().image(image).viewType(VK_IMAGE_VIEW_TYPE_2D).format(format);
                v.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
                vk(vkCreateImageView(device, v, null, lp), "vkCreateImageView");
                view = lp.get(0);
                PointerBuffer hp = s.mallocPointer(1);
                vk(KHRExternalMemoryWin32.vkGetMemoryWin32HandleKHR(device, VkMemoryGetWin32HandleInfoKHR.calloc(s).sType$Default().memory(memory)
                        .handleType(VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_WIN32_BIT), hp), "vkGetMemoryWin32HandleKHR");
                handle = hp.get(0);
                memoryObject = EXTMemoryObject.glCreateMemoryObjectsEXT();
                EXTMemoryObjectWin32.glImportMemoryWin32HandleEXT(memoryObject, r.size(), EXTMemoryObjectWin32.GL_HANDLE_TYPE_OPAQUE_WIN32_EXT, handle);
                texture = glGenTextures();
                glBindTexture(GL_TEXTURE_2D, texture);
                EXTMemoryObject.glTexStorageMem2DEXT(GL_TEXTURE_2D, 1, glFormat, w, h, memoryObject, 0);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                glBindTexture(GL_TEXTURE_2D, 0);
                fbo = glGenFramebuffers();
                glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
                if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("shared image can't be drawn to");
            }
        }

        void close() {
            glDeleteFramebuffers(fbo);
            glDeleteTextures(texture);
            EXTMemoryObject.glDeleteMemoryObjectsEXT(memoryObject);
            vkDestroyImageView(device, view, null);
            vkDestroyImage(device, image, null);
            vkFreeMemory(device, memory, null);
        }
    }

    private boolean failed, started;
    private SharedLibrary sl;
    private long fnToken, fnConstants, fnTag, fnEvaluate, fnOptions;
    private VkInstance instance;
    private VkPhysicalDevice physical;
    private VkDevice device;
    private VkQueue queue;
    private long pool;
    private VkCommandBuffer cmd;
    private long fence;
    private Shared color, depth, motion, output;
    private int lastMode = -1;
    private int frameIndex;
    private boolean resetNext = true;
    private ShaderProgram program;
    private int vao;
    private final Matrix4f inv = new Matrix4f(), reproj = new Matrix4f(), prevViewProj = new Matrix4f();
    private final float[] m16 = new float[16];

    // Streamline's structures, kept for the whole session
    private ByteBuffer viewport, options, constants, tags;
    private final ByteBuffer[] resources = new ByteBuffer[4];

    boolean failed() { return failed; }

    void invalidate() { resetNext = true; }

    /** Share of the screen each mode draws: index 1 Off, 2 Quality, 3 Balanced, 4 Performance, 5 Ultra Performance. */
    static float scaleOf(int mode) {
        return switch (mode) { case 2 -> 2f / 3f; case 3 -> 0.58f; case 4 -> 0.5f; case 5 -> 1f / 3f; default -> 1f; };
    }

    private static ByteBuffer st(int size, long version, int d1, int d2, int d3, int... b) {
        ByteBuffer s = BufferUtils.createByteBuffer(size);
        s.putInt(8, d1).putShort(12, (short) d2).putShort(14, (short) d3);
        for (int i = 0; i < 8; i++) s.put(16 + i, (byte) b[i]);
        s.putLong(24, version);
        return s;
    }

    private static long addr(ByteBuffer b) { return MemoryUtil.memAddress(b); }

    private static void vk(int r, String what) { if (r != VK_SUCCESS) throw new IllegalStateException(what + " failed: " + r); }

    private static void sl(int r, String what) { if (r != 0) throw new IllegalStateException(what + " failed: Streamline error " + r); }

    private void start() {
        started = true;
        if (!GL.getCapabilities().GL_EXT_memory_object_win32) throw new IllegalStateException("this driver's OpenGL can't share images with Vulkan");
        String bin = DlssFiles.folder().toString();
        sl = Library.loadNative(DlssBridge.class, "cairn", DlssFiles.folder().resolve("sl.interposer.dll").toString());
        ByteBuffer prefs = st(144, 1, 0x1ca10965, 0xbf8e, 0x432b, 0x8d, 0xa1, 0x67, 0x16, 0xd8, 0x79, 0xfb, 0x14);
        ByteBuffer path = wide(bin), logs = wide(bin);
        PointerBuffer paths = BufferUtils.createPointerBuffer(1).put(0, addr(path));
        IntBuffer feats = BufferUtils.createIntBuffer(1);
        prefs.putInt(36, 1);
        prefs.putLong(40, MemoryUtil.memAddress(paths)).putInt(48, 1).putLong(56, addr(logs));
        prefs.putLong(88, 1L | 4L | 128L);   // no state tracking, manual hooks, per-frame tags; never downloads anything itself
        prefs.putLong(96, MemoryUtil.memAddress(feats)).putInt(104, 1).putInt(108, 231313132).putInt(136, 2);
        long sdk = (2L << 48) | (14L << 32) | (1L << 16) | 0xfedcL;
        sl(JNI.invokePJI(addr(prefs), sdk, fn("slInit")), "slInit");

        ByteBuffer req = st(184, 2, 0x66714097, 0xac6d, 0x4bc6, 0x89, 0x15, 0x1e, 0xf, 0x55, 0xa6, 0xb6, 0x1f);
        sl(JNI.invokePI(0, addr(req), fn("slGetFeatureRequirements")), "slGetFeatureRequirements");

        try (MemoryStack s = MemoryStack.stackPush()) {
            List<String> inst = names(req.getInt(128), req.getLong(136)), dev = names(req.getInt(112), req.getLong(120));
            inst.add("VK_KHR_get_physical_device_properties2");
            dev.add("VK_KHR_external_memory_win32");
            dev.add("VK_KHR_external_semaphore_win32");
            VkInstanceCreateInfo ici = VkInstanceCreateInfo.calloc(s).sType$Default()
                    .pApplicationInfo(VkApplicationInfo.calloc(s).sType$Default().apiVersion(VK_API_VERSION_1_3)).ppEnabledExtensionNames(pointers(s, inst));
            PointerBuffer pp = s.mallocPointer(1);
            vk(vkCreateInstance(ici, null, pp), "vkCreateInstance");
            instance = new VkInstance(pp.get(0), ici);
            physical = sameCard(s);
            VkPhysicalDeviceVulkan12Features f12 = VkPhysicalDeviceVulkan12Features.calloc(s).sType$Default();
            VkPhysicalDeviceVulkan13Features f13 = VkPhysicalDeviceVulkan13Features.calloc(s).sType$Default();
            features(f12, req.getInt(144), req.getLong(152));
            features(f13, req.getInt(160), req.getLong(168));
            f12.pNext(f13.address());
            int family = graphicsFamily(s);
            int queues = Math.max(1, req.getInt(108) + req.getInt(104));
            FloatBuffer prio = s.mallocFloat(queues);
            for (int i = 0; i < queues; i++) prio.put(i, 1f);
            VkDeviceQueueCreateInfo.Buffer q = VkDeviceQueueCreateInfo.calloc(1, s).sType$Default().queueFamilyIndex(family).pQueuePriorities(prio);
            VkDeviceCreateInfo dci = VkDeviceCreateInfo.calloc(s).sType$Default().pNext(f12.address()).pQueueCreateInfos(q).ppEnabledExtensionNames(pointers(s, dev));
            vk(vkCreateDevice(physical, dci, null, pp), "vkCreateDevice");
            device = new VkDevice(pp.get(0), physical, dci);
            vkGetDeviceQueue(device, family, 0, pp);
            queue = new VkQueue(pp.get(0), device);
            LongBuffer lp = s.mallocLong(1);
            vk(vkCreateCommandPool(device, VkCommandPoolCreateInfo.calloc(s).sType$Default().queueFamilyIndex(family).flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT), null, lp), "vkCreateCommandPool");
            pool = lp.get(0);
            vk(vkAllocateCommandBuffers(device, VkCommandBufferAllocateInfo.calloc(s).sType$Default().commandPool(pool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(1), pp), "vkAllocateCommandBuffers");
            cmd = new VkCommandBuffer(pp.get(0), device);
            vk(vkCreateFence(device, VkFenceCreateInfo.calloc(s).sType$Default(), null, lp), "vkCreateFence");
            fence = lp.get(0);

            ByteBuffer vi = st(96, 3, 0x0eed6fd5, 0x82cd, 0x43a9, 0xbd, 0xb5, 0x47, 0xa5, 0xba, 0x2f, 0x45, 0xd6);
            vi.putLong(32, device.address()).putLong(40, instance.address()).putLong(48, physical.address());
            vi.putInt(56, Math.min(queues - 1, 1)).putInt(60, family).putInt(64, 0).putInt(68, family);
            sl(JNI.invokePI(addr(vi), fn("slSetVulkanInfo")), "slSetVulkanInfo");
        }
        fnToken = fn("slGetNewFrameToken");
        fnConstants = fn("slSetConstants");
        fnTag = fn("slSetTagForFrame");
        fnEvaluate = fn("slEvaluateFeature");
        ByteBuffer slot = BufferUtils.createByteBuffer(8);
        ByteBuffer name = BufferUtils.createByteBuffer(32);
        name.put("slDLSSSetOptions".getBytes(StandardCharsets.US_ASCII)).put((byte) 0).flip();
        sl(JNI.invokePPI(0, addr(name), addr(slot), fn("slGetFeatureFunction")), "slGetFeatureFunction");
        fnOptions = slot.getLong(0);

        viewport = st(40, 1, 0x171b6435, 0x9b3c, 0x4fc8, 0x99, 0x94, 0xfb, 0xe5, 0x25, 0x69, 0xaa, 0xa4);
        options = st(88, 3, 0x6ac826e4, 0x4c61, 0x4101, 0xa9, 0x2d, 0x63, 0x8d, 0x42, 0x10, 0x57, 0xb8);
        options.putFloat(48, 1f).putFloat(52, 1f);
        constants = st(456, 2, 0xdcd35ad7, 0x4e4a, 0x4bad, 0xa9, 0xc, 0xe0, 0xc4, 0x9e, 0xb2, 0x3a, 0xfe);
        tags = BufferUtils.createByteBuffer(64 * 4);
        program = new ShaderProgram("cairn_dlss_inputs", VERT, FRAG);
        vao = glGenVertexArrays();
        cairn.render.RenderStatus.log("DLSS: Streamline and Vulkan started on " + deviceName());
    }

    private long fn(String name) {
        long f = sl.getFunctionAddress(name);
        if (f == 0) throw new IllegalStateException(name + " not found");
        return f;
    }

    private String deviceName() {
        try (MemoryStack s = MemoryStack.stackPush()) {
            VkPhysicalDeviceProperties p = VkPhysicalDeviceProperties.calloc(s);
            vkGetPhysicalDeviceProperties(physical, p);
            return p.deviceNameString();
        }
    }

    private static ByteBuffer wide(String t) {
        byte[] u = (t + "\0").getBytes(StandardCharsets.UTF_16LE);
        ByteBuffer b = BufferUtils.createByteBuffer(u.length);
        b.put(u).flip();
        return b;
    }

    private static List<String> names(int count, long at) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < count; i++) out.add(MemoryUtil.memUTF8(MemoryUtil.memGetAddress(at + 8L * i)));
        return out;
    }

    private static PointerBuffer pointers(MemoryStack s, List<String> names) {
        List<String> unique = new ArrayList<>(new java.util.LinkedHashSet<>(names));
        PointerBuffer p = s.mallocPointer(unique.size());
        for (int i = 0; i < unique.size(); i++) p.put(i, s.UTF8(unique.get(i)));
        return p;
    }

    private static void features(Object f, int count, long at) {
        for (String name : names(count, at)) {
            try { f.getClass().getMethod(name, boolean.class).invoke(f, true); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException("unknown Vulkan feature " + name); }
        }
    }

    /** The Vulkan device that is the card OpenGL draws with. */
    private VkPhysicalDevice sameCard(MemoryStack s) {
        ByteBuffer glUuid = BufferUtils.createByteBuffer(16);
        EXTMemoryObject.glGetUnsignedBytei_vEXT(EXTMemoryObject.GL_DEVICE_UUID_EXT, 0, glUuid);
        IntBuffer n = s.mallocInt(1);
        vkEnumeratePhysicalDevices(instance, n, null);
        PointerBuffer devs = s.mallocPointer(n.get(0));
        vkEnumeratePhysicalDevices(instance, n, devs);
        for (int i = 0; i < devs.capacity(); i++) {
            VkPhysicalDevice d = new VkPhysicalDevice(devs.get(i), instance);
            VkPhysicalDeviceIDProperties id = VkPhysicalDeviceIDProperties.calloc(s).sType$Default();
            vkGetPhysicalDeviceProperties2(d, VkPhysicalDeviceProperties2.calloc(s).sType$Default().pNext(id.address()));
            if (id.deviceUUID().equals(glUuid.duplicate().rewind())) return d;
        }
        throw new IllegalStateException("no Vulkan device is the one OpenGL draws with");
    }

    private int graphicsFamily(MemoryStack s) {
        IntBuffer n = s.mallocInt(1);
        vkGetPhysicalDeviceQueueFamilyProperties(physical, n, null);
        VkQueueFamilyProperties.Buffer q = VkQueueFamilyProperties.calloc(n.get(0), s);
        vkGetPhysicalDeviceQueueFamilyProperties(physical, n, q);
        for (int i = 0; i < q.capacity(); i++)
            if ((q.get(i).queueFlags() & (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT)) == (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT)) return i;
        throw new IllegalStateException("no graphics and compute queue");
    }

    private void ensureImages(int rw, int rh, int ow, int oh, int mode) {
        if (color != null && color.width == rw && color.height == rh && output.width == ow && output.height == oh && mode == lastMode) return;
        vkDeviceWaitIdle(device);
        closeImages();
        lastMode = mode;
        color = new Shared(FMT_COLOR, GL_RGBA8, rw, rh);
        depth = new Shared(FMT_DEPTH, GL_R32F, rw, rh);
        motion = new Shared(FMT_MOTION, GL_RG16F, rw, rh);
        output = new Shared(FMT_COLOR, GL_RGBA8, ow, oh);
        try (MemoryStack s = MemoryStack.stackPush()) {
            begin(s);
            for (Shared i : new Shared[]{color, depth, motion, output}) {
                VkImageMemoryBarrier.Buffer b = VkImageMemoryBarrier.calloc(1, s).sType$Default().oldLayout(VK_IMAGE_LAYOUT_UNDEFINED).newLayout(VK_IMAGE_LAYOUT_GENERAL)
                        .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).image(i.image)
                        .dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT);
                b.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, null, null, b);
            }
            submit(s);
        }
        int[] types = {3, 0, 1, 4};
        Shared[] all = {color, depth, motion, output};
        for (int i = 0; i < 4; i++) {
            ByteBuffer r = st(112, 1, 0x3a9d70cf, 0x2418, 0x4b72, 0x83, 0x91, 0x13, 0xf8, 0x72, 0x1c, 0x72, 0x61);
            r.putLong(40, all[i].image).putLong(48, all[i].memory).putLong(56, all[i].view).putInt(64, VK_IMAGE_LAYOUT_GENERAL)
                    .putInt(68, all[i].width).putInt(72, all[i].height).putInt(76, all[i].format).putInt(80, 1).putInt(84, 1).putInt(100, USAGE);
            resources[i] = r;
            int t = i * 64;
            tags.putInt(t + 8, 0x4c6a5aad).putShort(t + 12, (short) 0xb445).putShort(t + 14, (short) 0x496c);
            int[] g = {0x87, 0xff, 0x1a, 0xf3, 0x84, 0x5b, 0xe6, 0x53};
            for (int k = 0; k < 8; k++) tags.put(t + 16 + k, (byte) g[k]);
            tags.putLong(t + 24, 1L).putLong(t + 32, addr(r)).putInt(t + 40, types[i]).putInt(t + 44, 0)
                    .putInt(t + 48, 0).putInt(t + 52, 0).putInt(t + 56, all[i].width).putInt(t + 60, all[i].height);
        }
        // Streamline's modes: 1 performance, 2 balanced, 3 quality, 4 ultra performance
        int slMode = switch (mode) { case 2 -> 3; case 3 -> 2; case 4 -> 1; case 5 -> 4; default -> 3; };
        options.putInt(32, slMode).putInt(36, ow).putInt(40, oh);
        options.put(56, (byte) 0);   // the frame is display-ready, not HDR
        sl(JNI.invokePPI(addr(viewport), addr(options), fnOptions), "slDLSSSetOptions");
        resetNext = true;
    }

    private void begin(MemoryStack s) {
        vk(vkResetCommandBuffer(cmd, 0), "vkResetCommandBuffer");
        vk(vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(s).sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT)), "vkBeginCommandBuffer");
    }

    private void submit(MemoryStack s) {
        vk(vkEndCommandBuffer(cmd), "vkEndCommandBuffer");
        vk(vkQueueSubmit(queue, VkSubmitInfo.calloc(s).sType$Default().pCommandBuffers(s.pointers(cmd)), fence), "vkQueueSubmit");
        vk(vkWaitForFences(device, fence, true, Long.MAX_VALUE), "vkWaitForFences");
        vk(vkResetFences(device, fence), "vkResetFences");
    }

    private void fill(Shared into, int src, int mode) {
        glBindFramebuffer(GL_FRAMEBUFFER, into.fbo);
        glViewport(0, 0, into.width, into.height);
        glBindTexture(GL_TEXTURE_2D, src);
        program.i("u_mode", mode);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    /**
     * Upscales one frame. Returns the OpenGL texture with the result, or 0 (DLSS is then off for good).
     *
     * @param viewProj    the camera without its sub-pixel nudge
     * @param viewProjJit the matrix the frame was drawn with
     * @param jitter      the nudge, in render pixels
     */
    int upscale(int colorTex, int depthTex, int rw, int rh, int ow, int oh, int mode, Matrix4f viewProjJit, Matrix4f viewProj,
                Matrix4f proj, float[] jitter, float near, float far, float fovRad, boolean ortho) {
        if (failed) return 0;
        try {
            if (!started) start();
            ensureImages(rw, rh, ow, oh, mode);
            // OpenGL's side: this frame's colour, depth and motion into the shared images
            viewProjJit.invert(inv);
            prevViewProj.mul(inv, reproj);
            glDisable(GL_DEPTH_TEST);
            glDepthMask(false);
            glDisable(GL_CULL_FACE);
            glDisable(GL_BLEND);
            glDisable(GL_SCISSOR_TEST);
            glDisable(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_COVERAGE);
            glColorMask(true, true, true, true);
            glBindVertexArray(vao);
            org.lwjgl.opengl.GL33.glBindSampler(0, 0);
            glUseProgram(program.id);
            glActiveTexture(GL_TEXTURE0);
            program.i("u_src", 0);
            program.mat4("u_reproj", reproj.get(m16));
            program.vec2("u_size", rw, rh);
            fill(color, colorTex, 0);
            fill(depth, depthTex, 1);
            fill(motion, depthTex, 2);
            glBindTexture(GL_TEXTURE_2D, 0);
            glBindVertexArray(0);
            glDepthMask(true);
            glFinish();

            // Vulkan's side
            ByteBuffer c = constants;
            proj.get(m16);
            for (int i = 0; i < 16; i++) c.putFloat(32 + i * 4, m16[i]);
            new Matrix4f(proj).invert().get(m16);
            for (int i = 0; i < 16; i++) c.putFloat(96 + i * 4, m16[i]);
            for (int i = 0; i < 4; i++) c.putFloat(160 + i * 20, 1f);   // clipToLensClip: none
            reproj.get(m16);
            for (int i = 0; i < 16; i++) c.putFloat(224 + i * 4, m16[i]);
            new Matrix4f(reproj).invert().get(m16);
            for (int i = 0; i < 16; i++) c.putFloat(288 + i * 4, m16[i]);
            c.putFloat(352, jitter[0]).putFloat(356, jitter[1]);
            c.putFloat(360, 1f / rw).putFloat(364, 1f / rh);
            c.putFloat(368, 0f).putFloat(372, 0f);
            c.putFloat(392, 1f).putFloat(400, 1f).putFloat(420, 1f);
            c.putFloat(424, near).putFloat(428, far).putFloat(432, fovRad).putFloat(436, (float) ow / oh).putFloat(440, -1e9f);
            c.put(444, (byte) 0).put(445, (byte) 1).put(446, (byte) 0).put(447, (byte) (resetNext ? 1 : 0));
            c.put(448, (byte) (ortho ? 1 : 0)).put(449, (byte) 0).put(450, (byte) 0);
            c.putFloat(452, 40f);
            ByteBuffer slot = BufferUtils.createByteBuffer(8), index = BufferUtils.createByteBuffer(4);
            index.putInt(0, frameIndex++);
            sl(JNI.invokePPI(addr(slot), addr(index), fnToken), "slGetNewFrameToken");
            long token = slot.getLong(0);
            sl(JNI.invokePPPI(addr(c), token, addr(viewport), fnConstants), "slSetConstants");
            try (MemoryStack s = MemoryStack.stackPush()) {
                begin(s);
                sl(JNI.invokePPPPI(token, addr(viewport), addr(tags), 4, cmd.address(), fnTag), "slSetTagForFrame");
                ByteBuffer inputs = BufferUtils.createByteBuffer(8);
                inputs.putLong(0, addr(viewport));
                sl(JNI.invokePPPPPI(0L, token, addr(inputs), 1L, cmd.address(), fnEvaluate), "slEvaluateFeature");
                submit(s);
            }
            prevViewProj.set(viewProj);
            resetNext = false;
            return output.texture;
        } catch (Throwable t) {
            failed = true;
            cairn.render.RenderStatus.log("DLSS is off for this session: " + t);
            return 0;
        }
    }

    private void closeImages() {
        for (Shared i : new Shared[]{color, depth, motion, output}) if (i != null) i.close();
        color = depth = motion = output = null;
    }
}
