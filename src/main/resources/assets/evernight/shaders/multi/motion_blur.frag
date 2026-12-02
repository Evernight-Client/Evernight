#version 330 core

out vec4 color;

in vec2 v_TexCoord;
in vec2 v_OneTexel;

uniform sampler2D u_Texture;
// Depth of the world pass for this frame; it carries the per-pixel motion the color buffer lacks.
uniform sampler2D u_Depth;

// Inverse of this frame's view-projection and the view-projection of the previous frame. Together
// they map a pixel onto the screen position the same surface occupied one frame ago.
uniform mat4 u_CurrentClipInverse;
uniform mat4 u_PreviousProjectionView;
uniform vec3 u_CameraDelta;
uniform float u_Strength;
uniform float u_MaxPixels;
uniform int u_Samples;

// Offsets the tap pattern per pixel so long streaks break up into noise instead of visible bands.
float interleavedGradientNoise(vec2 pixel) {
    return fract(52.9829189 * fract(dot(pixel, vec2(0.06711056, 0.00583715))));
}

void main() {
    vec4 texel = texture(u_Texture, v_TexCoord);
    if (u_Samples < 2) {
        color = texel;
        return;
    }

    // Recover the camera-relative position behind this pixel and move it to where the previous
    // camera stood. Rotations come from the previous view-projection, the translation from the
    // camera delta, so fast movement blurs even when the camera itself never turns.
    float depth = texture(u_Depth, v_TexCoord).r;
    vec4 currentClip = vec4(v_TexCoord * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 cameraRelative = u_CurrentClipInverse * currentClip;
    if (abs(cameraRelative.w) < 1.0e-6) {
        color = texel;
        return;
    }

    vec3 previousPosition = cameraRelative.xyz / cameraRelative.w + u_CameraDelta;
    vec4 previousClip = u_PreviousProjectionView * vec4(previousPosition, 1.0);
    if (abs(previousClip.w) < 1.0e-6) {
        color = texel;
        return;
    }

    vec2 previousUv = previousClip.xy / previousClip.w * 0.5 + 0.5;
    vec2 velocityPixels = (v_TexCoord - previousUv) * u_Strength / v_OneTexel;
    float lengthPixels = length(velocityPixels);
    if (lengthPixels < 0.5) {
        color = texel;
        return;
    }
    // Teleports and lag spikes would otherwise smear across the whole screen.
    if (lengthPixels > u_MaxPixels) {
        velocityPixels *= u_MaxPixels / lengthPixels;
    }

    vec2 stepUv = velocityPixels * v_OneTexel;
    float jitter = interleavedGradientNoise(gl_FragCoord.xy);
    vec3 sum = vec3(0.0);

    for (int i = 0; i < u_Samples; i++) {
        float progress = (float(i) + jitter) / float(u_Samples) - 0.5;
        sum += texture(u_Texture, v_TexCoord + stepUv * progress).rgb;
    }

    // Keep the center alpha: the world target stores a full-coverage image, so blurring it would
    // only fade the streaks where they run off-screen.
    color = vec4(sum / float(u_Samples), texel.a);
}
