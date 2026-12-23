package com.bettercam.app.gl

/** GLSL twins of the CPU code in `:imaging` (Lut3D, Finish). Change one, change the other. */
internal object Shaders {
    const val VERTEX = """#version 300 es
uniform mat4 uTexMatrix;
out vec2 vTex;
out vec2 vPos;
void main() {
    // One oversized triangle covers the viewport; no vertex buffer needed.
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    vPos = p;
    vTex = (uTexMatrix * vec4(p, 0.0, 1.0)).xy;
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}"""

    private const val HEAD = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
precision highp int;
precision mediump sampler3D;
uniform samplerExternalOES uFrame;
in vec2 vTex;
in vec2 vPos;
out vec4 color;
"""

    /** Plain copy, for read-back. */
    const val COPY = HEAD + """
void main() { color = vec4(texture(uFrame, vTex).rgb, 1.0); }"""

    /** Keeps only what is bright enough to glow. */
    const val GLOW_SOURCE = HEAD + """
void main() {
    float l = dot(texture(uFrame, vTex).rgb, vec3(0.2126, 0.7152, 0.0722));
    color = vec4(vec3(smoothstep(0.72, 1.0, l)), 1.0);
}"""

    const val BLUR = """#version 300 es
precision mediump float;
uniform sampler2D uImage;
uniform vec2 uStep;
in vec2 vTex;
in vec2 vPos;
out vec4 color;
void main() {
    float s = texture(uImage, vPos).r * 0.1964;
    s += (texture(uImage, vPos + uStep * 1.41).r + texture(uImage, vPos - uStep * 1.41).r) * 0.2969;
    s += (texture(uImage, vPos + uStep * 3.29).r + texture(uImage, vPos - uStep * 3.29).r) * 0.0945;
    s += (texture(uImage, vPos + uStep * 5.18).r + texture(uImage, vPos - uStep * 5.18).r) * 0.0104;
    color = vec4(vec3(s), 1.0);
}"""

    const val MAIN = HEAD + """
uniform sampler3D uLut;
uniform float uLutSize;
uniform sampler2D uGlow;
uniform sampler2D uMask;
uniform mat4 uTexMatrix;
uniform vec2 uSize;        // output pixels
uniform vec2 uVisible;     // share of the output that ends up in the photo
uniform float uVignette;
uniform float uGrain;
uniform float uGrainCell;
uniform float uGrainSeed;
uniform float uBloom;
uniform float uHalation;
uniform float uBlur;       // portrait blur radius as a share of the long side, 0 = off
uniform float uLeak;
uniform vec3 uPeak;        // focus peaking colour
uniform float uZebra;      // brightness from which the zebra shows
uniform int uAssist;       // 1 zebra, 2 peaking, 4 false colour

const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);

vec3 frame(vec2 p) { return texture(uFrame, (uTexMatrix * vec4(p, 0.0, 1.0)).xy).rgb; }

float noise(ivec2 c) {
    uint n = uint(c.x) * 374761393u + uint(c.y) * 668265263u;
    n = (n ^ (n >> 13)) * 1274126177u;
    n = n ^ (n >> 16);
    return float((n & 65535u) + (n >> 16)) / 65535.0 - 1.0;
}

float grain(vec2 p) {
    ivec2 c = ivec2(floor(p));
    vec2 t = fract(p);
    return mix(mix(noise(c), noise(c + ivec2(1, 0)), t.x), mix(noise(c + ivec2(0, 1)), noise(c + ivec2(1, 1)), t.x), t.y);
}

vec3 portrait(vec3 sharp) {
    float subject = smoothstep(0.12, 0.88, texture(uMask, vPos).r);
    if (subject > 0.995) return sharp;
    vec2 radius = uBlur * max(uSize.x, uSize.y) / uSize;
    vec3 sum = vec3(0.0);
    float total = 0.0;
    for (int i = 0; i < 28; i++) {
        float a = float(i) * 2.39996323;
        float r = sqrt((float(i) + 0.5) / 28.0);
        vec2 p = clamp(vPos + vec2(cos(a), sin(a)) * r * radius, 0.0, 1.0);
        vec3 c = frame(p);
        c *= c;
        float peak = max(c.r, max(c.g, c.b));
        float w = (1.001 - smoothstep(0.12, 0.88, texture(uMask, p).r)) * (1.0 + 4.0 * peak * peak * peak);
        sum += c * w;
        total += w;
    }
    return mix(sqrt(sum / total), sharp, subject);
}

vec3 falseColour(float l) {
    if (l < 0.03) return vec3(0.45, 0.10, 0.75);
    if (l < 0.10) return vec3(0.10, 0.30, 0.90);
    if (l > 0.98) return vec3(1.00, 0.10, 0.10);
    if (l > 0.92) return vec3(1.00, 0.85, 0.10);
    if (l > 0.42 && l < 0.48) return vec3(0.15, 0.75, 0.30);
    if (l > 0.60 && l < 0.68) return vec3(1.00, 0.55, 0.65);
    return vec3(l);
}

void main() {
    vec3 raw = texture(uFrame, vTex).rgb;
    vec3 c = raw;
    if (uBlur > 0.0) c = portrait(c);
    c = texture(uLut, (clamp(c, 0.0, 1.0) * (uLutSize - 1.0) + 0.5) / uLutSize).rgb;

    if (uBloom > 0.0 || uHalation > 0.0) {
        float s = texture(uGlow, vTex).r;
        vec3 add = clamp(s * (uBloom * 0.55 + uHalation * vec3(0.75, 0.20, 0.04)), 0.0, 1.0);
        c = 1.0 - (1.0 - c) * (1.0 - add);
    }
    if (uLeak > 0.0) {
        vec2 q = (vPos - 0.5) / uVisible + 0.5;
        float v = 1.0 - q.y;
        float edge = q.x + 0.07 * sin(v * 5.0 + 0.6) + 0.03 * sin(v * 13.0) - 0.12 * abs(v - 0.35);
        float s = smoothstep(0.70, 1.04, edge);
        s = s * s * 0.95 * uLeak;
        c = 1.0 - (1.0 - c) * (1.0 - s * vec3(1.0, 0.42, 0.13));
    }
    if (uVignette != 0.0) {
        vec2 size = uSize * uVisible;
        float aspect = size.x / size.y;
        vec2 s = aspect > 1.0 ? vec2(1.0, mix(1.0, 1.0 / aspect, 0.5)) : vec2(mix(1.0, aspect, 0.5), 1.0);
        vec2 d = (vPos - 0.5) / uVisible * 2.0 * s;
        c *= 1.0 - uVignette * 0.85 * smoothstep(0.12, 1.05, dot(d, d) / dot(s, s));
    }
    if (uGrain > 0.0) {
        float l = dot(c, LUMA);
        c += grain(vPos * uSize / uGrainCell + uGrainSeed) * uGrain * 0.17 * (0.35 + 2.6 * l * (1.0 - l));
    }

    if (uAssist != 0) {
        float l = dot(raw, LUMA);
        if ((uAssist & 4) != 0) c = falseColour(l);
        if ((uAssist & 2) != 0) {
            vec2 px = 1.0 / uSize;
            float gx = dot(frame(vPos + vec2(px.x, 0.0)) - frame(vPos - vec2(px.x, 0.0)), LUMA);
            float gy = dot(frame(vPos + vec2(0.0, px.y)) - frame(vPos - vec2(0.0, px.y)), LUMA);
            c = mix(c, uPeak, smoothstep(0.10, 0.18, length(vec2(gx, gy))));
        }
        if ((uAssist & 1) != 0 && l > uZebra) {
            vec2 q = vPos * uSize / (min(uSize.x, uSize.y) / 90.0);
            if (fract((q.x + q.y) * 0.5) < 0.5) c = vec3(0.08);
        }
    }
    color = vec4(clamp(c, 0.0, 1.0), 1.0);
}"""
}
