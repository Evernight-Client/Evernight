#version 330 core

out vec4 color;

in vec2 v_TexCoord;
in vec2 v_OneTexel;

uniform sampler2D u_Texture;
// Depth of the world pass for this frame; it carries the per-pixel motion the color buffer lacks.
uniform sampler2D u_Depth;
// Output of the previous frame, only read by the frame-blend mode.
uniform sampler2D u_History;

// Inverse of this frame's view-projection and the view-projection of the previous frame. Together
// they map a pixel onto the screen position the same surface occupied one frame ago.
uniform mat4 u_CurrentClipInverse;
uniform mat4 u_PreviousProjectionView;
uniform vec3 u_CameraDelta;
uniform float u_Strength;
uniform float u_MaxPixels;

// 0 = frame blend, 1 = adaptive reprojection, 2 = fixed high-sample reprojection.
uniform int u_Mode;
uniform int u_MinTaps;
uniform int u_MaxTaps;
uniform float u_TapSpacing;
uniform float u_HistoryWeight;

const int MAX_TAPS = 32;

// Offsets the tap pattern per pixel so long streaks break up into noise instead of visible bands.
float interleavedGradientNoise(vec2 pixel) {
    return fract(52.9829189 * fract(dot(pixel, vec2(0.06711056, 0.00583715))));
}

// Cheapest path: no depth, no reprojection, just keep part of the previous frame around.
vec4 frameBlend(vec4 current) {
    if (u_HistoryWeight > 0.0) {
        vec3 previous = texture(u_History, v_TexCoord).rgb;
        current.rgb = mix(current.rgb, previous, u_HistoryWeight);
    }
    return current;
}

// Screen-space streak of this pixel, in output-target pixels. Returns a zero vector when the pass
// cannot reproject the pixel, which every caller treats as "leave it sharp".
vec2 reprojectedStreakPixels() {
    float depth = texture(u_Depth, v_TexCoord).r;
    vec4 cameraRelative = u_CurrentClipInverse * vec4(v_TexCoord * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    if (abs(cameraRelative.w) < 1.0e-6) {
        return vec2(0.0);
    }

    // Move the recovered position to where the previous camera stood, then project it with the
    // previous view-projection. Rotations and translation both end up in the screen delta.
    vec3 previousPosition = cameraRelative.xyz / cameraRelative.w + u_CameraDelta;
    vec4 previousClip = u_PreviousProjectionView * vec4(previousPosition, 1.0);
    if (abs(previousClip.w) < 1.0e-6) {
        return vec2(0.0);
    }

    vec2 previousUv = previousClip.xy / previousClip.w * 0.5 + 0.5;
    vec2 velocityPixels = (v_TexCoord - previousUv) * u_Strength / v_OneTexel;
    // Teleports and lag spikes would otherwise smear across the whole screen.
    float lengthPixels = length(velocityPixels);
    if (lengthPixels > u_MaxPixels) {
        velocityPixels *= u_MaxPixels / lengthPixels;
    }
    return velocityPixels;
}

void main() {
    vec4 texel = texture(u_Texture, v_TexCoord);

    if (u_Mode == 0) {
        color = frameBlend(texel);
        return;
    }
    if (u_MaxTaps < 2) {
        color = texel;
        return;
    }

    vec2 velocityPixels = reprojectedStreakPixels();
    float lengthPixels = length(velocityPixels);
    if (lengthPixels < 0.5) {
        color = texel;
        return;
    }

    // Adaptive mode spends one tap per u_TapSpacing pixels of streak, clamped to its budget; the
    // fixed mode always pays for the whole high tap count.
    int taps = u_MaxTaps;
    if (u_Mode == 1) {
        taps = clamp(int(ceil(lengthPixels / u_TapSpacing)), u_MinTaps, u_MaxTaps);
    }
    taps = max(taps, 1);

    vec2 stepUv = velocityPixels * v_OneTexel;
    float jitter = interleavedGradientNoise(gl_FragCoord.xy);
    vec3 sum = vec3(0.0);

    for (int i = 0; i < MAX_TAPS; i++) {
        if (i >= taps) {
            break;
        }
        float progress = (float(i) + jitter) / float(taps) - 0.5;
        sum += texture(u_Texture, v_TexCoord + stepUv * progress).rgb;
    }

    // Keep the center alpha: the world target stores a full-coverage image, so blurring it would
    // only fade the streaks where they run off-screen.
    color = vec4(sum / float(taps), texel.a);
}
