#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

vec3 sampleColor(vec2 uv, vec2 fit) {
    uv = (uv - 0.5) * fit + 0.5;
    if (any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0)))) return vec3(0.0);
    return textureLod(InSampler, uv, 0.0).rgb;
}

float luma(vec3 rgb) {
    return dot(rgb, vec3(0.2126, 0.7152, 0.0722));
}

vec2 chroma(vec3 rgb) {
    return (rgb.br - luma(rgb)) * vec2(0.53891, 0.63500);
}

void main() {
    vec2 pixel = abs(vec2(dFdx(texCoord.x) * 0.25, dFdy(texCoord.y) * 1.5));
    vec2 source = vec2(textureSize(InSampler, 0));
    float aspect = pixel.y * source.y / (pixel.x * source.x);
    vec2 fit = max(vec2(aspect, 1.0 / aspect), vec2(1.0));
    float y = texCoord.y * 1.5;
    vec2 dx = vec2(pixel.x, 0.0);
    if (y < 1.0) {
        vec2 uv = vec2(texCoord.x, 1.0 - y);
        vec4 values = vec4(luma(sampleColor(uv - 1.5 * dx, fit)), luma(sampleColor(uv - 0.5 * dx, fit)),
                           luma(sampleColor(uv + 0.5 * dx, fit)), luma(sampleColor(uv + 1.5 * dx, fit)));
        fragColor = (16.0 + 219.0 * values) / 255.0;
    } else {
        vec2 uv = vec2(texCoord.x, 1.0 - (y - 1.0) * 2.0);
        vec4 values = vec4(chroma(sampleColor(uv - dx, fit)), chroma(sampleColor(uv + dx, fit)));
        fragColor = (128.0 + 224.0 * values) / 255.0;
    }
}
