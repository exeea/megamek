/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import java.util.List;

import megamek.client.ui.clientGUI.boardview.TacticalMark;
import megamek.common.board.Coords;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.megamek.render.FloatArray;
import org.megamek.render.IntArray;
import org.megamek.render.vulkan.VulkanCellDrape;
import org.megamek.render.vulkan.VulkanTarget;

/** Marked areas of one installed board, draped over its terrain. Only a change of the areas rebuilds them. */
final class VulkanAreas {
    private final VulkanCellDrape drape;
    private final VulkanScene.Picking ground;
    private final float[] constants = new float[VulkanCellDrape.CONSTANTS];
    private List<TacticalMark.Area> marked = List.of();

    VulkanAreas(VulkanCellDrape drape, VulkanScene.Picking ground) {
        this.drape = drape;
        this.ground = ground;
        // The drape outlives boards: drop the previous board's areas.
        drape.geometry(new float[0], 0);
    }

    void update(BoardScene scene, List<TacticalMark.Area> areas) {
        if (marked.equals(areas)) { return; }
        marked = areas;
        var triangles = new FloatArray();
        var table = new IntArray();
        // Each hex's words: its column and row, then a colour and the line's place for each area on it.
        BoardAreas.parts(scene, areas).forEach((coords, parts) -> {
            footprint(scene, coords, table.size, parts.size(), triangles);
            table.add(coords.getX() | coords.getY() << 16);
            for (var part : parts) {
                table.add(part.area().color().getRGB(), part.sides() | part.lane() << 6 | (part.area().filled() ? 1 << 9 : 0));
            }
        });
        drape.geometry(triangles.items, triangles.size);
        drape.cells(table.toArray());
    }

    /** The ground of a hex and its bridge. */
    private void footprint(BoardScene scene, Coords coords, int start, int count, FloatArray triangles) {
        BoardTacticalGeometry.footprint(scene, ground.surfaces()::get, coords, true, start, count, triangles);
        var bridge = ground.bridges().get(coords);
        if (bridge == null) { return; }
        for (var face : bridge.facets()) {
            if (face.part() == BoardBridge.Part.TOP) {
                BoardTacticalGeometry.footprint(face.a(), face.b(), face.c(), start, count, triangles);
            }
        }
    }

    int draw(VkCommandBuffer cmd, VulkanTarget target, VulkanCamera camera) {
        if (drape.triangleCount() == 0) { return 0; }
        VulkanTactical.coplanar(camera.camera, constants);
        // Clear of roads, grass and the foot of a cliff, a quarter of the annotations' lift.
        constants[14] += .25f * camera.annotationLift;
        constants[16] = BoardGeometry.TILE_WIDTH;
        constants[17] = BoardGeometry.TILE_HEIGHT;
        constants[18] = BoardGeometry.hexScale();
        return drape.draw(cmd, target, constants, 1);
    }
}
