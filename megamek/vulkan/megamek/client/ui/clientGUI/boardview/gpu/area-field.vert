// Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later
#version 450
layout(push_constant) uniform Areas { mat4 view; vec3 hex; } pc;
layout(std430, set=0, binding=0) readonly buffer Cells { uint cells[]; };
layout(location=0) in vec3 a_xyz;
// The hex's first word in the table and the number of its areas.
layout(location=1) in vec2 a_hex;
layout(location=0) flat out ivec2 v_hex;
layout(location=1) out vec2 v_local;
void main() {
    v_hex = ivec2(a_hex + 0.5);
    vec2 cell = vec2(cells[v_hex.x] & 0xFFFFu, cells[v_hex.x] >> 16);
    vec2 center = vec2((cell.x * 0.75 + 0.5) * pc.hex.x, (cell.y + mod(cell.x, 2.0) * 0.5 + 0.5) * pc.hex.y);
    // Board pixels from the hex's centre, y down.
    v_local = a_xyz.xy * vec2(1.0, -1.0) / pc.hex.z - center;
    gl_Position = pc.view * vec4(a_xyz, 1.0);
    gl_Position.y = -gl_Position.y;
}
