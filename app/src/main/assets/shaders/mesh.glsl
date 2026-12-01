// mesh.glsl - open worlds drawn from voxel meshes. One file for both stages and both APIs; the host prepends
//   OpenGL ES 3.0: "#version 300 es\n#define VERTEX\n"  or  "#version 300 es\n#define FRAGMENT\n"
//   Vulkan:        "#version 450\n#define VERTEX\n"  or  "#version 450\n#define FRAGMENT\n", compiled with glslangValidator -V, which predefines VULKAN (cpp/shaders/compile_shaders.sh)
// Passes (uKind): 0 wall mesh, 1 baked ground tile, 2 far ground plane, 3 sky (fullscreen), 4 CPU overlay (fullscreen, blended),
//   5 vignette (multiplies the frame), 6 film grain / red pulse / flash (adds), 7 film grain (subtracts): the post effects of the raycaster as blend passes.
// uP[] is the uniform block built by Renderer.buildMesh (MeshFrame.uniforms):
//  0: viewW viewH camX camY      1: camH vs hz pl          2: dirX dirY planeX planeY   3: gl fogK hazeK light
//  4: tint.rgb sunAz(-99 none)   5: hazeColor.rgb rich     6: sunColor.rgb skyH         7: skyW viewportW viewportH -
#ifdef VULKAN
#define LOC(n) layout(location = n)
layout(std140, set = 0, binding = 0) uniform U {
    mat4 uVP;
    vec4 uP[8];
    vec4 uPost;      // fade, grain amplitude, red pulse (0..255), flash (0..255)
    ivec4 uSeedV;    // x: grain seed, changes every frame
};
layout(push_constant) uniform PC { int uKind; };
#define uSeed uSeedV.x
#else
precision highp float;
precision highp int;
precision highp sampler2D;
precision highp sampler2DArray;
#define LOC(n)
uniform mat4 uVP;
uniform vec4 uP[8];
uniform int uKind;
uniform vec4 uPost;      // fade, grain amplitude, red pulse (0..255), flash (0..255)
uniform int uSeed;       // grain seed, changes every frame
#endif

#ifdef VERTEX
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aUVL;
layout(location = 2) in float aShade;
LOC(0) out vec3 vUVL;
LOC(1) out float vShade;
LOC(2) out vec3 vWorld;
void main() {
#ifdef VULKAN
    int vid = gl_VertexIndex;
#else
    int vid = gl_VertexID;
#endif
    if (uKind >= 3) {                                   // fullscreen triangle
        vec2 p = vec2(float((vid << 1) & 2), float(vid & 2));
        gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
        vUVL = vec3(0.0); vShade = 1.0; vWorld = vec3(0.0);
    } else {
        vec4 c = uVP * vec4(aPos, 1.0);
#ifdef VULKAN
        gl_Position = vec4(c.x, -c.y, (c.z + c.w) * 0.5, c.w);   // Vulkan: y points down, depth runs 0..1
#else
        gl_Position = c;
#endif
        vUVL = aUVL; vShade = aShade; vWorld = aPos;
    }
}
#endif

#ifdef FRAGMENT
#ifdef VULKAN
layout(set = 0, binding = 1) uniform sampler2DArray uAtlas;
layout(set = 0, binding = 2) uniform sampler2DArray uTiles;
layout(set = 0, binding = 3) uniform sampler2D uSky;
layout(set = 0, binding = 4) uniform sampler2D uCoarse;
layout(set = 0, binding = 5) uniform sampler2D uOverlay;
#else
uniform sampler2DArray uAtlas;
uniform sampler2DArray uTiles;
uniform sampler2D uSky;
uniform sampler2D uCoarse;
uniform sampler2D uOverlay;
#endif
LOC(0) in vec3 vUVL;
LOC(1) in float vShade;
LOC(2) in vec3 vWorld;
layout(location = 0) out vec4 oColor;

const float PI = 3.14159265359;

// pixel row counted from the top of the viewport (OpenGL's window origin is the bottom left, Vulkan's the top left)
float rowFromTop(float vpH) {
#ifdef VULKAN
    return gl_FragCoord.y;
#else
    return vpH - gl_FragCoord.y;
#endif
}

// the horizon sky towards a direction, warmed towards the sun: the colour far things melt into (Renderer: hazeC)
vec3 hazeAt(float ang) {
    if (uP[5].w < 0.5) return uP[5].xyz;
    vec3 hs = texture(uSky, vec2(ang / (2.0 * PI), 0.5 / uP[6].w)).rgb;
    hs = mix(hs, uP[5].xyz, 40.0 / 256.0);
    float sd = max(0.0, cos(ang - uP[4].w));
    return mix(hs, uP[6].xyz, sd * sd * sd * sd * 0.3);
}

void main() {
    if (uKind == 3) {                                   // sky: azimuth per pixel column, elevation per pixel row, like the raycaster
        vec2 vp = uP[7].yz;
        float fx = floor(gl_FragCoord.x * uP[0].x / vp.x);
        float fy = floor(rowFromTop(vp.y) * uP[0].y / vp.y);
        float camx = 2.0 * fx / uP[0].x - 1.0;
        vec2 dv = uP[2].xy + uP[2].zw * camx;
        float ang = atan(dv.y, dv.x);
        float e = atan((uP[1].z - fy) / (uP[0].y * uP[1].y)) / (PI * 0.5);
        float v = (clamp(e, 0.0, 1.0) * (uP[6].w - 1.0) + 0.5) / uP[6].w;
        oColor = vec4(texture(uSky, vec2(ang / (2.0 * PI), v)).rgb, 1.0);
        return;
    }
    if (uKind >= 5) {                                   // post effects, same maths as the raycaster
        vec2 vp = uP[7].yz;
        vec2 q = (gl_FragCoord.xy / vp) * 2.0 - 1.0;
        float vg = clamp(1.0 - 0.38 * dot(q, q), 0.3, 1.0);
        if (uKind == 5) { oColor = vec4(vec3(vg * uPost.x), 1.0); return; }
        uvec2 c = uvec2(gl_FragCoord.xy);
        uint s = c.x * 1664525u + c.y * 22695477u + uint(uSeed);
        s ^= s >> 15; s *= 2246822519u; s ^= s >> 13; s *= 3266489917u; s ^= s >> 16;
        float nz = (float(s & 15u) - 8.0) * uPost.y / 255.0;
        if (uKind == 6) { float pos = max(nz, 0.0) + uPost.w / 255.0; oColor = vec4(pos + uPost.z / 255.0 * (1.0 - vg), pos, pos, 1.0); }
        else oColor = vec4(vec3(max(-nz, 0.0)), 1.0);
        return;
    }
    if (uKind == 4) {                                   // CPU overlay (sprites, particles)
        vec2 vp = uP[7].yz;
        oColor = texture(uOverlay, vec2(gl_FragCoord.x / vp.x, rowFromTop(vp.y) / vp.y));
        return;
    }
    float d = 1.0 / gl_FragCoord.w;                     // depth along the view direction (what the raycaster calls pp / rd)
    vec3 col; float k;
    float fog = 1.0 / (1.0 + d * d * uP[3].y);
    if (uKind == 0) {
        col = texture(uAtlas, vUVL).rgb;
        k = uP[3].w * fog * vShade;                     // light * fog * (sun side light x darker wall foot)
    } else {
        col = (uKind == 1) ? texture(uTiles, vUVL).rgb : texture(uCoarse, vWorld.xy / 256.0).rgb;
        k = uP[3].w * fog * 0.95;
    }
    col *= k * uP[4].xyz;
    float ha = 1.0 - 1.0 / (1.0 + d * d * uP[3].z);
    float ang = atan(vWorld.y - uP[0].w, vWorld.x - uP[0].z);
    col = mix(col, hazeAt(ang), ha);
    oColor = vec4(col, 1.0);
}
#endif
