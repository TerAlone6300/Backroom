// vk_jni.cpp - JNI glue between com.backrooms.game.VkNative and VkFramePresenter (Android only).
#define VK_USE_PLATFORM_ANDROID_KHR
#include "vk_core.h"

#include <android/native_window_jni.h>
#include <jni.h>

#include <vector>

namespace {
thread_local std::string gLastError;  // create() runs on the render thread and lastError() is read right after

struct Handle {
    VkFramePresenter presenter;
    ANativeWindow* window = nullptr;
    // scratch for presentMesh: the Java arrays are copied here so no array is held (locked) while present() waits for the GPU
    std::vector<uint32_t> atlas, sky;
    std::vector<std::vector<uint32_t>> tileData;
    std::vector<float> wall, tileVerts;
    ~Handle() {
        presenter.destroy();  // the VkSurfaceKHR must die before the window it wraps
        if (window) ANativeWindow_release(window);
    }
};
}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_com_backrooms_game_VkNative_create(JNIEnv* env, jclass, jobject surface, jint w, jint h, jboolean preferVsync) {
    ANativeWindow* win = ANativeWindow_fromSurface(env, surface);
    if (!win) { gLastError = "ANativeWindow_fromSurface failed"; return 0; }
    auto* hd = new Handle();
    hd->window = win;
    const bool ok = hd->presenter.init(
        {VK_KHR_ANDROID_SURFACE_EXTENSION_NAME},
        [win](VkInstance inst, PFN_vkGetInstanceProcAddr gipa) -> VkSurfaceKHR {
            auto create = reinterpret_cast<PFN_vkCreateAndroidSurfaceKHR>(gipa(inst, "vkCreateAndroidSurfaceKHR"));
            if (!create) return VK_NULL_HANDLE;
            VkAndroidSurfaceCreateInfoKHR ci{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
            ci.window = win;
            VkSurfaceKHR s = VK_NULL_HANDLE;
            return create(inst, &ci, nullptr, &s) == VK_SUCCESS ? s : VK_NULL_HANDLE;
        },
        static_cast<uint32_t>(w), static_cast<uint32_t>(h), preferVsync == JNI_TRUE);
    if (!ok) { gLastError = hd->presenter.error(); delete hd; return 0; }
    return reinterpret_cast<jlong>(hd);
}

JNIEXPORT jboolean JNICALL Java_com_backrooms_game_VkNative_present(JNIEnv* env, jclass, jlong handle, jintArray px, jint viewW, jint viewH) {
    auto* hd = reinterpret_cast<Handle*>(handle);
    if (!hd) return JNI_FALSE;
    const jsize need = static_cast<jsize>(hd->presenter.frameW() * hd->presenter.frameH());
    if (env->GetArrayLength(px) < need) return JNI_FALSE;
    // GetIntArrayRegion copies straight into the mapped staging buffer. GetPrimitiveArrayCritical would hold the GC
    // lock for the whole present(), which can wait for vsync.
    const bool ok = hd->presenter.present(
        [&](void* dst, size_t) { env->GetIntArrayRegion(px, 0, need, static_cast<jint*>(dst)); },
        static_cast<uint32_t>(viewW), static_cast<uint32_t>(viewH));
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_backrooms_game_VkNative_presentScene(JNIEnv* env, jclass, jlong handle, jfloatArray data, jintArray tex, jint viewW, jint viewH) {
    auto* hd = reinterpret_cast<Handle*>(handle);
    if (!hd || !data) return JNI_FALSE;
    const jsize nData = static_cast<jsize>(VkFramePresenter::kDataBytes / sizeof(jfloat));
    const jsize nTex = static_cast<jsize>(VkFramePresenter::kTexBytes / sizeof(jint));
    if (env->GetArrayLength(data) < nData || (tex && env->GetArrayLength(tex) < nTex)) return JNI_FALSE;
    VkFramePresenter::FrameInput in;
    in.fillData = [&](void* dst) { env->GetFloatArrayRegion(data, 0, nData, static_cast<jfloat*>(dst)); };
    if (tex) in.fillTex = [&](void* dst) { env->GetIntArrayRegion(tex, 0, nTex, static_cast<jint*>(dst)); };
    return hd->presenter.present(in, static_cast<uint32_t>(viewW), static_cast<uint32_t>(viewH)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_backrooms_game_VkNative_supportsMesh(JNIEnv*, jclass, jlong handle) {
    auto* hd = reinterpret_cast<Handle*>(handle);
    return hd && hd->presenter.supportsMesh() ? JNI_TRUE : JNI_FALSE;
}

// An open world from voxel meshes. Returns 0 = failed, 1 = drawn, 2 = skipped this frame (see VkFramePresenter::presentMesh).
JNIEXPORT jint JNICALL Java_com_backrooms_game_VkNative_presentMesh(
    JNIEnv* env, jclass, jlong handle, jfloatArray matrix, jfloatArray uniforms, jfloatArray post, jint atlasVersion, jobjectArray atlas, jint skyVersion,
    jintArray sky, jint skyW, jint skyH, jintArray tileLayers, jobjectArray tileMips, jintArray coarse, jobjectArray chunks, jintArray chunkCounts,
    jfloatArray tileVerts, jint tileVertCount, jfloatArray farVerts, jintArray overlay, jint viewW, jint viewH) {
    auto* hd = reinterpret_cast<Handle*>(handle);
    if (!hd || !matrix || !uniforms || !post || !coarse || !farVerts) return 0;
    float mat[16], uni[kMeshUniformFloats], pst[4], far[6 * 7];
    static thread_local uint32_t coarseBuf[64 * 64];
    if (env->GetArrayLength(matrix) < 16 || env->GetArrayLength(uniforms) < kMeshUniformFloats || env->GetArrayLength(post) < 4 || env->GetArrayLength(coarse) < 64 * 64 || env->GetArrayLength(farVerts) < 6 * 7) return 0;
    env->GetFloatArrayRegion(matrix, 0, 16, mat);
    env->GetFloatArrayRegion(uniforms, 0, kMeshUniformFloats, uni);
    env->GetFloatArrayRegion(post, 0, 4, pst);
    env->GetFloatArrayRegion(farVerts, 0, 6 * 7, far);
    env->GetIntArrayRegion(coarse, 0, 64 * 64, reinterpret_cast<jint*>(coarseBuf));
    VkFramePresenter::MeshInput in;
    in.matrix = mat; in.uniforms = uni; in.post = pst; in.coarse = coarseBuf; in.farVerts = far;
    in.atlasVersion = atlasVersion; in.skyVersion = skyVersion;
    if (atlas) {  // the wall textures, 64 x 64 per layer, only when they changed
        const jsize n = env->GetArrayLength(atlas);
        hd->atlas.resize(static_cast<size_t>(n) * 4096);
        for (jsize i = 0; i < n; i++) {
            auto a = static_cast<jintArray>(env->GetObjectArrayElement(atlas, i));
            if (!a || env->GetArrayLength(a) < 4096) return 0;
            env->GetIntArrayRegion(a, 0, 4096, reinterpret_cast<jint*>(&hd->atlas[static_cast<size_t>(i) * 4096]));
            env->DeleteLocalRef(a);
        }
        in.atlas = hd->atlas.data(); in.atlasLayers = n;
    }
    if (sky && skyW > 0 && skyH > 0) {
        const size_t n = static_cast<size_t>(skyW) * static_cast<size_t>(skyH);
        if (static_cast<size_t>(env->GetArrayLength(sky)) < n) return 0;
        hd->sky.resize(n);
        env->GetIntArrayRegion(sky, 0, static_cast<jsize>(n), reinterpret_cast<jint*>(hd->sky.data()));
        in.sky = hd->sky.data(); in.skyW = static_cast<uint32_t>(skyW); in.skyH = static_cast<uint32_t>(skyH);
    }
    const jsize nt = tileLayers ? env->GetArrayLength(tileLayers) : 0;   // newly baked ground tiles: 4 mip levels each (272, 136, 68, 34 square)
    if (nt > 0) {
        std::vector<jint> layers(nt);
        env->GetIntArrayRegion(tileLayers, 0, nt, layers.data());
        hd->tileData.resize(static_cast<size_t>(nt) * 4);
        for (jsize t = 0; t < nt; t++) {
            VkFramePresenter::MeshInput::Tile tile{};
            tile.layer = layers[t];
            for (int l = 0; l < 4; l++) {
                const jsize need = (272 >> l) * (272 >> l);
                auto m = static_cast<jintArray>(env->GetObjectArrayElement(tileMips, t * 4 + l));
                if (!m || env->GetArrayLength(m) < need) return 0;
                std::vector<uint32_t>& dst = hd->tileData[static_cast<size_t>(t) * 4 + l];
                dst.resize(need);
                env->GetIntArrayRegion(m, 0, need, reinterpret_cast<jint*>(dst.data()));
                env->DeleteLocalRef(m);
                tile.mip[l] = dst.data();
            }
            in.tiles.push_back(tile);
        }
    }
    const jsize nc = chunks ? env->GetArrayLength(chunks) : 0;   // wall meshes: all chunks into one scratch array
    if (nc > 0) {
        std::vector<jint> counts(nc);
        env->GetIntArrayRegion(chunkCounts, 0, nc, counts.data());
        size_t total = 0;
        for (jint c : counts) total += static_cast<size_t>(c);
        hd->wall.resize(total * 7);
        size_t off = 0;
        for (jsize i = 0; i < nc; i++) {
            if (counts[i] <= 0) continue;
            auto a = static_cast<jfloatArray>(env->GetObjectArrayElement(chunks, i));
            if (!a || env->GetArrayLength(a) < counts[i] * 7) return 0;
            env->GetFloatArrayRegion(a, 0, counts[i] * 7, &hd->wall[off]);
            env->DeleteLocalRef(a);
            off += static_cast<size_t>(counts[i]) * 7;
        }
        in.wallVerts = hd->wall.data(); in.wallVertCount = static_cast<uint32_t>(total);
    }
    if (tileVerts && tileVertCount > 0 && env->GetArrayLength(tileVerts) >= tileVertCount * 7) {
        hd->tileVerts.resize(static_cast<size_t>(tileVertCount) * 7);
        env->GetFloatArrayRegion(tileVerts, 0, tileVertCount * 7, hd->tileVerts.data());
        in.tileVerts = hd->tileVerts.data(); in.tileVertCount = static_cast<uint32_t>(tileVertCount);
    }
    if (overlay) {
        const jsize need = static_cast<jsize>(hd->presenter.frameW() * hd->presenter.frameH());
        if (env->GetArrayLength(overlay) >= need) in.overlay = [&](void* dst, size_t) { env->GetIntArrayRegion(overlay, 0, need, static_cast<jint*>(dst)); };
    }
    return hd->presenter.presentMesh(in, static_cast<uint32_t>(viewW), static_cast<uint32_t>(viewH));
}

JNIEXPORT jstring JNICALL Java_com_backrooms_game_VkNative_deviceName(JNIEnv* env, jclass, jlong handle) {
    auto* hd = reinterpret_cast<Handle*>(handle);
    return env->NewStringUTF(hd ? hd->presenter.deviceName().c_str() : "");
}

JNIEXPORT void JNICALL Java_com_backrooms_game_VkNative_release(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<Handle*>(handle);
}

JNIEXPORT jstring JNICALL Java_com_backrooms_game_VkNative_lastError(JNIEnv* env, jclass) {
    return env->NewStringUTF(gLastError.c_str());
}

}  // extern "C"
