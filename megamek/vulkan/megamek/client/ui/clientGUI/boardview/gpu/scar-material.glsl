// Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later
// After terrain-damage-mask.glsl, in the sculpt and the terrain's model programs. A scar patch (GpuSurfaceScars) draws
// with its receiver's program: u_surfaceScar is 1 for the patch's draws and 0 for the receiver's own, and v_scarUV holds
// the patch's page UV and image layer. SURFACE_SCARS tells later code (terrain-ice.glsl) the helpers are here.

// Both ground and projected surfaces keep the receiving material's grain and lighting. slope is the height's gradient
// in the world (scarAt): pits and their rims take the light, and the bottom of a pit sees less of the sky.
void scarMaterial(vec4 scar, vec3 slope, vec3 face, vec3 substrate, float normalMaps,
      inout vec3 albedo, inout vec3 normal, inout float cavity, inout float roughness) {
    if (scar.r <= 0.0) return;
    albedo = mix(albedo, substrate * (2.0 * scar.g / scar.r), scar.r);
    roughness = mix(roughness, .96, scar.r);
    roughness = mix(roughness, SCAR_GLASS_ROUGHNESS, scar.b);
    cavity *= 1.0 + min(scarHeight(scar), 0.0);
    if (normalMaps > .5) {
        // The relief casts no shadow, so grazing sun would only brighten it: tilt it no further than that light allows.
        vec3 tilt = slope - face * dot(slope, face);
        float sun = 1.5 * max(dot(face, normalize(-u_light[2].xyz)), 0.0);
        tilt *= min(1.0, sun / max(length(tilt), .0001));
        // Melted ground loses its grain, not its shape.
        normal = normalize(mix(normal, face, scar.b * .88) - tilt);
    }
}
