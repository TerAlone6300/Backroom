// vk-mesh-test.cpp - runs the Vulkan mesh path (VkFramePresenter::presentMesh, SPIR-V built from assets/shaders/mesh.glsl) on software Vulkan and saves the frame.
// The same dump gles-mesh-test reads (MeshDump.kt); the window must be as large as the frame.
//   ./run-vk-mesh.sh mesh.dump out.ppm
#define VK_USE_PLATFORM_XLIB_KHR
#include "../../app/src/main/cpp/vk_core.h"

#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <unistd.h>

#include "common.h"

struct Reader { const uint8_t* p; template <class T> T get() { T v; std::memcpy(&v, p, sizeof(T)); p += sizeof(T); return v; } const uint32_t* u32(size_t n) { auto* r = reinterpret_cast<const uint32_t*>(p); p += n * 4; return r; } const float* f32(size_t n) { auto* r = reinterpret_cast<const float*>(p); p += n * 4; return r; } };

int main(int argc, char** argv) {
    if (argc < 3) { std::fprintf(stderr, "usage: vk-mesh-test mesh.dump out.ppm\n"); return 2; }
    std::vector<uint8_t> file = readFile(argv[1]); Reader r{file.data()};
    if (r.get<int32_t>() != 0x4853454D) { std::fprintf(stderr, "bad dump\n"); return 2; }
    int W = r.get<int32_t>(), H = r.get<int32_t>();
    const float* mat = r.f32(16); const float* uni = r.f32(kMeshUniforms);
    int nAtlas = r.get<int32_t>(); const uint32_t* atlas = r.u32(size_t(nAtlas) * 4096);
    int skyW = r.get<int32_t>(), skyH = r.get<int32_t>(); const uint32_t* sky = r.u32(size_t(skyW) * skyH);
    const uint32_t* coarse = r.u32(4096);
    const int SZ = 272;
    int nTiles = r.get<int32_t>(); std::vector<VkFramePresenter::MeshInput::Tile> tiles;
    for (int i = 0; i < nTiles; i++) {
        int cx = r.get<int32_t>(), cy = r.get<int32_t>(); VkFramePresenter::MeshInput::Tile t{}; t.layer = ((cx & 7) * 8) + (cy & 7);
        for (int l = 0; l < 4; l++) { int n = SZ >> l; t.mip[l] = r.u32(size_t(n) * n); }
        tiles.push_back(t);
    }
    int nTv = r.get<int32_t>(); const float* tv = r.f32(size_t(nTv) * 7); const float* fv = r.f32(6 * 7);
    int nWalls = r.get<int32_t>(); const float* wv = r.f32(size_t(nWalls) * 7);
    const float* post = r.f32(4); const uint32_t* overlay = r.u32(size_t(W) * H);

    Display* d = XOpenDisplay(nullptr); if (!d) { std::fprintf(stderr, "no X display\n"); return 2; }
    Window w = XCreateSimpleWindow(d, DefaultRootWindow(d), 0, 0, W, H, 0, 0, 0);
    XSelectInput(d, w, StructureNotifyMask); XMapWindow(d, w);
    for (XEvent e;;) { XNextEvent(d, &e); if (e.type == MapNotify) break; }

    VkFramePresenter p;
    bool ok = p.init({VK_KHR_XLIB_SURFACE_EXTENSION_NAME}, [d, w](VkInstance inst, PFN_vkGetInstanceProcAddr gipa) -> VkSurfaceKHR {
        auto create = reinterpret_cast<PFN_vkCreateXlibSurfaceKHR>(gipa(inst, "vkCreateXlibSurfaceKHR"));
        VkXlibSurfaceCreateInfoKHR ci{VK_STRUCTURE_TYPE_XLIB_SURFACE_CREATE_INFO_KHR}; ci.dpy = d; ci.window = w;
        VkSurfaceKHR s = VK_NULL_HANDLE; return create && create(inst, &ci, nullptr, &s) == VK_SUCCESS ? s : VK_NULL_HANDLE; }, W, H);
    if (!ok) { std::fprintf(stderr, "Vulkan init failed: %s\n", p.error().c_str()); return 1; }
    if (!p.supportsMesh()) { std::fprintf(stderr, "this device cannot draw meshes\n"); return 1; }
    std::printf("device: %s, frame %dx%d\n", p.deviceName().c_str(), W, H);

    // frame 1 uploads everything; the later ones send nothing new (same versions) and must still show the same picture
    for (int i = 0; i < 4; i++) {
        VkFramePresenter::MeshInput in;
        in.matrix = mat; in.uniforms = uni; in.post = post; in.coarse = coarse;
        in.atlasVersion = 1; in.atlasLayers = nAtlas; in.skyVersion = 1; in.skyW = skyW; in.skyH = skyH;
        if (i == 0) { in.atlas = atlas; in.sky = sky; in.tiles = tiles; }
        in.wallVerts = wv; in.wallVertCount = nWalls; in.tileVerts = tv; in.tileVertCount = nTv; in.farVerts = fv;
        in.overlay = [&](void* dst, size_t bytes) { std::memcpy(dst, overlay, std::min(bytes, size_t(W) * H * 4)); };
        int res = 2; for (int tries = 0; tries < 20 && res == 2; tries++) { res = p.presentMesh(in, W, H); XSync(d, False); usleep(20000); }
        if (res == 0) { std::fprintf(stderr, "presentMesh failed: %s\n", p.error().c_str()); return 1; }
    }
    usleep(100000);
    XImage* im = XGetImage(d, w, 0, 0, W, H, AllPlanes, ZPixmap);
    std::FILE* f = std::fopen(argv[2], "wb"); std::fprintf(f, "P6\n%d %d\n255\n", W, H);
    for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) { unsigned long px = XGetPixel(im, x, y); unsigned char c[3] = {uint8_t(px >> 16), uint8_t(px >> 8), uint8_t(px)}; std::fwrite(c, 1, 3, f); }
    std::fclose(f); XDestroyImage(im);
    std::printf("saved %s (%dx%d)  walls=%d verts  tiles=%d (%d verts)\n", argv[2], W, H, nWalls, nTiles, nTv);
    return 0;
}
