/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import java.util.Arrays;
import java.util.BitSet;
import java.util.function.Function;

import jakarta.annotation.Nullable;
import megamek.client.ui.clientGUI.boardview.BoardElectronicWarfare;
import megamek.client.ui.toolkit.UiTheme;
import megamek.common.board.Coords;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.megamek.render.FloatArray;
import org.megamek.render.math.Color;
import org.megamek.render.vulkan.VulkanCellDrape;
import org.megamek.render.vulkan.VulkanTarget;

/** Electronic warfare fields draped over terrain. Only changes to the covered hexes rebuild geometry. */
final class VulkanElectronicWarfare {
    /** The table begins with own and enemy lines, then own and enemy pulse glows. */
    private static final int[] COLOURS = { Color.rgba8888(UiTheme.MINT), Color.rgba8888(UiTheme.CORAL),
          Color.rgba8888(GpuElectronicWarfare.OWN_PULSE), Color.rgba8888(GpuElectronicWarfare.ENEMY_PULSE) };
    private final VulkanCellDrape drape;
    private final Function<Coords, BoardTacticalGeometry.Surface> surfaces;
    private final GpuElectronicWarfare.State state = new GpuElectronicWarfare.State();
    private final float[] constants = new float[VulkanCellDrape.CONSTANTS];
    private final FloatArray triangles = new FloatArray();
    private BitSet covered = new BitSet();
    private int[] table = COLOURS;
    private boolean fields, hatch;

    VulkanElectronicWarfare(VulkanCellDrape drape, Function<Coords, BoardTacticalGeometry.Surface> surfaces) {
        this.drape = drape;
        this.surfaces = surfaces;
        // The drape outlives boards: drop the previous board's fields.
        drape.geometry(triangles.items, 0);
        drape.cells(new int[0]);
    }

    /** Follow the current scene, pointer and tactical overlay settings. */
    void update(BoardScene scene, @Nullable Coords hover, int hoveredUnit, BoardSource.UiPreferences.Overlays overlays) {
        fields = overlays.ecmFields();
        hatch = overlays.ecmHatch();
        var shown = GpuElectronicWarfare.State.shown(scene);
        boolean snapshotChanged = shown != state.shown();
        if (!state.update(shown, scene.selectedId(), hover, hoveredUnit)) { return; }
        if (snapshotChanged) { carriers(scene, shown); }
        int size = COLOURS.length + shown.hexes().size();
        if (table.length != size) { table = Arrays.copyOf(COLOURS, size); }
        state.texels(table, COLOURS.length);
        drape.cells(table);
    }

    /** Only the hexes a field covers draw, each its own half of a field's edge: drape just theirs. */
    private void carriers(BoardScene scene, BoardElectronicWarfare shown) {
        var next = new BitSet();
        for (int i = 0; i < shown.hexes().size(); i++) {
            if ((shown.hexes().get(i) & 63) != 0) { next.set(i); }
        }
        if (next.equals(covered)) { return; }
        covered = next;
        triangles.clear();
        for (int i = covered.nextSetBit(0); i >= 0; i = covered.nextSetBit(i + 1)) {
            int x = i / shown.height(), y = i % shown.height();
            BoardTacticalGeometry.footprint(scene, surfaces, new Coords(x, y), false, x, y, triangles);
        }
        drape.geometry(triangles.items, triangles.size);
    }

    /** Advances the open field's pulse on the board's clock. */
    void advance(float seconds) {
        state.advance(seconds);
    }

    int draw(VkCommandBuffer cmd, VulkanTarget target, VulkanCamera camera, boolean tactical) {
        if (drape.triangleCount() == 0) { return 0; }
        var shown = state.shown();
        VulkanTactical.coplanar(camera.camera, constants);
        constants[16] = shown.width();
        constants[17] = shown.height();
        constants[18] = BoardGeometry.TILE_WIDTH;
        constants[19] = BoardGeometry.TILE_HEIGHT;
        constants[20] = state.centreX();
        constants[21] = state.centreY();
        constants[22] = state.border();
        constants[23] = state.pulseTime();
        constants[24] = GpuElectronicWarfare.pulseDuration;
        constants[25] = shown.strength() / 128f;
        constants[26] = BoardGeometry.hexScale();
        constants[27] = GpuElectronicWarfare.pulseIntensity;
        int flags = (tactical ? 1 : 0) | (fields ? 2 : 0) | (hatch ? 4 : 0) | state.openKinds() << 4
              | (state.ownPulse() ? 256 : 0);
        constants[28] = Float.intBitsToFloat(flags);
        return drape.draw(cmd, target, constants, 1);
    }
}
