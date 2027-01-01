// Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later
#version 450
// COLOR_SPACE
layout(push_constant) uniform Areas { mat4 view; vec3 hex; } pc;
layout(std430, set=0, binding=0) readonly buffer Cells { uint cells[]; };
layout(location=0) flat in ivec2 v_hex;
layout(location=1) in vec2 v_local;
layout(location=0) out vec4 fragColor;
// The marked areas of a hex (BoardAreas): each one's even line along the sides the area ends on, a glow fading from it
// into the area, and a tint when it is filled. Only colour and fill tell the areas apart.

const vec3 INK = vec3(16.0, 22.0, 24.0) / 255.0;
// Screen pixels.
const float LINE = 4.2, CASING = 1.3;
// Shares of the hex width: the first lane's distance from the side, the next lanes' from it, and the glow's reach.
const float INSET = 0.035, LANE = 0.055, GLOW = 0.2;
const float GLOW_ALPHA = 0.34, FILL_ALPHA = 0.16, CASING_ALPHA = 0.55;

/** Paints straight-alpha {@code paint} over premultiplied {@code below}. */
vec4 over(vec4 below, vec4 paint) {
    return vec4(paint.rgb * paint.a + below.rgb * (1.0 - paint.a), paint.a + below.a * (1.0 - paint.a));
}

void main() {
    float width = pc.hex.x, apothem = width * 0.4330127018922193;
    vec2 p = vec2(v_local.x, v_local.y * apothem / (pc.hex.y * 0.5));
    // Derivatives first: they are undefined after a discard in non-uniform control flow.
    vec2 dx = dFdx(p), dy = dFdy(p);
    // Each side's distance and the board pixels a screen pixel covers across it. Side 0 is north, then clockwise.
    float away[6], pixel[6];
    for (int side = 0; side < 6; side++) {
        float angle = radians(float(side) * 60.0 - 90.0);
        vec2 outward = vec2(cos(angle), sin(angle));
        away[side] = apothem - dot(p, outward);
        pixel[side] = max(length(vec2(dot(dx, outward), dot(dy, outward))), 1e-6);
    }
    // Each carrier triangle may reach past its hex: keep the hex's footprint.
    for (int side = 0; side < 6; side++) { if (away[side] < 0.0) { discard; } }

    vec4 body = vec4(0.0), lines = vec4(0.0);
    for (int i = 0; i < v_hex.y; i++) {
        vec3 tint = unpackUnorm4x8(cells[v_hex.x + 1 + 2 * i]).zyx;
        uint place = cells[v_hex.x + 2 + 2 * i];
        if (place >> 9 != 0u) { body = over(body, vec4(tint, FILL_ALPHA)); }
        float edge = 1e9, size = 1.0, lane = LANE * float((place >> 6) & 7u);
        for (int side = 0; side < 6; side++) {
            if ((place & (1u << side)) != 0u && away[side] < edge) {
                edge = away[side];
                size = pixel[side];
            }
        }
        if (edge > width) { continue; }
        float across = edge - width * (INSET + lane);
        float fade = clamp(1.0 - across / (GLOW * width), 0.0, 1.0);
        if (across > 0.0) { body = over(body, vec4(tint, GLOW_ALPHA * fade * fade)); }
        // Zoomed far out the line and its casing keep within the lane.
        float fit = min(1.0, 0.5 * LANE * width / ((0.5 * LINE + CASING) * size));
        float d = abs(across) / size;
        lines = over(lines, vec4(INK, CASING_ALPHA * clamp((0.5 * LINE + CASING) * fit + 0.5 - d, 0.0, 1.0) * fit));
        lines = over(lines, vec4(tint, clamp(0.5 * LINE * fit + 0.5 - d, 0.0, 1.0)));
    }
    vec4 colour = lines + body * (1.0 - lines.a);
    if (colour.a < 0.002) { discard; }
    fragColor = vec4(toLinear(colour.rgb / colour.a) * colour.a, colour.a);
}
