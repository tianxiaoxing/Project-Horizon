#version 300 es
// SPDX-License-Identifier: MIT
precision highp float;
uniform sampler2D previousFrame;
uniform sampler2D currentFrame;
uniform sampler2D flow;
uniform float phase;
in vec2 uv;
out vec4 color;
const vec2 px=1.0/vec2(1280.,720.);
float distanceRGB(vec3 a,vec3 b) { return dot(abs(a-b),vec3(.27,.56,.17)); }
void main() {
    vec3 b=texture(currentFrame,uv).rgb;
    if (phase>=1.) { color=vec4(b,1.);return; }
    vec3 a=texture(previousFrame,uv).rgb;
    float delta=distanceRGB(a,b);
    if (delta<.008) { color=vec4(b,1.);return; }
    vec3 match=texture(flow,uv).rgb;
    vec2 d=(match.xy*255.-128.)*px;
    vec3 lo=texture(previousFrame,uv-phase*d).rgb;
    vec3 hi=texture(currentFrame,uv+(1.-phase)*d).rgb;
    float gap=distanceRGB(lo,hi);
    float trust=match.z*(1.-smoothstep(.04,.16,gap))*smoothstep(0.,.03,delta);
    // Prefer the temporally closer original at occlusions and scene cuts.
    float blend=mix(phase,step(.5,phase),smoothstep(.055,.18,delta));
    color=vec4(mix(mix(a,b,blend),mix(lo,hi,phase),trust),1.);
}
