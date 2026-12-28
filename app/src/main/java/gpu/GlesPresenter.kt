package com.backrooms.game
// GlesPresenter.kt - OpenGL ES 3.0 backend. Android only.
// One shader (assets/shaders/scene.glsl, shared with Vulkan) draws either the 3D view from the scene data (presentScene) or a
// frame the CPU drew (present). The GL calls are the ones tools/scene-test/gles-scene-test.cpp makes, which checks them
// against the CPU renderer. Create, present and release must all run on the same thread (an EGL context is bound to it).

import android.content.res.AssetManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLES30
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GlesPresenter(private val surface: Surface, private val w: Int, private val h: Int, private val assets: AssetManager) : FramePresenter {
    override var name = "OpenGL ES"; private set
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var depthBits = 0   // depth buffer of the EGL config (0 = none: no mesh path); declared before init, which runs setup()
    private val tex = IntArray(3)   // 0 scene data, 1 level textures, 2 the CPU's frame
    private var texSerial = -1      // the level textures in the GPU are those of this SceneData.texSerial
    private val dataBuf = direct(Scene.DATA_W * Scene.DATA_H * 16)
    private val texBuf = direct(Scene.TEX_LAYERS * HI_CHAIN * 4)
    private val frameBuf = direct(w * h * 4)
    private val viewBuf = direct(16)
    private val dataF = dataBuf.asFloatBuffer(); private val texI = texBuf.asIntBuffer()   // views: no new objects per frame
    private val frameI = frameBuf.asIntBuffer(); private val viewF = viewBuf.asFloatBuffer()

    init {
        try { setup() } catch (e: Throwable) { release(); throw e }
    }

    private fun setup() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "No EGL display" }
        val ver = IntArray(2)
        check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "eglInitialize failed" }

        var chosen: EGLConfig? = null
        for (depth in intArrayOf(24, 16, 0)) { // a depth buffer is only needed by the voxel-mesh path (presentMesh); take the best one the device has
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, depth,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0)
            if (num[0] > 0 && configs[0] != null) { chosen = configs[0]; depthBits = depth; break }
        }
        val config = chosen ?: error("No EGLConfig for OpenGL ES 3.0")

        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "OpenGL ES 3.0 is not available" }
        eglSurface = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(eglSurface != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed" }
        check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) { "eglMakeCurrent failed" }
        // VSync: 1 = sync to display, 0 = uncapped (driver may still pace). Applied at create; toggle forces a new presenter.
        EGL14.eglSwapInterval(display, if (Settings.vsync) 1 else 0)

        val scene = assets.open("shaders/scene.glsl").bufferedReader().use { it.readText() }
        program = link(VERT, FRAG_PREFIX + scene)
        GLES20.glUseProgram(program)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uData"), 0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTex"), 1)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uFrame"), 2)

        GLES20.glGenTextures(3, tex, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA32F, Scene.DATA_W, Scene.DATA_H, 0, GLES20.GL_RGBA, GLES20.GL_FLOAT, null)
        params(GLES20.GL_TEXTURE_2D, GLES20.GL_NEAREST, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, tex[1])
        GLES30.glTexStorage3D(GLES30.GL_TEXTURE_2D_ARRAY, Scene.TEX_MIPS, GLES30.GL_RGBA8, Scene.TEX_SIZE, Scene.TEX_SIZE, Scene.TEX_LAYERS)
        params(GLES30.GL_TEXTURE_2D_ARRAY, GLES20.GL_NEAREST, GLES20.GL_REPEAT)
        // the shader picks the mip itself (texelFetch), which needs a mipmapping min filter to see the levels
        GLES20.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST_MIPMAP_NEAREST)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[2])
        GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        params(GLES20.GL_TEXTURE_2D, GLES20.GL_LINEAR, GLES20.GL_CLAMP_TO_EDGE)   // a CPU frame is scaled smoothly
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
        val mode = if (Settings.vsync) "VSync" else "uncapped"
        name = "OpenGL ES (${GLES20.glGetString(GLES20.GL_RENDERER) ?: "?"}, $mode)"
    }

    override fun presentScene(scene: SceneData, viewW: Int, viewH: Int): Boolean {
        if (display == EGL14.EGL_NO_DISPLAY) return false
        useScene()
        scene.put(Scene.VIEW, viewW.toDouble(), viewH.toDouble(), 0.0, 0.0)   // view size, mode 0 = scene
        dataF.clear(); dataF.put(scene.f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, Scene.DATA_W, Scene.DATA_H, GLES20.GL_RGBA, GLES20.GL_FLOAT, dataBuf)
        if (scene.texSerial != texSerial) {
            texI.clear(); texI.put(scene.tex)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, tex[1])
            var at = 0
            for (m in 0 until Scene.TEX_MIPS) {   // scene.tex holds mip 0 of every layer, then mip 1, ...
                val size = Scene.TEX_SIZE shr m
                texBuf.position(at * 4)
                GLES30.glTexSubImage3D(GLES30.GL_TEXTURE_2D_ARRAY, m, 0, 0, 0, size, size, Scene.TEX_LAYERS, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, texBuf)
                at += size * size * Scene.TEX_LAYERS
            }
            texBuf.position(0)
            texSerial = scene.texSerial
        }
        return draw(viewW, viewH)
    }

    override fun present(px: IntArray, viewW: Int, viewH: Int): Boolean {
        if (display == EGL14.EGL_NO_DISPLAY) return false
        useScene()
        // 0xAARRGGBB ints are B,G,R,A in memory (little endian); the shader swaps R and B back, so no per-pixel work here.
        frameI.clear(); frameI.put(px, 0, w * h)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[2])
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, frameBuf)
        // mode 1: of the scene data, the shader only reads the texel with the view size and the mode
        viewF.clear(); viewF.put(viewW.toFloat()); viewF.put(viewH.toFloat()); viewF.put(1f); viewF.put(0f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, Scene.VIEW, 0, 1, 1, GLES20.GL_RGBA, GLES20.GL_FLOAT, viewBuf)
        return draw(viewW, viewH)
    }

    private fun draw(viewW: Int, viewH: Int): Boolean {
        GLES20.glViewport(0, 0, viewW, viewH)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)   // one triangle covers the screen; the shader does the rest
        return EGL14.eglSwapBuffers(display, eglSurface)
    }

    // ---- open worlds from voxel meshes (assets/shaders/mesh.glsl). tools/scene-test/gles-mesh-test.cpp makes the same GL calls ----
    private var meshTried = false; private var meshProgram = 0; private var meshUsed = false
    private val mtex = IntArray(5)   // 0 wall atlas, 1 baked ground tiles, 2 sky, 3 coarse far ground, 4 CPU overlay
    private var atlasRef: Array<IntArray>? = null; private var skyRef: IntArray? = null; private var overlaySize = 0
    private val tileRefs = arrayOfNulls<TerrainBake.Tile>(MeshFrame.GPU_TILE_RING * MeshFrame.GPU_TILE_RING)
    private val chunkGl = HashMap<ChunkMesh, IntArray>()           // chunk -> [vao, vbo]
    private val dynVao = IntArray(2); private val dynVbo = IntArray(2) // 0 baked-ground quads, 1 far plane
    private var emptyVao = 0
    private var uVP = -1; private var uP = -1; private var uKind = -1; private var uPost = -1; private var uSeed = -1
    private var meshFrameNo = 0
    private var vboBuf: ByteBuffer = direct(1 shl 16)
    private val coarseBuf = direct(64 * 64 * 4)
    private val tileBuf = direct(TerrainBake.SZ * TerrainBake.SZ * 4)

    /** True when this device can draw meshes: a depth buffer and a mesh shader that compiled (tried once, on the render thread). */
    override val supportsMesh: Boolean get() {
        if (!meshTried) { meshTried = true; if (depthBits > 0) try { meshInit() } catch (_: Throwable) { meshProgram = 0; GLES20.glUseProgram(program) } }
        return meshProgram != 0
    }

    private fun useScene() {
        if (!meshUsed) return
        meshUsed = false
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, tex[1])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[2])
    }

    private fun meshInit() {
        val src = assets.open("shaders/mesh.glsl").bufferedReader().use { it.readText() }
        val p = link("#version 300 es\n#define VERTEX\n" + src, "#version 300 es\n#define FRAGMENT\n" + src)
        GLES20.glUseProgram(p)
        for ((n, i) in listOf("uAtlas" to 0, "uTiles" to 1, "uSky" to 2, "uCoarse" to 3, "uOverlay" to 4)) GLES20.glUniform1i(GLES20.glGetUniformLocation(p, n), i)
        uVP = GLES20.glGetUniformLocation(p, "uVP"); uP = GLES20.glGetUniformLocation(p, "uP"); uKind = GLES20.glGetUniformLocation(p, "uKind")
        uPost = GLES20.glGetUniformLocation(p, "uPost"); uSeed = GLES20.glGetUniformLocation(p, "uSeed")
        GLES20.glGenTextures(5, mtex, 0)
        // baked ground tiles: SZ x SZ, LODS mip levels, one layer per slot of the GPU ring
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, mtex[1])
        GLES30.glTexStorage3D(GLES30.GL_TEXTURE_2D_ARRAY, TerrainBake.LODS, GLES30.GL_RGBA8, TerrainBake.SZ, TerrainBake.SZ, MeshFrame.GPU_TILE_RING * MeshFrame.GPU_TILE_RING)
        meshTexParams(GLES30.GL_TEXTURE_2D_ARRAY, GLES20.GL_LINEAR_MIPMAP_LINEAR, GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_CLAMP_TO_EDGE)
        // coarse far ground: 64 x 64, wraps like the ring it is indexed by
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mtex[3])
        GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, 64, 64)
        meshTexParams(GLES20.GL_TEXTURE_2D, GLES20.GL_LINEAR, GLES20.GL_REPEAT, GLES20.GL_REPEAT)
        val a = IntArray(1)
        GLES30.glGenVertexArrays(1, a, 0); emptyVao = a[0]
        for (i in 0 until 2) { GLES30.glGenVertexArrays(1, a, 0); dynVao[i] = a[0]; GLES20.glGenBuffers(1, a, 0); dynVbo[i] = a[0]; GLES30.glBindVertexArray(dynVao[i]); GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, dynVbo[i]); meshAttribs() }
        GLES30.glBindVertexArray(0)
        meshProgram = p
        GLES20.glUseProgram(program)
    }

    /** Texture parameters; the CPU's ARGB ints are BGRA in memory, so red and blue are swizzled back. */
    private fun meshTexParams(target: Int, minFilter: Int, wrapS: Int, wrapT: Int) {
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, minFilter); GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, wrapS); GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, wrapT)
        GLES20.glTexParameteri(target, GLES30.GL_TEXTURE_SWIZZLE_R, GLES30.GL_BLUE); GLES20.glTexParameteri(target, GLES30.GL_TEXTURE_SWIZZLE_B, GLES30.GL_RED)
    }

    private fun meshAttribs() {
        val stride = VoxelMesh.STRIDE * 4
        GLES20.glEnableVertexAttribArray(0); GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, stride, 0)
        GLES20.glEnableVertexAttribArray(1); GLES20.glVertexAttribPointer(1, 3, GLES20.GL_FLOAT, false, stride, 12)
        GLES20.glEnableVertexAttribArray(2); GLES20.glVertexAttribPointer(2, 1, GLES20.GL_FLOAT, false, stride, 24)
    }

    /** Fills the bound ARRAY_BUFFER with `count` vertices. */
    private fun uploadVerts(a: FloatArray, count: Int, usage: Int) {
        val bytes = count * VoxelMesh.STRIDE * 4
        if (vboBuf.capacity() < bytes) vboBuf = direct(bytes + (bytes shr 1))
        vboBuf.clear(); vboBuf.asFloatBuffer().put(a, 0, count * VoxelMesh.STRIDE); vboBuf.position(0); vboBuf.limit(bytes)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, bytes, vboBuf, usage)
    }

    private fun newTexture(unit: Int, target: Int, slot: Int): Int {
        GLES20.glDeleteTextures(1, intArrayOf(mtex[slot]), 0)
        val t = IntArray(1); GLES20.glGenTextures(1, t, 0); mtex[slot] = t[0]
        GLES20.glActiveTexture(unit); GLES20.glBindTexture(target, t[0]); return t[0]
    }

    override fun presentMesh(frame: MeshFrame, overlay: IntArray?, viewW: Int, viewH: Int): Boolean {
        if (display == EGL14.EGL_NO_DISPLAY || !supportsMesh) return false
        GLES20.glUseProgram(meshProgram); meshUsed = true
        // wall atlas (once per level): mipmapped
        if (atlasRef !== frame.atlas) {
            val n = frame.atlas.size
            newTexture(GLES20.GL_TEXTURE0, GLES30.GL_TEXTURE_2D_ARRAY, 0)
            GLES30.glTexStorage3D(GLES30.GL_TEXTURE_2D_ARRAY, 7, GLES30.GL_RGBA8, 64, 64, n)
            val buf = direct(64 * 64 * 4); val ib = buf.asIntBuffer()
            for (i in 0 until n) { ib.clear(); ib.put(frame.atlas[i], 0, 4096); buf.position(0); buf.limit(64 * 64 * 4); GLES30.glTexSubImage3D(GLES30.GL_TEXTURE_2D_ARRAY, 0, 0, 0, i, 64, 64, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf) }
            GLES20.glGenerateMipmap(GLES30.GL_TEXTURE_2D_ARRAY)
            meshTexParams(GLES30.GL_TEXTURE_2D_ARRAY, GLES20.GL_LINEAR_MIPMAP_LINEAR, GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_CLAMP_TO_EDGE)
            atlasRef = frame.atlas
        }
        // sky panorama (once per level)
        if (skyRef !== frame.sky) {
            newTexture(GLES20.GL_TEXTURE2, GLES20.GL_TEXTURE_2D, 2)
            GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, frame.skyW, frame.skyH)
            val buf = direct(frame.skyW * frame.skyH * 4); buf.asIntBuffer().put(frame.sky, 0, frame.skyW * frame.skyH); buf.position(0)
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, frame.skyW, frame.skyH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            meshTexParams(GLES20.GL_TEXTURE_2D, GLES20.GL_LINEAR, GLES20.GL_REPEAT, GLES20.GL_CLAMP_TO_EDGE)
            skyRef = frame.sky
        }
        // baked ground tiles: only the ones the GPU does not have yet
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, mtex[1])
        for (tl in frame.tiles) {
            val layer = MeshFrame.layerOf(tl.cx, tl.cy)
            if (tileRefs[layer] === tl) continue
            for (l in 0 until TerrainBake.LODS) {
                val n = TerrainBake.SZ shr l
                tileBuf.clear(); tileBuf.asIntBuffer().put(tl.mips[l], 0, n * n); tileBuf.position(0); tileBuf.limit(n * n * 4)
                GLES30.glTexSubImage3D(GLES30.GL_TEXTURE_2D_ARRAY, l, 0, 0, layer, n, n, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, tileBuf)
            }
            tileRefs[layer] = tl
        }
        // coarse far ground
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mtex[3])
        coarseBuf.clear(); coarseBuf.asIntBuffer().put(frame.coarse, 0, 4096); coarseBuf.position(0)
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, 64, 64, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, coarseBuf)
        // the CPU overlay
        if (overlay != null) {
            if (overlaySize != viewW * viewH) {
                newTexture(GLES20.GL_TEXTURE4, GLES20.GL_TEXTURE_2D, 4)
                GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, viewW, viewH)
                meshTexParams(GLES20.GL_TEXTURE_2D, GLES20.GL_LINEAR, GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_CLAMP_TO_EDGE)
                overlaySize = viewW * viewH
            }
            frameI.clear(); frameI.put(overlay, 0, viewW * viewH); frameBuf.position(0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE4); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mtex[4])
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, viewW, viewH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, frameBuf)
        }
        // the textures stay on their units 0..4 for the draw calls
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, mtex[0])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, mtex[1])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mtex[2])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mtex[3])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE4); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mtex[4])
        // chunk meshes: upload new ones, free the ones that left
        val live = HashSet<ChunkMesh>(frame.chunks)
        val it = chunkGl.entries.iterator()
        while (it.hasNext()) { val e = it.next(); if (e.key !in live) { GLES30.glDeleteVertexArrays(1, intArrayOf(e.value[0]), 0); GLES20.glDeleteBuffers(1, intArrayOf(e.value[1]), 0); it.remove() } }
        for (c in frame.chunks) {
            if (c.count == 0 || chunkGl.containsKey(c)) continue
            val ids = IntArray(2); GLES30.glGenVertexArrays(1, ids, 0); GLES20.glGenBuffers(1, ids, 1)
            GLES30.glBindVertexArray(ids[0]); GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[1]); uploadVerts(c.verts, c.count, GLES20.GL_STATIC_DRAW); meshAttribs()
            chunkGl[c] = ids
        }
        // per-frame quads: baked ground tiles and the far plane
        GLES30.glBindVertexArray(dynVao[0]); GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, dynVbo[0]); uploadVerts(frame.tileVerts, frame.tileVertCount, GLES20.GL_DYNAMIC_DRAW)
        GLES30.glBindVertexArray(dynVao[1]); GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, dynVbo[1]); uploadVerts(frame.farVerts, 6, GLES20.GL_DYNAMIC_DRAW)

        val u = frame.uniforms.copyOf(); u[29] = viewW.toFloat(); u[30] = viewH.toFloat()
        GLES20.glUniformMatrix4fv(uVP, 1, false, frame.matrix, 0); GLES20.glUniform4fv(uP, MeshFrame.UNIFORMS / 4, u, 0)
        GLES20.glViewport(0, 0, viewW, viewH); GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClearDepthf(1f)
        GLES20.glDepthMask(true); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT); GLES20.glDisable(GLES20.GL_CULL_FACE)
        // sky everywhere, then far ground, baked tiles (nudged forward so they win over the far plane), then walls
        GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glUniform1i(uKind, 3); GLES30.glBindVertexArray(emptyVao); GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST); GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glUniform1i(uKind, 2); GLES30.glBindVertexArray(dynVao[1]); GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        if (frame.tileVertCount > 0) {
            GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL); GLES20.glPolygonOffset(-1f, -1f)
            GLES20.glUniform1i(uKind, 1); GLES30.glBindVertexArray(dynVao[0]); GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, frame.tileVertCount)
            GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)
        }
        GLES20.glUniform1i(uKind, 0)
        for (c in frame.chunks) { val ids = chunkGl[c] ?: continue; GLES30.glBindVertexArray(ids[0]); GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, c.count) }
        // CPU overlay, then the post effects as blend passes (vignette multiplies; grain / red pulse / flash add; negative grain subtracts)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false); GLES20.glEnable(GLES20.GL_BLEND); GLES30.glBindVertexArray(emptyVao)
        if (overlay != null) { GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA); GLES20.glUniform1i(uKind, 4); GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3) }
        val ps = frame.post
        GLES20.glUniform4f(uPost, ps[0], ps[1], ps[2], ps[3]); GLES20.glUniform1i(uSeed, meshFrameNo++ * 7919)
        GLES20.glBlendFunc(GLES20.GL_ZERO, GLES20.GL_SRC_COLOR); GLES20.glUniform1i(uKind, 5); GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE); GLES20.glUniform1i(uKind, 6); GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)
        GLES20.glBlendEquation(GLES20.GL_FUNC_REVERSE_SUBTRACT); GLES20.glUniform1i(uKind, 7); GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)
        GLES20.glBlendEquation(GLES20.GL_FUNC_ADD); GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDepthMask(true)
        GLES30.glBindVertexArray(0)
        return EGL14.eglSwapBuffers(display, eglSurface)
    }

    override fun release() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
        display = EGL14.EGL_NO_DISPLAY
        eglSurface = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
    }

    private fun link(vs: String, fs: String): Int {
        val v = shader(GLES20.GL_VERTEX_SHADER, vs)
        val f = shader(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "Program link failed: ${GLES20.glGetProgramInfoLog(p)}" }
        return p
    }

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "Shader compile failed: ${GLES20.glGetShaderInfoLog(s)}" }
        return s
    }

    private fun params(target: Int, filter: Int, wrap: Int) {
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, filter); GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, filter)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, wrap); GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, wrap)
    }

    private companion object {
        fun direct(bytes: Int): ByteBuffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

        const val VERT = """#version 300 es
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}"""
        const val FRAG_PREFIX = "#version 300 es\nprecision highp float;\nprecision highp int;\nprecision highp sampler2D;\nprecision highp sampler2DArray;\n#define GLES 1\n"
    }
}
