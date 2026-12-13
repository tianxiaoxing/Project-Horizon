#version 300 es
// SPDX-License-Identifier: MIT
// One vector per 16x16 block. Match the two real frames about their midpoint.
precision highp float;
uniform sampler2D previousFrame;
uniform sampler2D currentFrame;
in vec2 uv;
out vec4 color;
const vec2 px=1.0/vec2(1280.,720.);

float cost(vec2 displacement, float level) {
    vec2 radius=px*exp2(level+0.7);
    vec2 d=displacement*px*0.5;
    float sum=0.;
    for (int i=-1;i<=1;i++) {
        for (int k=-1;k<=1;k++) {
            vec2 q=uv+vec2(i,k)*radius;
            vec3 a=textureLod(previousFrame,q-d,level).rgb;
            vec3 b=textureLod(currentFrame,q+d,level).rgb;
            sum+=dot(abs(a-b),vec3(.25,.6,.15));
        }
    }
    return sum/9. + length(displacement)*.00008;
}

void main() {
    vec2 best=vec2(0.);
    float start=cost(best,1.0);
    if (start < .003) {
        color=vec4(vec2(128./255.),1.,0.);
        return;
    }
    float error=start;
    for (int stage=0;stage<6;stage++) {
        float level=clamp(4.-float(stage),0.,3.);
        float stepSize=exp2(5.-float(stage));
        vec2 origin=best;
        error=cost(origin,level);
        for (int dir=0;dir<4;dir++) {
            vec2 axis=dir<2?vec2(stepSize,0.):vec2(0.,stepSize);
            vec2 v=origin+((dir&1)==0?axis:-axis);
            float score=cost(v,level);
            if (score<error) { best=v; error=score; }
        }
    }
    float confidence=(1.-smoothstep(.018,.090,error))*smoothstep(.0,.5,(start-error)/max(.01,start));
    color=vec4((best+128.)/255.,confidence,min(1.,start*4.));
}
