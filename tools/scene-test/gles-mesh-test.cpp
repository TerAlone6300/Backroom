// gles-mesh-test.cpp - runs assets/shaders/mesh.glsl (open worlds drawn from voxel meshes) on Mesa's GLES and saves the frame.
// The GL calls here are the ones gpu/GlesPresenter.presentMesh makes, in the same order.
//   ./run-mesh.sh mesh.dump out.ppm        (mesh.dump comes from MeshDump.kt)
#include "common.h"
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <X11/Xlib.h>

struct Reader { const uint8_t* p; template <class T> T get() { T v; std::memcpy(&v, p, sizeof(T)); p += sizeof(T); return v; } const uint32_t* u32(size_t n) { auto* r = reinterpret_cast<const uint32_t*>(p); p += n * 4; return r; } const float* f32(size_t n) { auto* r = reinterpret_cast<const float*>(p); p += n * 4; return r; } };

static GLuint shader(GLenum type, const std::string& src) {
    GLuint s = glCreateShader(type); const char* p = src.c_str(); glShaderSource(s, 1, &p, nullptr); glCompileShader(s);
    GLint ok = 0; glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) { char log[4096]; glGetShaderInfoLog(s, sizeof log, nullptr, log); std::fprintf(stderr, "shader compile failed:\n%s\n", log); std::exit(1); }
    return s;
}
static std::vector<uint8_t> rgba(const uint32_t* argb, size_t n) { std::vector<uint8_t> o(n * 4); for (size_t i = 0; i < n; i++) { uint32_t c = argb[i]; o[i * 4] = c >> 16; o[i * 4 + 1] = c >> 8; o[i * 4 + 2] = c; o[i * 4 + 3] = c >> 24; } return o; }

int main(int argc, char** argv) {
    if (argc < 3) { std::fprintf(stderr, "usage: gles-mesh-test mesh.dump out.ppm\n"); return 2; }
    std::vector<uint8_t> file = readFile(argv[1]); Reader r{file.data()};
    if (r.get<int32_t>() != 0x4853454D) { std::fprintf(stderr, "bad dump\n"); return 2; }
    int W = r.get<int32_t>(), H = r.get<int32_t>();
    const float* mat = r.f32(16); const float* uni = r.f32(kMeshUniforms);
    int nAtlas = r.get<int32_t>(); const uint32_t* atlas = r.u32(size_t(nAtlas) * 4096);
    int skyW = r.get<int32_t>(), skyH = r.get<int32_t>(); const uint32_t* sky = r.u32(size_t(skyW) * skyH);
    const uint32_t* coarse = r.u32(4096);

    Display* xd = XOpenDisplay(nullptr); if (!xd) { std::fprintf(stderr, "no X display\n"); return 2; }
    Window win = XCreateSimpleWindow(xd, DefaultRootWindow(xd), 0, 0, W, H, 0, 0, 0);
    XSelectInput(xd, win, StructureNotifyMask); XMapWindow(xd, win);
    for (XEvent e;;) { XNextEvent(xd, &e); if (e.type == MapNotify) break; }
    EGLDisplay dpy = eglGetDisplay((EGLNativeDisplayType)xd); EGLint maj, min;
    if (!eglInitialize(dpy, &maj, &min)) { std::fprintf(stderr, "eglInitialize failed\n"); return 1; }
    eglBindAPI(EGL_OPENGL_ES_API);
    const EGLint ca[] = {EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 24, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_NONE};
    EGLConfig cfg; EGLint nc = 0; eglChooseConfig(dpy, ca, &cfg, 1, &nc); if (!nc) { std::fprintf(stderr, "no ES 3.0 config with a depth buffer\n"); return 1; }
    const EGLint xa[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLContext ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, xa); EGLSurface surf = eglCreateWindowSurface(dpy, cfg, (EGLNativeWindowType)win, nullptr);
    if (ctx == EGL_NO_CONTEXT || surf == EGL_NO_SURFACE || !eglMakeCurrent(dpy, surf, surf, ctx)) { std::fprintf(stderr, "EGL setup failed\n"); return 1; }
    std::printf("GL: %s / %s\n", glGetString(GL_RENDERER), glGetString(GL_VERSION));

    std::string glsl; { std::ifstream f("../../app/src/main/assets/shaders/mesh.glsl"); glsl.assign(std::istreambuf_iterator<char>(f), std::istreambuf_iterator<char>()); }
    GLuint prog = glCreateProgram();
    glAttachShader(prog, shader(GL_VERTEX_SHADER, "#version 300 es\n#define VERTEX\n" + glsl)); glAttachShader(prog, shader(GL_FRAGMENT_SHADER, "#version 300 es\n#define FRAGMENT\n" + glsl));
    glLinkProgram(prog); GLint ok = 0; glGetProgramiv(prog, GL_LINK_STATUS, &ok);
    if (!ok) { char log[4096]; glGetProgramInfoLog(prog, sizeof log, nullptr, log); std::fprintf(stderr, "link failed:\n%s\n", log); return 1; }
    glUseProgram(prog);
    glUniform1i(glGetUniformLocation(prog, "uAtlas"), 0); glUniform1i(glGetUniformLocation(prog, "uTiles"), 1); glUniform1i(glGetUniformLocation(prog, "uSky"), 2);
    glUniform1i(glGetUniformLocation(prog, "uCoarse"), 3); glUniform1i(glGetUniformLocation(prog, "uOverlay"), 4);

    GLuint tex[5]; glGenTextures(5, tex);
    // 0: wall atlas (mipmapped), 64 x 64 per layer
    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D_ARRAY, tex[0]); glTexStorage3D(GL_TEXTURE_2D_ARRAY, 7, GL_RGBA8, 64, 64, nAtlas);
    for (int i = 0; i < nAtlas; i++) { auto b = rgba(atlas + size_t(i) * 4096, 4096); glTexSubImage3D(GL_TEXTURE_2D_ARRAY, 0, 0, 0, i, 64, 64, 1, GL_RGBA, GL_UNSIGNED_BYTE, b.data()); }
    glGenerateMipmap(GL_TEXTURE_2D_ARRAY);
    glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR); glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    // 1: baked ground tiles, 272 x 272, 4 mip levels, 64 layers
    const int SZ = 272; glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D_ARRAY, tex[1]); glTexStorage3D(GL_TEXTURE_2D_ARRAY, 4, GL_RGBA8, SZ, SZ, 64);
    glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR); glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    int nTiles = r.get<int32_t>();
    for (int i = 0; i < nTiles; i++) {
        int cx = r.get<int32_t>(), cy = r.get<int32_t>(); int layer = ((cx & 7) * 8) + (cy & 7);
        for (int l = 0; l < 4; l++) { int n = SZ >> l; auto b = rgba(r.u32(size_t(n) * n), size_t(n) * n); glTexSubImage3D(GL_TEXTURE_2D_ARRAY, l, 0, 0, layer, n, n, 1, GL_RGBA, GL_UNSIGNED_BYTE, b.data()); }
    }
    // 2: sky panorama
    glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, tex[2]); glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, skyW, skyH);
    { auto b = rgba(sky, size_t(skyW) * skyH); glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, skyW, skyH, GL_RGBA, GL_UNSIGNED_BYTE, b.data()); }
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    // 3: coarse far ground
    glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_2D, tex[3]); glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, 64, 64);
    { auto b = rgba(coarse, 4096); glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 64, 64, GL_RGBA, GL_UNSIGNED_BYTE, b.data()); }
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);

    const int STRIDE = 7 * 4;
    int nTv = r.get<int32_t>(); const float* tv = r.f32(size_t(nTv) * 7); const float* fv = r.f32(6 * 7);
    int nWalls = r.get<int32_t>(); const float* wv = r.f32(size_t(nWalls) * 7);
    const float* post = r.f32(4); const uint32_t* overlay = r.u32(size_t(W) * H);
    GLuint vao[3], vbo[3]; glGenVertexArrays(3, vao); glGenBuffers(3, vbo);
    const float* srcs[3] = {wv, tv, fv}; size_t counts[3] = {size_t(nWalls), size_t(nTv), 6};
    for (int i = 0; i < 3; i++) {
        glBindVertexArray(vao[i]); glBindBuffer(GL_ARRAY_BUFFER, vbo[i]); glBufferData(GL_ARRAY_BUFFER, counts[i] * STRIDE + 4, srcs[i], GL_STATIC_DRAW);
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, STRIDE, (void*)0);
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 3, GL_FLOAT, GL_FALSE, STRIDE, (void*)12);
        glEnableVertexAttribArray(2); glVertexAttribPointer(2, 1, GL_FLOAT, GL_FALSE, STRIDE, (void*)24);
    }
    // 4: the CPU overlay (sprites, particles, HUD): straight alpha, alpha 0 = transparent
    glActiveTexture(GL_TEXTURE4); glBindTexture(GL_TEXTURE_2D, tex[4]); glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, W, H);
    { auto b = rgba(overlay, size_t(W) * H); glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, b.data()); }
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    GLuint emptyVao; glGenVertexArrays(1, &emptyVao);

    float u[kMeshUniforms]; std::memcpy(u, uni, sizeof u); u[29] = float(W); u[30] = float(H);
    glUniformMatrix4fv(glGetUniformLocation(prog, "uVP"), 1, GL_FALSE, mat); glUniform4fv(glGetUniformLocation(prog, "uP"), kMeshUniforms / 4, u);
    GLint kindLoc = glGetUniformLocation(prog, "uKind");
    glViewport(0, 0, W, H); glClearColor(0, 0, 0, 1); glClearDepthf(1.0f); glDepthMask(GL_TRUE); glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    glDisable(GL_CULL_FACE);
    // sky: everywhere, no depth
    glDisable(GL_DEPTH_TEST); glUniform1i(kindLoc, 3); glBindVertexArray(emptyVao); glDrawArrays(GL_TRIANGLES, 0, 3);
    glEnable(GL_DEPTH_TEST); glDepthFunc(GL_LEQUAL);
    glUniform1i(kindLoc, 2); glBindVertexArray(vao[2]); glDrawArrays(GL_TRIANGLES, 0, 6);                    // far ground
    glEnable(GL_POLYGON_OFFSET_FILL); glPolygonOffset(-1.0f, -1.0f);
    if (nTv) { glUniform1i(kindLoc, 1); glBindVertexArray(vao[1]); glDrawArrays(GL_TRIANGLES, 0, nTv); }       // baked ground tiles
    glDisable(GL_POLYGON_OFFSET_FILL);
    if (nWalls) { glUniform1i(kindLoc, 0); glBindVertexArray(vao[0]); glDrawArrays(GL_TRIANGLES, 0, nWalls); } // walls
    // post effects as blend passes: multiply by the vignette, add grain / red pulse / flash, subtract the negative grain
    glDisable(GL_DEPTH_TEST); glDepthMask(GL_FALSE); glEnable(GL_BLEND); glBindVertexArray(emptyVao);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA); glUniform1i(kindLoc, 4); glDrawArrays(GL_TRIANGLES, 0, 3);   // the CPU overlay
    glUniform4f(glGetUniformLocation(prog, "uPost"), post[0], post[1], post[2], post[3]); glUniform1i(glGetUniformLocation(prog, "uSeed"), 12345);
    glBlendFunc(GL_ZERO, GL_SRC_COLOR); glUniform1i(kindLoc, 5); glDrawArrays(GL_TRIANGLES, 0, 3);
    glBlendFunc(GL_ONE, GL_ONE); glUniform1i(kindLoc, 6); glDrawArrays(GL_TRIANGLES, 0, 3);
    glBlendEquation(GL_FUNC_REVERSE_SUBTRACT); glUniform1i(kindLoc, 7); glDrawArrays(GL_TRIANGLES, 0, 3);
    glBlendEquation(GL_FUNC_ADD); glDisable(GL_BLEND);
    glFinish();
    std::vector<uint8_t> raw(size_t(W) * H * 4); glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, raw.data());
    std::vector<uint32_t> px(size_t(W) * H);
    for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) { const uint8_t* s = &raw[(size_t(H - 1 - y) * W + x) * 4]; px[size_t(y) * W + x] = (uint32_t(s[0]) << 16) | (uint32_t(s[1]) << 8) | s[2]; }
    savePpm(argv[2], px, W, H);
    std::printf("saved %s (%dx%d)  walls=%d verts  tiles=%d (%d verts)\n", argv[2], W, H, nWalls, nTiles, nTv);
    return 0;
}
