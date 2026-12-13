// SPDX-License-Identifier: MIT
#version 450
layout(location = 0) in vec2 uv;
layout(location = 0) out vec4 color;
layout(set = 0, binding = 0) uniform sampler2D source;
void main() {
    // A little endian XRGB callback stores B,G,R,X. Never use X as alpha.
    color = vec4(texture(source, uv).bgr, 1.0);
}
