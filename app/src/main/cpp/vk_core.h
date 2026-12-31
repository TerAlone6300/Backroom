#pragma once
// vk_core.h - Vulkan backend that shows one CPU-rendered frame (w x h, 0xAARRGGBB pixels) stretched over a surface.
// No JNI and no platform headers here: the caller supplies a surface factory, so the same code runs on Android
// (vk_jni.cpp) and on a Linux desktop (tools/vk-host-test).
//
// libvulkan is loaded with dlopen instead of being linked: the NDK only offers -lvulkan from API 24, the game's
// minSdk is 21, and this way a device without Vulkan simply fails init() and the app falls back to another backend.
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>

#include <array>
#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

#define VK_INSTANCE_FNS(X)                                                                                         \
    X(DestroyInstance) X(EnumeratePhysicalDevices) X(GetPhysicalDeviceProperties)                                  \
    X(GetPhysicalDeviceQueueFamilyProperties) X(GetPhysicalDeviceMemoryProperties)                                 \
    X(GetPhysicalDeviceSurfaceSupportKHR) X(GetPhysicalDeviceSurfaceCapabilitiesKHR)                               \
    X(GetPhysicalDeviceSurfaceFormatsKHR) X(GetPhysicalDeviceSurfacePresentModesKHR)                               \
    X(EnumerateDeviceExtensionProperties) X(CreateDevice)                                                          \
    X(GetDeviceProcAddr) X(DestroySurfaceKHR) X(GetPhysicalDeviceFormatProperties)

#define VK_DEVICE_FNS(X)                                                                                           \
    X(DestroyDevice) X(GetDeviceQueue) X(DeviceWaitIdle) X(CreateSwapchainKHR) X(DestroySwapchainKHR)              \
    X(GetSwapchainImagesKHR) X(AcquireNextImageKHR) X(QueuePresentKHR) X(QueueSubmit) X(CreateImage)               \
    X(DestroyImage) X(GetImageMemoryRequirements) X(AllocateMemory) X(FreeMemory) X(BindImageMemory)               \
    X(CreateImageView) X(DestroyImageView) X(CreateBuffer) X(DestroyBuffer) X(GetBufferMemoryRequirements)         \
    X(BindBufferMemory) X(MapMemory) X(UnmapMemory) X(CreateSampler) X(DestroySampler) X(CreateRenderPass)         \
    X(DestroyRenderPass) X(CreateFramebuffer) X(DestroyFramebuffer) X(CreateShaderModule)                          \
    X(DestroyShaderModule) X(CreateDescriptorSetLayout) X(DestroyDescriptorSetLayout) X(CreateDescriptorPool)      \
    X(DestroyDescriptorPool) X(AllocateDescriptorSets) X(UpdateDescriptorSets) X(CreatePipelineLayout)             \
    X(DestroyPipelineLayout) X(CreateGraphicsPipelines) X(DestroyPipeline) X(CreateCommandPool)                    \
    X(DestroyCommandPool) X(AllocateCommandBuffers) X(BeginCommandBuffer) X(EndCommandBuffer)                      \
    X(CmdPipelineBarrier) X(CmdCopyBufferToImage) X(CmdBeginRenderPass) X(CmdEndRenderPass) X(CmdBindPipeline)    \
    X(CmdBindDescriptorSets) X(CmdSetViewport) X(CmdSetScissor) X(CmdDraw) X(CreateSemaphore)                      \
    X(CmdBindVertexBuffers) X(CmdPushConstants)                                                                    \
    X(DestroySemaphore) X(CreateFence) X(DestroyFence) X(WaitForFences) X(ResetFences)

/** Floats of the mesh uniform block `uP` (assets/shaders/mesh.glsl NU vec4s); core/MeshFrame.kt UNIFORMS is the same number. */
constexpr int kMeshUniformFloats = 68 * 4;

class VkFramePresenter {
public:
    /** Creates the VkSurfaceKHR for an already-created instance. Returns VK_NULL_HANDLE on failure. */
    using SurfaceFactory = std::function<VkSurfaceKHR(VkInstance, PFN_vkGetInstanceProcAddr)>;
    /** Copies exactly frameW*frameH*4 bytes of pixels to dst. */
    using FrameFill = std::function<void(void* dst, size_t bytes)>;

    // Scene data texture (RGBA32F, see core/Scene.kt), the level's texture array, and the CPU-drawn frame.
    static constexpr uint32_t kDataW = 2048, kDataH = 8, kTexLayers = 10, kTexSize = 512, kTexMips = 10;
    static constexpr uint32_t kTexChain = 349525;   // texels of one layer with all its mips (core/HiTex.kt HI_CHAIN)
    static constexpr size_t kDataBytes = size_t(kDataW) * kDataH * 16;
    static constexpr size_t kTexBytes = size_t(kTexLayers) * kTexChain * 4;
    static constexpr int kViewTexel = 12;  // vec4 (view width, view height, mode): written here, not by the caller

    /** One frame. fillData is required. Give fillFrame for a frame the CPU drew (mode 1), fillTex when the textures changed. */
    struct FrameInput {
        std::function<void(void* dst)> fillData;   // kDataBytes
        std::function<void(void* dst)> fillFrame;  // frameW*frameH*4 bytes, 0xAARRGGBB; makes this frame mode 1
        std::function<void(void* dst)> fillTex;    // kTexBytes: mip 0 of every texture layer, then mip 1, ...; 0xAARRGGBB
    };

    VkFramePresenter() = default;
    ~VkFramePresenter() { destroy(); }
    VkFramePresenter(const VkFramePresenter&) = delete;
    VkFramePresenter& operator=(const VkFramePresenter&) = delete;

    /** platformExts: the instance extension(s) the surface factory needs (VK_KHR_surface is added here).
     *  preferVsync: true → FIFO (display sync); false → MAILBOX then IMMEDIATE when available. */
    bool init(const std::vector<const char*>& platformExts, SurfaceFactory factory, uint32_t frameW, uint32_t frameH,
              bool preferVsync = true);
    /**
     * Draws one frame. false = unrecoverable (device or surface lost): stop using this presenter.
     * true also covers "skipped this frame" (window minimised, no image available within 100 ms).
     */
    bool present(const FrameInput& in, uint32_t viewW, uint32_t viewH);
    /**
     * An open world drawn from voxel meshes (core/MeshFrame.kt, assets/shaders/mesh.glsl): walls, baked ground, sky and the post effects are drawn here, the
     * CPU's sprites / HUD ([overlay], 0xAARRGGBB with alpha) are laid over them. Every pointer is valid for the call only.
     */
    struct MeshInput {
        const float* matrix = nullptr;    // 16 floats, column-major view-projection
        const float* uniforms = nullptr;  // kMeshUniformFloats floats (68 vec4: frame, lamp parameters, lamp window), see mesh.glsl; [29] and [30] are filled in here with the view size
        const float* post = nullptr;      // 4 floats: fade, grain amplitude, red pulse, flash
        int atlasVersion = 0, atlasLayers = 0;
        const uint32_t* atlas = nullptr;  // atlasLayers x 64 x 64; non-null only when the atlas has to be (re)uploaded
        int skyVersion = 0; uint32_t skyW = 0, skyH = 0;
        const uint32_t* sky = nullptr;    // skyW x skyH; non-null only when the sky has to be (re)uploaded
        struct Tile { int layer; const uint32_t* mip[4]; };  // a newly baked ground tile: 272 x 272, 136, 68, 34
        std::vector<Tile> tiles;
        const uint32_t* coarse = nullptr; // 64 x 64 far-ground colours
        const float* wallVerts = nullptr; uint32_t wallVertCount = 0;  // all chunk meshes, 7 floats per vertex
        const float* tileVerts = nullptr; uint32_t tileVertCount = 0;
        const float* farVerts = nullptr;  // 6 vertices
        FrameFill overlay;                // frameW*frameH*4 bytes; empty = no overlay this frame
    };
    /** Draws a mesh frame. 0 = unrecoverable (stop using this presenter), 1 = drawn, 2 = skipped this frame (nothing was uploaded either). */
    int presentMesh(const MeshInput& in, uint32_t viewW, uint32_t viewH);
    /** True when this device can draw meshes (depth format, shaders and pipelines all created); decided in init(). */
    bool supportsMesh() const { return meshOk_; }
    /** A frame the CPU drew (the scene data is empty and the shader just shows the frame). */
    bool present(const FrameFill& fill, uint32_t viewW, uint32_t viewH);
    void destroy();

    uint32_t frameW() const { return fw_; }
    uint32_t frameH() const { return fh_; }
    const std::string& deviceName() const { return deviceName_; }
    const std::string& error() const { return error_; }

private:
    static constexpr int kFrames = 2;  // frames in flight
    struct Staging { VkBuffer buf = VK_NULL_HANDLE; VkDeviceMemory mem = VK_NULL_HANDLE; void* mapped = nullptr; };
    struct Image { VkImage img = VK_NULL_HANDLE; VkDeviceMemory mem = VK_NULL_HANDLE; VkImageView view = VK_NULL_HANDLE; bool inited = false; };
    struct Frame {
        VkCommandBuffer cmd = VK_NULL_HANDLE;
        VkFence fence = VK_NULL_HANDLE;
        VkSemaphore acquired = VK_NULL_HANDLE;
        Staging frame, data, tex;  // one set per frame in flight: the CPU fills the next while the GPU reads this one
    };

    struct Fns {
        PFN_vkGetInstanceProcAddr getInstanceProcAddr = nullptr;
        PFN_vkCreateInstance CreateInstance = nullptr;
        PFN_vkEnumerateInstanceExtensionProperties EnumerateInstanceExtensionProperties = nullptr;
#define X(n) PFN_vk##n n = nullptr;
        VK_INSTANCE_FNS(X)
        VK_DEVICE_FNS(X)
#undef X
    };

    bool fail(const char* what, VkResult r = VK_SUCCESS);
    bool loadLibrary();
    bool createInstance(const std::vector<const char*>& platformExts);
    bool pickDevice();
    bool createDevice();
    bool createFrameResources();
    bool createSwapchain(uint32_t viewW, uint32_t viewH);
    void destroySwapchain(bool keepHandle);
    bool recreateSwapchain(uint32_t viewW, uint32_t viewH);
    bool createRenderPassAndPipeline();
    bool createDescriptors();
    bool findMemoryType(uint32_t typeBits, VkMemoryPropertyFlags want, uint32_t* out) const;
    bool makeImage(Image& im, VkFormat fmt, uint32_t w, uint32_t h, uint32_t layers, const char* what, uint32_t mips = 1);
    bool makeStaging(Staging& s, VkDeviceSize bytes, const char* what);
    bool record(const Frame& f, uint32_t imageIndex, bool upFrame, bool upTex);

    // ---- voxel-mesh path (vk_mesh.cpp) ----
    struct Buf { VkBuffer buf = VK_NULL_HANDLE; VkDeviceMemory mem = VK_NULL_HANDLE; void* mapped = nullptr; VkDeviceSize size = 0; };
    enum { P_SKY, P_FAR, P_TILE, P_WALL, P_OVERLAY, P_VIGNETTE, P_GRAIN_ADD, P_GRAIN_SUB, P_COUNT };
    bool createMesh();
    void destroyMesh();
    void destroyMeshTargets();
    bool ensureDepth();
    bool makeBuffer(Buf& b, VkDeviceSize bytes, VkBufferUsageFlags usage, const char* what);
    void freeBuffer(Buf& b);
    bool makeMipImage(Image& im, VkFormat fmt, uint32_t w, uint32_t h, uint32_t layers, uint32_t mips, const char* what);
    void freeImage(Image& im);
    void updateMeshDescriptors();
    bool recordMesh(const Frame& f, uint32_t imageIndex, const MeshInput& in, uint32_t wallVerts, uint32_t tileVerts, bool upAtlas, bool upSky,
                    const std::vector<VkBufferImageCopy>& atlasCopies, const std::vector<VkBufferImageCopy>& skyCopies,
                    const std::vector<VkBufferImageCopy>& tileCopies, bool upOverlay);
    bool meshOk_ = false;
    VkFormat depthFormat_ = VK_FORMAT_UNDEFINED;
    VkRenderPass meshPass_ = VK_NULL_HANDLE;
    VkDescriptorSetLayout meshSetLayout_ = VK_NULL_HANDLE;
    VkPipelineLayout meshPipeLayout_ = VK_NULL_HANDLE;
    VkShaderModule meshVert_ = VK_NULL_HANDLE, meshFrag_ = VK_NULL_HANDLE;
    VkPipeline meshPipes_[P_COUNT] = {};
    VkDescriptorPool meshPool_ = VK_NULL_HANDLE;
    VkDescriptorSet meshSets_[kFrames] = {};
    VkSampler meshMip_ = VK_NULL_HANDLE, meshSky_ = VK_NULL_HANDLE, meshRepeat_ = VK_NULL_HANDLE;
    Image atlasTex_, tilesTex_, skyTex_, coarseTex_;  // frameTex_ is the overlay
    bool tilesInit_ = false;
    int atlasVersion_ = -1, skyVersion_ = -1;
    uint32_t skyW_ = 2, skyH_ = 2;
    uint32_t atlasLayers_ = 0;
    Buf ubo_[kFrames], wall_[kFrames], dyn_[kFrames], coarseStage_[kFrames], upload_;
    Image depth_;
    VkExtent2D depthExtent_{};
    std::vector<VkFramebuffer> meshFbs_;
    uint32_t meshSeed_ = 0;

    std::string error_, deviceName_;
    SurfaceFactory factory_;
    uint32_t fw_ = 0, fh_ = 0;
    void* lib_ = nullptr;
    Fns fn_;

    VkInstance instance_ = VK_NULL_HANDLE;
    VkSurfaceKHR surface_ = VK_NULL_HANDLE;
    VkPhysicalDevice phys_ = VK_NULL_HANDLE;
    VkPhysicalDeviceMemoryProperties memProps_{};
    uint32_t queueFamily_ = 0;
    VkDevice device_ = VK_NULL_HANDLE;
    VkQueue queue_ = VK_NULL_HANDLE;

    VkSwapchainKHR swapchain_ = VK_NULL_HANDLE;
    VkFormat format_ = VK_FORMAT_UNDEFINED;
    VkExtent2D extent_{};
    bool extentFromView_ = false;  // the surface lets us pick the size: follow the view
    bool needRecreate_ = false;
    bool preferVsync_ = true;  // FIFO when true; MAILBOX/IMMEDIATE when false
    std::vector<VkImage> images_;
    std::vector<VkImageView> views_;
    std::vector<VkFramebuffer> framebuffers_;
    std::vector<VkSemaphore> renderDone_;  // one per swapchain image

    VkRenderPass renderPass_ = VK_NULL_HANDLE;
    VkDescriptorSetLayout setLayout_ = VK_NULL_HANDLE;
    VkPipelineLayout pipeLayout_ = VK_NULL_HANDLE;
    VkPipeline pipeline_ = VK_NULL_HANDLE;
    VkShaderModule vert_ = VK_NULL_HANDLE, frag_ = VK_NULL_HANDLE;
    VkDescriptorPool descPool_ = VK_NULL_HANDLE;
    VkDescriptorSet descSet_ = VK_NULL_HANDLE;

    Image frameTex_, dataTex_, arrTex_;   // binding 2, 0, 1 of the shader
    VkSampler nearest_ = VK_NULL_HANDLE, linear_ = VK_NULL_HANDLE;

    VkCommandPool pool_ = VK_NULL_HANDLE;
    std::array<Frame, kFrames> frames_{};
    int cur_ = 0;
    bool ready_ = false;
};
