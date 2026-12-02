// vk_mesh.cpp - the voxel-mesh path of VkFramePresenter (see vk_core.h and assets/shaders/mesh.glsl).
// Open worlds are drawn from the meshes the CPU generates (core/VoxelMesh.kt): sky, far ground, baked ground tiles and walls with a depth buffer,
// then the CPU overlay (sprites, HUD) and the post effects as blend passes. This mirrors gpu/GlesPresenter.presentMesh.
#include "vk_core.h"
#include "vk_mesh_shaders.h"

#include <algorithm>
#include <cstdio>
#include <cstring>

#ifdef __ANDROID__
#include <android/log.h>
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "BackroomsVk", __VA_ARGS__)
#else
#define LOGW(...) (std::fprintf(stderr, "[vk] " __VA_ARGS__), std::fputc('\n', stderr))
#endif

#define VK_TRY(call, what)                          \
    do {                                            \
        VkResult r_ = (call);                       \
        if (r_ != VK_SUCCESS) return fail(what, r_); \
    } while (0)

namespace {
constexpr uint64_t kFenceTimeoutNs = 2000000000ull;
constexpr uint64_t kAcquireTimeoutNs = 100000000ull;
constexpr uint32_t kTileSz = 272, kTileLods = 4, kTileLayers = 64;  // = TerrainBake.SZ / LODS and MeshFrame.GPU_TILE_RING^2
constexpr uint32_t kAtlasMips = 7;                                  // 64 x 64 down to 1 x 1
constexpr uint32_t kVertBytes = 28;                                 // x y z u v layer shade
constexpr VkDeviceSize kUboBytes = (16 + kMeshUniformFloats + 4 + 4) * 4;  // mat4 + 68 vec4 + vec4 + ivec4 (std140)
constexpr VkDeviceSize kDynBytes = 64 * 1024;                       // per frame: far plane + baked-ground quads
constexpr VkDeviceSize kCoarseBytes = 64 * 64 * 4;

// 2 x 2 box filter of BGRA texels (the CPU's 0xAARRGGBB ints)
uint32_t avg4(uint32_t a, uint32_t b, uint32_t c, uint32_t d) {
    uint32_t out = 0;
    for (int sh = 0; sh < 32; sh += 8) out |= static_cast<uint32_t>((((a >> sh) & 255) + ((b >> sh) & 255) + ((c >> sh) & 255) + ((d >> sh) & 255)) >> 2) << sh;
    return out;
}
}  // namespace

bool VkFramePresenter::makeBuffer(Buf& b, VkDeviceSize bytes, VkBufferUsageFlags usage, const char* what) {
    VkBufferCreateInfo bi{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    bi.size = bytes;
    bi.usage = usage;
    bi.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    VK_TRY(fn_.CreateBuffer(device_, &bi, nullptr, &b.buf), what);
    VkMemoryRequirements mr;
    fn_.GetBufferMemoryRequirements(device_, b.buf, &mr);
    VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    ai.allocationSize = mr.size;
    if (!findMemoryType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, &ai.memoryTypeIndex)) return fail("no host-visible memory");
    VK_TRY(fn_.AllocateMemory(device_, &ai, nullptr, &b.mem), what);
    VK_TRY(fn_.BindBufferMemory(device_, b.buf, b.mem, 0), what);
    VK_TRY(fn_.MapMemory(device_, b.mem, 0, VK_WHOLE_SIZE, 0, &b.mapped), what);
    b.size = bytes;
    return true;
}

void VkFramePresenter::freeBuffer(Buf& b) {
    if (device_ == VK_NULL_HANDLE) return;
    if (b.mapped) fn_.UnmapMemory(device_, b.mem);
    if (b.buf) fn_.DestroyBuffer(device_, b.buf, nullptr);
    if (b.mem) fn_.FreeMemory(device_, b.mem, nullptr);
    b = Buf{};
}

bool VkFramePresenter::makeMipImage(Image& im, VkFormat fmt, uint32_t w, uint32_t h, uint32_t layers, uint32_t mips, const char* what) {
    VkImageCreateInfo ii{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    ii.imageType = VK_IMAGE_TYPE_2D;
    ii.format = fmt;
    ii.extent = {w, h, 1};
    ii.mipLevels = mips;
    ii.arrayLayers = layers;
    ii.samples = VK_SAMPLE_COUNT_1_BIT;
    ii.tiling = VK_IMAGE_TILING_OPTIMAL;
    ii.usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    ii.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    ii.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    VK_TRY(fn_.CreateImage(device_, &ii, nullptr, &im.img), what);
    VkMemoryRequirements mr;
    fn_.GetImageMemoryRequirements(device_, im.img, &mr);
    VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    ai.allocationSize = mr.size;
    if (!findMemoryType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, &ai.memoryTypeIndex)) return fail("no device-local memory");
    VK_TRY(fn_.AllocateMemory(device_, &ai, nullptr, &im.mem), what);
    VK_TRY(fn_.BindImageMemory(device_, im.img, im.mem, 0), what);
    VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    vi.image = im.img;
    vi.viewType = layers > 1 ? VK_IMAGE_VIEW_TYPE_2D_ARRAY : VK_IMAGE_VIEW_TYPE_2D;
    vi.format = fmt;
    vi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, mips, 0, layers};
    VK_TRY(fn_.CreateImageView(device_, &vi, nullptr, &im.view), what);
    im.inited = false;
    return true;
}

void VkFramePresenter::freeImage(Image& im) {
    if (device_ == VK_NULL_HANDLE) return;
    if (im.view) fn_.DestroyImageView(device_, im.view, nullptr);
    if (im.img) fn_.DestroyImage(device_, im.img, nullptr);
    if (im.mem) fn_.FreeMemory(device_, im.mem, nullptr);
    im = Image{};
}

void VkFramePresenter::destroyMeshTargets() {
    if (device_ == VK_NULL_HANDLE) return;
    for (VkFramebuffer fb : meshFbs_) fn_.DestroyFramebuffer(device_, fb, nullptr);
    meshFbs_.clear();
    if (depth_.view) fn_.DestroyImageView(device_, depth_.view, nullptr);
    if (depth_.img) fn_.DestroyImage(device_, depth_.img, nullptr);
    if (depth_.mem) fn_.FreeMemory(device_, depth_.mem, nullptr);
    depth_ = Image{};
    depthExtent_ = {};
}

void VkFramePresenter::destroyMesh() {
    if (device_ == VK_NULL_HANDLE) return;
    destroyMeshTargets();
    for (int i = 0; i < kFrames; i++) { freeBuffer(ubo_[i]); freeBuffer(wall_[i]); freeBuffer(dyn_[i]); freeBuffer(coarseStage_[i]); }
    freeBuffer(upload_);
    freeImage(atlasTex_); freeImage(tilesTex_); freeImage(skyTex_); freeImage(coarseTex_);
    for (VkPipeline& p : meshPipes_) { if (p) fn_.DestroyPipeline(device_, p, nullptr); p = VK_NULL_HANDLE; }
    if (meshPool_) fn_.DestroyDescriptorPool(device_, meshPool_, nullptr);
    meshPool_ = VK_NULL_HANDLE;
    if (meshPipeLayout_) fn_.DestroyPipelineLayout(device_, meshPipeLayout_, nullptr);
    meshPipeLayout_ = VK_NULL_HANDLE;
    if (meshSetLayout_) fn_.DestroyDescriptorSetLayout(device_, meshSetLayout_, nullptr);
    meshSetLayout_ = VK_NULL_HANDLE;
    if (meshVert_) fn_.DestroyShaderModule(device_, meshVert_, nullptr);
    if (meshFrag_) fn_.DestroyShaderModule(device_, meshFrag_, nullptr);
    meshVert_ = meshFrag_ = VK_NULL_HANDLE;
    for (VkSampler* s : {&meshMip_, &meshSky_, &meshRepeat_}) { if (*s) fn_.DestroySampler(device_, *s, nullptr); *s = VK_NULL_HANDLE; }
    if (meshPass_) fn_.DestroyRenderPass(device_, meshPass_, nullptr);
    meshPass_ = VK_NULL_HANDLE;
    meshOk_ = false;
}

bool VkFramePresenter::createMesh() {
    // depth format: 32-bit float if the device renders to it, else 24 bit + stencil, else the always-available 16 bit
    depthFormat_ = VK_FORMAT_UNDEFINED;
    for (VkFormat f : {VK_FORMAT_D32_SFLOAT, VK_FORMAT_D24_UNORM_S8_UINT, VK_FORMAT_D16_UNORM}) {
        VkFormatProperties fp;
        fn_.GetPhysicalDeviceFormatProperties(phys_, f, &fp);
        if (fp.optimalTilingFeatures & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT) { depthFormat_ = f; break; }
    }
    if (depthFormat_ == VK_FORMAT_UNDEFINED) return fail("no depth format");

    // render pass: colour (cleared, presented) + depth
    VkAttachmentDescription at[2]{};
    at[0].format = format_; at[0].samples = VK_SAMPLE_COUNT_1_BIT;
    at[0].loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR; at[0].storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    at[0].stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE; at[0].stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    at[0].initialLayout = VK_IMAGE_LAYOUT_UNDEFINED; at[0].finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    at[1].format = depthFormat_; at[1].samples = VK_SAMPLE_COUNT_1_BIT;
    at[1].loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR; at[1].storeOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    at[1].stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE; at[1].stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    at[1].initialLayout = VK_IMAGE_LAYOUT_UNDEFINED; at[1].finalLayout = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
    VkAttachmentReference cref{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL}, dref{1, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL};
    VkSubpassDescription sub{};
    sub.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    sub.colorAttachmentCount = 1; sub.pColorAttachments = &cref; sub.pDepthStencilAttachment = &dref;
    VkSubpassDependency dep{};
    dep.srcSubpass = VK_SUBPASS_EXTERNAL; dep.dstSubpass = 0;
    dep.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT;
    dep.dstStageMask = dep.srcStageMask;
    dep.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT;
    VkRenderPassCreateInfo rp{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    rp.attachmentCount = 2; rp.pAttachments = at; rp.subpassCount = 1; rp.pSubpasses = &sub; rp.dependencyCount = 1; rp.pDependencies = &dep;
    VK_TRY(fn_.CreateRenderPass(device_, &rp, nullptr, &meshPass_), "vkCreateRenderPass (mesh)");

    // descriptor layout: 0 uniform block, 1 atlas, 2 baked tiles, 3 sky, 4 coarse ground, 5 overlay
    VkDescriptorSetLayoutBinding bd[6]{};
    for (uint32_t i = 0; i < 6; i++) {
        bd[i].binding = i; bd[i].descriptorCount = 1;
        bd[i].descriptorType = i == 0 ? VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        bd[i].stageFlags = i == 0 ? (VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT) : VK_SHADER_STAGE_FRAGMENT_BIT;
    }
    VkDescriptorSetLayoutCreateInfo li{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
    li.bindingCount = 6; li.pBindings = bd;
    VK_TRY(fn_.CreateDescriptorSetLayout(device_, &li, nullptr, &meshSetLayout_), "vkCreateDescriptorSetLayout (mesh)");
    VkPushConstantRange pcr{VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, 4};  // the pass number (uKind)
    VkPipelineLayoutCreateInfo pli{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    pli.setLayoutCount = 1; pli.pSetLayouts = &meshSetLayout_; pli.pushConstantRangeCount = 1; pli.pPushConstantRanges = &pcr;
    VK_TRY(fn_.CreatePipelineLayout(device_, &pli, nullptr, &meshPipeLayout_), "vkCreatePipelineLayout (mesh)");

    VkShaderModuleCreateInfo smi{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    smi.codeSize = sizeof(kMeshVertSpv); smi.pCode = kMeshVertSpv;
    VK_TRY(fn_.CreateShaderModule(device_, &smi, nullptr, &meshVert_), "vkCreateShaderModule (mesh vert)");
    smi.codeSize = sizeof(kMeshFragSpv); smi.pCode = kMeshFragSpv;
    VK_TRY(fn_.CreateShaderModule(device_, &smi, nullptr, &meshFrag_), "vkCreateShaderModule (mesh frag)");

    // samplers: mipmapped (walls, ground tiles), sky (wraps in azimuth), coarse ground (wraps both ways)
    VkSamplerCreateInfo si{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    si.magFilter = si.minFilter = VK_FILTER_LINEAR; si.mipmapMode = VK_SAMPLER_MIPMAP_MODE_LINEAR; si.maxLod = 16.0f;
    si.addressModeU = si.addressModeV = si.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    VK_TRY(fn_.CreateSampler(device_, &si, nullptr, &meshMip_), "vkCreateSampler");
    si.mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST; si.maxLod = 0.0f; si.addressModeU = VK_SAMPLER_ADDRESS_MODE_REPEAT;
    VK_TRY(fn_.CreateSampler(device_, &si, nullptr, &meshSky_), "vkCreateSampler");
    si.addressModeV = VK_SAMPLER_ADDRESS_MODE_REPEAT;
    VK_TRY(fn_.CreateSampler(device_, &si, nullptr, &meshRepeat_), "vkCreateSampler");

    // pipelines: they differ in depth and blend state only
    VkVertexInputBindingDescription vb{0, kVertBytes, VK_VERTEX_INPUT_RATE_VERTEX};
    VkVertexInputAttributeDescription va[3] = {{0, 0, VK_FORMAT_R32G32B32_SFLOAT, 0}, {1, 0, VK_FORMAT_R32G32B32_SFLOAT, 12}, {2, 0, VK_FORMAT_R32_SFLOAT, 24}};
    VkPipelineVertexInputStateCreateInfo vin{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    vin.vertexBindingDescriptionCount = 1; vin.pVertexBindingDescriptions = &vb; vin.vertexAttributeDescriptionCount = 3; vin.pVertexAttributeDescriptions = va;
    VkPipelineInputAssemblyStateCreateInfo ia{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
    ia.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
    VkPipelineViewportStateCreateInfo vp{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
    vp.viewportCount = 1; vp.scissorCount = 1;
    VkPipelineMultisampleStateCreateInfo ms{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
    ms.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
    const VkDynamicState dyn[2] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo ds{VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO};
    ds.dynamicStateCount = 2; ds.pDynamicStates = dyn;
    VkPipelineShaderStageCreateInfo st[2]{};
    st[0].sType = st[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    st[0].stage = VK_SHADER_STAGE_VERTEX_BIT; st[0].module = meshVert_; st[0].pName = "main";
    st[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT; st[1].module = meshFrag_; st[1].pName = "main";

    struct Cfg { bool depth, write, bias; VkBlendFactor src, dst; VkBlendOp op; bool blend; };
    const Cfg cfg[P_COUNT] = {
        /* sky     */ {false, false, false, VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ZERO, VK_BLEND_OP_ADD, false},
        /* far     */ {true, true, false, VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ZERO, VK_BLEND_OP_ADD, false},
        /* tile    */ {true, true, true, VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ZERO, VK_BLEND_OP_ADD, false},
        /* wall    */ {true, true, false, VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ZERO, VK_BLEND_OP_ADD, false},
        /* overlay */ {false, false, false, VK_BLEND_FACTOR_SRC_ALPHA, VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA, VK_BLEND_OP_ADD, true},
        /* vignette*/ {false, false, false, VK_BLEND_FACTOR_ZERO, VK_BLEND_FACTOR_SRC_COLOR, VK_BLEND_OP_ADD, true},
        /* grain + */ {false, false, false, VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ONE, VK_BLEND_OP_ADD, true},
        /* grain - */ {false, false, false, VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ONE, VK_BLEND_OP_REVERSE_SUBTRACT, true},
    };
    for (int i = 0; i < P_COUNT; i++) {
        VkPipelineRasterizationStateCreateInfo rs{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
        rs.polygonMode = VK_POLYGON_MODE_FILL; rs.cullMode = VK_CULL_MODE_NONE; rs.frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE; rs.lineWidth = 1.0f;
        rs.depthBiasEnable = cfg[i].bias ? VK_TRUE : VK_FALSE; rs.depthBiasConstantFactor = -1.0f; rs.depthBiasSlopeFactor = -1.0f;  // the baked tiles win over the far plane
        VkPipelineDepthStencilStateCreateInfo dsi{VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO};
        dsi.depthTestEnable = cfg[i].depth ? VK_TRUE : VK_FALSE; dsi.depthWriteEnable = cfg[i].write ? VK_TRUE : VK_FALSE; dsi.depthCompareOp = VK_COMPARE_OP_LESS_OR_EQUAL;
        VkPipelineColorBlendAttachmentState cba{};
        cba.blendEnable = cfg[i].blend ? VK_TRUE : VK_FALSE;
        cba.srcColorBlendFactor = cfg[i].src; cba.dstColorBlendFactor = cfg[i].dst; cba.colorBlendOp = cfg[i].op;
        cba.srcAlphaBlendFactor = VK_BLEND_FACTOR_ONE; cba.dstAlphaBlendFactor = VK_BLEND_FACTOR_ZERO; cba.alphaBlendOp = VK_BLEND_OP_ADD;
        cba.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT;
        VkPipelineColorBlendStateCreateInfo cb{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
        cb.attachmentCount = 1; cb.pAttachments = &cba;
        VkGraphicsPipelineCreateInfo pi{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
        pi.stageCount = 2; pi.pStages = st; pi.pVertexInputState = &vin; pi.pInputAssemblyState = &ia; pi.pViewportState = &vp; pi.pRasterizationState = &rs;
        pi.pMultisampleState = &ms; pi.pDepthStencilState = &dsi; pi.pColorBlendState = &cb; pi.pDynamicState = &ds;
        pi.layout = meshPipeLayout_; pi.renderPass = meshPass_; pi.subpass = 0;
        VK_TRY(fn_.CreateGraphicsPipelines(device_, VK_NULL_HANDLE, 1, &pi, nullptr, &meshPipes_[i]), "vkCreateGraphicsPipelines (mesh)");
    }

    // descriptors, buffers and the images that exist from the start (the atlas and the sky are replaced by the first frame)
    VkDescriptorPoolSize ps[2] = {{VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, kFrames}, {VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, kFrames * 5}};
    VkDescriptorPoolCreateInfo dpi{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
    dpi.maxSets = kFrames; dpi.poolSizeCount = 2; dpi.pPoolSizes = ps;
    VK_TRY(fn_.CreateDescriptorPool(device_, &dpi, nullptr, &meshPool_), "vkCreateDescriptorPool (mesh)");
    VkDescriptorSetLayout layouts[kFrames];
    for (int i = 0; i < kFrames; i++) layouts[i] = meshSetLayout_;
    VkDescriptorSetAllocateInfo dai{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
    dai.descriptorPool = meshPool_; dai.descriptorSetCount = kFrames; dai.pSetLayouts = layouts;
    VK_TRY(fn_.AllocateDescriptorSets(device_, &dai, meshSets_), "vkAllocateDescriptorSets (mesh)");
    for (int i = 0; i < kFrames; i++) {
        if (!makeBuffer(ubo_[i], kUboBytes, VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT, "uniform buffer")) return false;
        if (!makeBuffer(dyn_[i], kDynBytes, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT, "vertex buffer")) return false;
        if (!makeBuffer(wall_[i], 1 << 20, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT, "wall vertex buffer")) return false;
        if (!makeBuffer(coarseStage_[i], kCoarseBytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT, "coarse staging")) return false;
    }
    if (!makeBuffer(upload_, 1 << 20, VK_BUFFER_USAGE_TRANSFER_SRC_BIT, "upload staging")) return false;
    if (!makeMipImage(tilesTex_, VK_FORMAT_B8G8R8A8_UNORM, kTileSz, kTileSz, kTileLayers, kTileLods, "baked tiles image")) return false;
    if (!makeMipImage(coarseTex_, VK_FORMAT_B8G8R8A8_UNORM, 64, 64, 1, 1, "coarse ground image")) return false;
    if (!makeMipImage(atlasTex_, VK_FORMAT_B8G8R8A8_UNORM, 64, 64, 2, kAtlasMips, "atlas image")) return false;  // 2 layers: a 2D_ARRAY view
    if (!makeMipImage(skyTex_, VK_FORMAT_B8G8R8A8_UNORM, 2, 2, 1, 1, "sky image")) return false;
    atlasLayers_ = 2;
    updateMeshDescriptors();
    return true;
}

void VkFramePresenter::updateMeshDescriptors() {
    for (int i = 0; i < kFrames; i++) {
        VkDescriptorBufferInfo bi{ubo_[i].buf, 0, kUboBytes};
        VkDescriptorImageInfo ii[5] = {
            {meshMip_, atlasTex_.view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL}, {meshMip_, tilesTex_.view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL},
            {meshSky_, skyTex_.view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL}, {meshRepeat_, coarseTex_.view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL},
            {linear_, frameTex_.view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL}};
        VkWriteDescriptorSet w[6]{};
        for (uint32_t b = 0; b < 6; b++) {
            w[b].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET; w[b].dstSet = meshSets_[i]; w[b].dstBinding = b; w[b].descriptorCount = 1;
            w[b].descriptorType = b == 0 ? VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
            if (b == 0) w[b].pBufferInfo = &bi; else w[b].pImageInfo = &ii[b - 1];
        }
        fn_.UpdateDescriptorSets(device_, 6, w, 0, nullptr);
    }
}

bool VkFramePresenter::ensureDepth() {
    if (depth_.img && depthExtent_.width == extent_.width && depthExtent_.height == extent_.height && meshFbs_.size() == views_.size()) return true;
    fn_.DeviceWaitIdle(device_);
    destroyMeshTargets();
    VkImageCreateInfo ii{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    ii.imageType = VK_IMAGE_TYPE_2D; ii.format = depthFormat_; ii.extent = {extent_.width, extent_.height, 1}; ii.mipLevels = 1; ii.arrayLayers = 1;
    ii.samples = VK_SAMPLE_COUNT_1_BIT; ii.tiling = VK_IMAGE_TILING_OPTIMAL; ii.usage = VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
    ii.sharingMode = VK_SHARING_MODE_EXCLUSIVE; ii.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    VK_TRY(fn_.CreateImage(device_, &ii, nullptr, &depth_.img), "vkCreateImage (depth)");
    VkMemoryRequirements mr;
    fn_.GetImageMemoryRequirements(device_, depth_.img, &mr);
    VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    ai.allocationSize = mr.size; if (!findMemoryType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, &ai.memoryTypeIndex)) return fail("no device-local memory for depth");
    VK_TRY(fn_.AllocateMemory(device_, &ai, nullptr, &depth_.mem), "vkAllocateMemory (depth)");
    VK_TRY(fn_.BindImageMemory(device_, depth_.img, depth_.mem, 0), "vkBindImageMemory (depth)");
    VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    vi.image = depth_.img; vi.viewType = VK_IMAGE_VIEW_TYPE_2D; vi.format = depthFormat_; vi.subresourceRange = {VK_IMAGE_ASPECT_DEPTH_BIT, 0, 1, 0, 1};
    VK_TRY(fn_.CreateImageView(device_, &vi, nullptr, &depth_.view), "vkCreateImageView (depth)");
    meshFbs_.resize(views_.size());
    for (size_t i = 0; i < views_.size(); i++) {
        VkImageView atts[2] = {views_[i], depth_.view};
        VkFramebufferCreateInfo fi{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
        fi.renderPass = meshPass_; fi.attachmentCount = 2; fi.pAttachments = atts; fi.width = extent_.width; fi.height = extent_.height; fi.layers = 1;
        VK_TRY(fn_.CreateFramebuffer(device_, &fi, nullptr, &meshFbs_[i]), "vkCreateFramebuffer (mesh)");
    }
    depthExtent_ = extent_;
    return true;
}

bool VkFramePresenter::recordMesh(const Frame& f, uint32_t imageIndex, const MeshInput& in, uint32_t wallVerts, uint32_t tileVerts, bool upAtlas, bool upSky,
                                  const std::vector<VkBufferImageCopy>& atlasCopies, const std::vector<VkBufferImageCopy>& skyCopies,
                                  const std::vector<VkBufferImageCopy>& tileCopies, bool upOverlay) {
    VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    VK_TRY(fn_.BeginCommandBuffer(f.cmd, &bi), "vkBeginCommandBuffer");
    auto barrier = [&](VkImage img, VkImageLayout from, VkImageLayout to, VkPipelineStageFlags srcStage, VkPipelineStageFlags dstStage, VkAccessFlags srcAcc, VkAccessFlags dstAcc,
                       uint32_t layers, uint32_t mips) {
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        b.srcAccessMask = srcAcc; b.dstAccessMask = dstAcc; b.oldLayout = from; b.newLayout = to;
        b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED; b.image = img;
        b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, mips, 0, layers};
        fn_.CmdPipelineBarrier(f.cmd, srcStage, dstStage, 0, 0, nullptr, 0, nullptr, 1, &b);
    };
    const VkPipelineStageFlags kFrag = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, kXfer = VK_PIPELINE_STAGE_TRANSFER_BIT;
    const VkImageLayout kDst = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, kRead = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    // whole-image uploads (the old contents are not needed): UNDEFINED -> transfer destination -> shader read
    auto upload = [&](Image& im, VkBuffer src, const std::vector<VkBufferImageCopy>& copies, uint32_t layers, uint32_t mips) {
        barrier(im.img, VK_IMAGE_LAYOUT_UNDEFINED, kDst, kFrag, kXfer, 0, VK_ACCESS_TRANSFER_WRITE_BIT, layers, mips);
        fn_.CmdCopyBufferToImage(f.cmd, src, im.img, kDst, static_cast<uint32_t>(copies.size()), copies.data());
        barrier(im.img, kDst, kRead, kXfer, kFrag, VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT, layers, mips);
        im.inited = true;
    };
    if (upAtlas) upload(atlasTex_, upload_.buf, atlasCopies, atlasLayers_, kAtlasMips);
    if (upSky) upload(skyTex_, upload_.buf, skyCopies, 1, 1);
    if (!tilesInit_) { barrier(tilesTex_.img, VK_IMAGE_LAYOUT_UNDEFINED, kRead, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, kFrag, 0, VK_ACCESS_SHADER_READ_BIT, kTileLayers, kTileLods); tilesTex_.inited = true; tilesInit_ = true; }
    if (!tileCopies.empty()) {  // partial update: the other tiles keep what they have, so the old layout is the read layout
        barrier(tilesTex_.img, kRead, kDst, kFrag, kXfer, VK_ACCESS_SHADER_READ_BIT, VK_ACCESS_TRANSFER_WRITE_BIT, kTileLayers, kTileLods);
        fn_.CmdCopyBufferToImage(f.cmd, upload_.buf, tilesTex_.img, kDst, static_cast<uint32_t>(tileCopies.size()), tileCopies.data());
        barrier(tilesTex_.img, kDst, kRead, kXfer, kFrag, VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT, kTileLayers, kTileLods);
    }
    {   // the coarse far ground changes every frame
        VkBufferImageCopy c{};
        c.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}; c.imageExtent = {64, 64, 1};
        upload(coarseTex_, coarseStage_[cur_].buf, std::vector<VkBufferImageCopy>{c}, 1, 1);
    }
    if (upOverlay) {
        VkBufferImageCopy c{};
        c.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}; c.imageExtent = {fw_, fh_, 1};
        upload(frameTex_, f.frame.buf, std::vector<VkBufferImageCopy>{c}, 1, 1);
    } else if (!frameTex_.inited) {  // the shader names the overlay image even when it is not drawn: give it a valid layout once
        barrier(frameTex_.img, VK_IMAGE_LAYOUT_UNDEFINED, kRead, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, kFrag, 0, VK_ACCESS_SHADER_READ_BIT, 1, 1);
        frameTex_.inited = true;
    }
    (void)in;

    VkClearValue clears[2]{};
    clears[0].color = {{0.0f, 0.0f, 0.0f, 1.0f}};
    clears[1].depthStencil = {1.0f, 0};
    VkRenderPassBeginInfo rb{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
    rb.renderPass = meshPass_; rb.framebuffer = meshFbs_[imageIndex]; rb.renderArea = {{0, 0}, extent_}; rb.clearValueCount = 2; rb.pClearValues = clears;
    fn_.CmdBeginRenderPass(f.cmd, &rb, VK_SUBPASS_CONTENTS_INLINE);
    VkViewport vp{0.0f, 0.0f, static_cast<float>(extent_.width), static_cast<float>(extent_.height), 0.0f, 1.0f};
    VkRect2D sc{{0, 0}, extent_};
    fn_.CmdSetViewport(f.cmd, 0, 1, &vp);
    fn_.CmdSetScissor(f.cmd, 0, 1, &sc);
    fn_.CmdBindDescriptorSets(f.cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, meshPipeLayout_, 0, 1, &meshSets_[cur_], 0, nullptr);
    auto pass = [&](int pipe, int32_t kind, VkBuffer vbuf, VkDeviceSize off, uint32_t count) {
        fn_.CmdBindPipeline(f.cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, meshPipes_[pipe]);
        fn_.CmdPushConstants(f.cmd, meshPipeLayout_, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, 4, &kind);
        fn_.CmdBindVertexBuffers(f.cmd, 0, 1, &vbuf, &off);
        fn_.CmdDraw(f.cmd, count, 1, 0, 0);
    };
    const VkBuffer dynBuf = dyn_[cur_].buf;
    pass(P_SKY, 3, dynBuf, 0, 3);                                                             // sky everywhere
    pass(P_FAR, 2, dynBuf, 0, 6);                                                             // far ground plane
    if (tileVerts > 0) pass(P_TILE, 1, dynBuf, 6 * kVertBytes, tileVerts);                    // baked ground tiles
    if (wallVerts > 0) pass(P_WALL, 0, wall_[cur_].buf, 0, wallVerts);                        // walls
    if (upOverlay) pass(P_OVERLAY, 4, dynBuf, 0, 3);                                          // CPU overlay
    pass(P_VIGNETTE, 5, dynBuf, 0, 3);                                                        // post: multiply by the vignette
    pass(P_GRAIN_ADD, 6, dynBuf, 0, 3);                                                       // add grain / red pulse / flash
    pass(P_GRAIN_SUB, 7, dynBuf, 0, 3);                                                       // subtract the negative grain
    fn_.CmdEndRenderPass(f.cmd);
    VK_TRY(fn_.EndCommandBuffer(f.cmd), "vkEndCommandBuffer");
    return true;
}

int VkFramePresenter::presentMesh(const MeshInput& in, uint32_t viewW, uint32_t viewH) {
    if (!ready_ || !meshOk_ || !in.matrix || !in.uniforms || !in.post || !in.coarse || !in.farVerts) return 0;
    if (swapchain_ == VK_NULL_HANDLE || needRecreate_ || (extentFromView_ && (viewW != extent_.width || viewH != extent_.height))) {
        if (!recreateSwapchain(viewW, viewH)) return 0;
        needRecreate_ = false;
        if (swapchain_ == VK_NULL_HANDLE) return 2;
    }
    Frame& f = frames_[cur_];
    VkResult r = fn_.WaitForFences(device_, 1, &f.fence, VK_TRUE, kFenceTimeoutNs);
    if (r != VK_SUCCESS) { fail("waiting for the previous frame", r); return 0; }
    uint32_t idx = 0;
    r = fn_.AcquireNextImageKHR(device_, swapchain_, kAcquireTimeoutNs, f.acquired, VK_NULL_HANDLE, &idx);
    if (r == VK_TIMEOUT || r == VK_NOT_READY) return 2;
    if (r == VK_ERROR_OUT_OF_DATE_KHR) { needRecreate_ = true; return 2; }
    if (r != VK_SUCCESS && r != VK_SUBOPTIMAL_KHR) { fail("vkAcquireNextImageKHR", r); return 0; }
    if (!ensureDepth()) return 0;

    // what has to be uploaded this frame
    const bool upAtlas = in.atlas && in.atlasLayers > 0 && in.atlasVersion != atlasVersion_;
    const bool upSky = in.sky && in.skyW > 0 && in.skyH > 0 && in.skyVersion != skyVersion_;
    const size_t tileBytes = (kTileSz * kTileSz + (kTileSz >> 1) * (kTileSz >> 1) + (kTileSz >> 2) * (kTileSz >> 2) + (kTileSz >> 3) * (kTileSz >> 3)) * 4u;
    size_t need = 0, atlasOff = 0, skyOff = 0, tileOff = 0;
    const uint32_t layers = upAtlas ? static_cast<uint32_t>(in.atlasLayers) : 0;
    size_t atlasBytes = 0; { size_t t = 0; for (uint32_t l = 0; l < kAtlasMips; l++) t += (64u >> l) * (64u >> l); atlasBytes = t * 4u * layers; }
    atlasOff = need; need += atlasBytes;
    skyOff = need; if (upSky) need += static_cast<size_t>(in.skyW) * in.skyH * 4u;
    tileOff = need; need += tileBytes * in.tiles.size();
    if (need > 0) {
        // the staging buffer is shared by both frames in flight: wait until neither is still reading it, and grow it when needed
        VkFence fences[kFrames];
        for (int i = 0; i < kFrames; i++) fences[i] = frames_[i].fence;
        VkResult wr = fn_.WaitForFences(device_, kFrames, fences, VK_TRUE, kFenceTimeoutNs);
        if (wr != VK_SUCCESS) { fail("waiting for uploads", wr); return 0; }
        if (upload_.size < need) {
            freeBuffer(upload_);
            if (!makeBuffer(upload_, need + need / 4, VK_BUFFER_USAGE_TRANSFER_SRC_BIT, "upload staging")) return 0;
        }
    }
    std::vector<VkBufferImageCopy> atlasCopies, skyCopies, tileCopies;
    uint8_t* up = static_cast<uint8_t*>(upload_.mapped);
    if (upAtlas) {
        const uint32_t nl = static_cast<uint32_t>(in.atlasLayers);
        if (std::max<uint32_t>(2, nl) != atlasLayers_) {  // another number of layers: a new image (both frames were waited for)
            fn_.DeviceWaitIdle(device_);
            freeImage(atlasTex_);
            atlasLayers_ = std::max<uint32_t>(2, nl);
            if (!makeMipImage(atlasTex_, VK_FORMAT_B8G8R8A8_UNORM, 64, 64, atlasLayers_, kAtlasMips, "atlas image")) return 0;
            updateMeshDescriptors();
        }
        // mips on the CPU (box filter). Level l of all layers is stored together, layer after layer: one copy region per level with layerCount = nl
        size_t levelOff[kAtlasMips]; size_t o = atlasOff;
        for (uint32_t l = 0; l < kAtlasMips; l++) { levelOff[l] = o; o += static_cast<size_t>(nl) * (64u >> l) * (64u >> l) * 4u; }
        for (uint32_t l = 0; l < kAtlasMips; l++) {
            const uint32_t n = 64u >> l; const size_t perLayer = static_cast<size_t>(n) * n * 4u;
            for (uint32_t i = 0; i < nl; i++) {
                uint32_t* dst = reinterpret_cast<uint32_t*>(up + levelOff[l] + i * perLayer);
                if (l == 0) { std::memcpy(dst, in.atlas + static_cast<size_t>(i) * 4096u, perLayer); continue; }
                const uint32_t sn = n * 2; const uint32_t* src = reinterpret_cast<const uint32_t*>(up + levelOff[l - 1] + static_cast<size_t>(i) * sn * sn * 4u);
                for (uint32_t y = 0; y < n; y++) for (uint32_t x = 0; x < n; x++)
                    dst[y * n + x] = avg4(src[(2 * y) * sn + 2 * x], src[(2 * y) * sn + 2 * x + 1], src[(2 * y + 1) * sn + 2 * x], src[(2 * y + 1) * sn + 2 * x + 1]);
            }
            VkBufferImageCopy c{};
            c.bufferOffset = levelOff[l];
            c.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, l, 0, nl};
            c.imageExtent = {n, n, 1};
            atlasCopies.push_back(c);
        }
        atlasVersion_ = in.atlasVersion;
    }
    if (upSky) {
        if (in.skyW != skyW_ || in.skyH != skyH_) {
            fn_.DeviceWaitIdle(device_);
            freeImage(skyTex_);
            if (!makeMipImage(skyTex_, VK_FORMAT_B8G8R8A8_UNORM, in.skyW, in.skyH, 1, 1, "sky image")) return 0;
            skyW_ = in.skyW; skyH_ = in.skyH;
            updateMeshDescriptors();
        }
        std::memcpy(up + skyOff, in.sky, static_cast<size_t>(in.skyW) * in.skyH * 4u);
        VkBufferImageCopy c{};
        c.bufferOffset = skyOff;
        c.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        c.imageExtent = {in.skyW, in.skyH, 1};
        skyCopies.push_back(c);
        skyVersion_ = in.skyVersion;
    }
    {
        size_t off = tileOff;
        for (const MeshInput::Tile& t : in.tiles) {
            for (uint32_t l = 0; l < kTileLods; l++) {
                const uint32_t n = kTileSz >> l; const size_t bytes = static_cast<size_t>(n) * n * 4u;
                std::memcpy(up + off, t.mip[l], bytes);
                VkBufferImageCopy c{};
                c.bufferOffset = off;
                c.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, l, static_cast<uint32_t>(t.layer) % kTileLayers, 1};
                c.imageExtent = {n, n, 1};
                tileCopies.push_back(c);
                off += bytes;
            }
        }
    }

    // per-frame data: coarse ground, uniform block, ground quads + far plane, walls, overlay
    std::memcpy(coarseStage_[cur_].mapped, in.coarse, kCoarseBytes);
    {
        struct Ubo { float vp[16]; float p[kMeshUniformFloats]; float post[4]; int32_t seed[4]; } u;
        static_assert(sizeof(Ubo) == kUboBytes, "uniform block layout");
        std::memcpy(u.vp, in.matrix, sizeof u.vp);
        std::memcpy(u.p, in.uniforms, sizeof u.p);
        u.p[29] = static_cast<float>(extent_.width); u.p[30] = static_cast<float>(extent_.height);  // the viewport the shader maps its pixels from
        std::memcpy(u.post, in.post, sizeof u.post);
        u.seed[0] = static_cast<int32_t>(meshSeed_++ * 7919u); u.seed[1] = u.seed[2] = u.seed[3] = 0;
        std::memcpy(ubo_[cur_].mapped, &u, sizeof u);
    }
    const uint32_t maxTileVerts = static_cast<uint32_t>((kDynBytes - 6 * kVertBytes) / kVertBytes);
    const uint32_t tileVerts = in.tileVerts ? std::min(in.tileVertCount, maxTileVerts) : 0;
    {
        uint8_t* d = static_cast<uint8_t*>(dyn_[cur_].mapped);
        std::memcpy(d, in.farVerts, 6 * kVertBytes);
        if (tileVerts > 0) std::memcpy(d + 6 * kVertBytes, in.tileVerts, static_cast<size_t>(tileVerts) * kVertBytes);
    }
    const VkDeviceSize wallBytes = static_cast<VkDeviceSize>(in.wallVertCount) * kVertBytes;
    if (wallBytes > wall_[cur_].size) {  // this slot's fence was waited for above, so nothing is reading its buffer
        freeBuffer(wall_[cur_]);
        if (!makeBuffer(wall_[cur_], wallBytes + wallBytes / 2, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT, "wall vertex buffer")) return 0;
    }
    if (wallBytes > 0 && in.wallVerts) std::memcpy(wall_[cur_].mapped, in.wallVerts, static_cast<size_t>(wallBytes));
    const bool upOverlay = static_cast<bool>(in.overlay);
    if (upOverlay) in.overlay(f.frame.mapped, static_cast<size_t>(fw_) * fh_ * 4u);

    VkResult rr = fn_.ResetFences(device_, 1, &f.fence);
    if (rr != VK_SUCCESS) { fail("reset fence", rr); return 0; }
    if (!recordMesh(f, idx, in, in.wallVerts ? in.wallVertCount : 0, tileVerts, upAtlas, upSky, atlasCopies, skyCopies, tileCopies, upOverlay)) return 0;

    const VkPipelineStageFlags waitStage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    si.waitSemaphoreCount = 1; si.pWaitSemaphores = &f.acquired; si.pWaitDstStageMask = &waitStage;
    si.commandBufferCount = 1; si.pCommandBuffers = &f.cmd;
    si.signalSemaphoreCount = 1; si.pSignalSemaphores = &renderDone_[idx];
    rr = fn_.QueueSubmit(queue_, 1, &si, f.fence);
    if (rr != VK_SUCCESS) { fail("vkQueueSubmit", rr); return 0; }
    VkPresentInfoKHR pi{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
    pi.waitSemaphoreCount = 1; pi.pWaitSemaphores = &renderDone_[idx];
    pi.swapchainCount = 1; pi.pSwapchains = &swapchain_; pi.pImageIndices = &idx;
    rr = fn_.QueuePresentKHR(queue_, &pi);
    if (rr == VK_ERROR_OUT_OF_DATE_KHR) needRecreate_ = true;
    else if (rr != VK_SUCCESS && rr != VK_SUBOPTIMAL_KHR) { fail("vkQueuePresentKHR", rr); return 0; }
    cur_ = (cur_ + 1) % kFrames;
    return 1;
}
