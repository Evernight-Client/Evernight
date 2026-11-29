#version 330 core

out vec4 color;

in vec2 v_TexCoord;

uniform sampler2D u_Texture;

// Blur extent in UV space. The sign is irrelevant because the taps are symmetric around the pixel.
uniform vec2 u_Velocity;
uniform int u_Samples;

void main() {
    if (u_Samples < 2 || dot(u_Velocity, u_Velocity) < 1.0e-10) {
        color = texture(u_Texture, v_TexCoord);
        return;
    }

    vec4 sum = vec4(0.0);
    float lastIndex = float(u_Samples - 1);

    for (int i = 0; i < u_Samples; i++) {
        float progress = float(i) / lastIndex - 0.5;
        sum += texture(u_Texture, v_TexCoord + u_Velocity * progress);
    }

    color = sum / float(u_Samples);
}
