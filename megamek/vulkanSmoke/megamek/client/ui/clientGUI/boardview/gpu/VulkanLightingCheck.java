/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import static org.lwjgl.vulkan.VK11.VK_BUFFER_USAGE_TRANSFER_DST_BIT;

import java.io.IOException;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import megamek.client.ui.clientGUI.boardview.BoardFieldOfView;
import megamek.common.Hex;
import megamek.common.NuclearDetonation;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import org.megamek.render.vulkan.VulkanBuffer;
import org.megamek.render.vulkan.VulkanTarget;

/** A bare board with separated light pools. Only change the observer between frames, without rebuilding terrain. */
final class VulkanLightingCheck {
    private static final Coords CRUST = new Coords(1, 4);
    private static final Coords FIRE = new Coords(6, 4);
    private static final Coords WATER = new Coords(6, 3);
    private static final Coords ICE = new Coords(6, 5);
    /** Two hexes from ground zero, one behind the ridge beside it. */
    private static final Coords SHADED = new Coords(8, 4), OPEN = new Coords(4, 4);
    private static final BoardFieldOfView.Hex BLOCKED = new BoardFieldOfView.Hex(BoardFieldOfView.Visibility.BLOCKED, 0);
    private static final BoardFieldOfView.Hex SENSOR = new BoardFieldOfView.Hex(BoardFieldOfView.Visibility.SENSOR, 0);

    private VulkanLightingCheck() { }

    private static Board pavement() {
        var board = Board.createEmptyBoard(9, 9);
        for (int x = 0; x < board.getWidth(); x++) {
            for (int y = 0; y < board.getHeight(); y++) { board.setHex(x, y, new Hex(0, "pavement:1", "")); }
        }
        return board;
    }

    static BoardScene field() {
        var board = pavement();
        board.setHex(CRUST, new Hex(0, "magma:1", ""));
        board.setHex(FIRE, new Hex(0, "pavement:1;fire:1", ""));
        board.setHex(WATER, new Hex(0, "water:4", ""));
        board.setHex(ICE, new Hex(0, "water:2;ice:1", ""));
        return GpuEditorTerrainPreviews.scene(board);
    }

    static void verify(VulkanBoardSession view, VulkanBuffer readback) {
        var board = view.board();
        var scene = board.scene();
        var effects = board.combat(null);
        var switches = board.switches();
        board.atmosphere(new BoardAtmosphere.Settings(0, 0, 0, 2, 0, 0));
        try {
            // No presentation mask, smoke or camera glow is drawn here. Measure only spill on the neighbouring surfaces.
            var surfaces = switches.with(BoardSwitch.LIGHT_GLOW, false);
            board.switches(surfaces.with(BoardSwitch.DETAILED_SKY, 1));
            var all = sample(view, readback);
            var clear = sample(view, readback, scene, BLOCKED, SENSOR);
            var fire = sample(view, readback, scene, SENSOR, BoardFieldOfView.Hex.VISIBLE);
            var crust = sample(view, readback, scene, BoardFieldOfView.Hex.VISIBLE, BLOCKED);
            int firelight = visible(clear, fire, scene, FIRE);
            int glow = visible(clear, crust, scene, CRUST);
            int lake = changed(clear, fire, scene, WATER);
            if (lake < 100) { throw new AssertionError("Missing local light on deep water: " + lake); }
            if (firelight < 100 || glow < 100 || !board.units(scene, new UnitPlayback())
                  || !Arrays.equals(all, sample(view, readback))) {
                throw new AssertionError("Local light visibility or restoration: fire " + firelight + ", crust " + glow);
            }
            System.out.printf("Verified fire and crust spill on %d and %d adjacent pixels, %d on water, LOS and restoration%n",
                  firelight, glow, lake);
            // A lit bed can be seen through thin ice at any quality. Only High adds local light to the sheet.
            board.switches(surfaces.with(BoardSwitch.DETAILED_SKY, 0));
            var low = sample(view, readback);
            var dark = sample(view, readback, scene, BLOCKED, SENSOR);
            int ice = changed(all, low, scene, ICE);
            if (ice < 100 || changed(clear, dark, scene, ICE) != 0) {
                throw new AssertionError("Unexpected local illumination of the ice sheet: " + ice);
            }
            System.out.printf("Verified %d ice pixels lit only at high quality%n", ice);
        } finally {
            board.switches(switches);
            board.units(scene, new UnitPlayback());
            board.combat(effects);
        }
    }

    /** Once the flash no longer whitens the view, the fireball lights the open ground, but not the hex behind a ridge. */
    static void verifyBlast(String device) throws IOException {
        var board = pavement();
        for (int y : new int[] { 3, 4 }) { board.setHex(new Coords(7, y), new Hex(8, "pavement:1", "")); }
        var scene = GpuEditorTerrainPreviews.scene(board);
        var night = new BoardAtmosphere.Settings(0, 0, 0, 2, 0, 0);
        var camera = new BoardCamera();
        camera.resize(640, 480);
        camera.setIsometric(false);
        camera.fit(scene);
        // No glow before the camera: only what the surfaces receive.
        var switches = BoardSwitches.BASE.with(BoardSwitch.LIGHT_GLOW, false);
        VulkanBoardSession.run(device, null, VulkanTarget.Mode.READBACK, camera,
              ignored -> new VulkanScene.Load(BoardScene.Landscape.of(scene, night, null), camera, night, null, false, switches, false).build(),
              false, false, UnitDisplayMode.DEFAULT, view -> {
                  try (var readback = new VulkanBuffer(view.gpu(), view.target().readbackBytes(), VK_BUFFER_USAGE_TRANSFER_DST_BIT, true)) {
                      var combat = view.board().combat();
                      combat.showVolumes = false;
                      double unlit = brightness(sample(view, readback), scene, OPEN);
                      var blast = new NuclearDetonation(new UUID(1, 3), scene.boardId(), FIRE, 0, 100, 10, 0, 0);
                      combat.advance(0, true, List.of(new BoardScene.Detonation(blast)), false, view.board().damage());
                      combat.advance(2, false, List.of(), false, view.board().damage());
                      double open, shaded;
                      // The first frame with the fireball asks for the map of its shadows, a later one has it.
                      long start = System.nanoTime();
                      do {
                          var lit = sample(view, readback);
                          open = brightness(lit, scene, OPEN);
                          shaded = brightness(lit, scene, SHADED);
                      } while (shaded > .7 * open && System.nanoTime() - start < 10_000_000_000L);
                      if (open < 2 * unlit || shaded > .7 * open) {
                          throw new AssertionError("Blast light: " + unlit + " before it, " + open + " in the open, " + shaded + " behind a ridge");
                      }
                      System.out.printf("Verified blast light: %.0f before it, %.0f in the open, %.0f behind a ridge%n", unlit, open, shaded);
                  }
                  return false;
              });
    }

    private static double brightness(int[] pixels, BoardScene scene, Coords at) {
        int id = VulkanScene.id(scene, at), count = pixels.length / 3, covered = 0;
        long sum = 0;
        for (int p = 0; p < count; p++) {
            if (pixels[count + p] != id) { continue; }
            sum += (pixels[p] & 255) + (pixels[p] >> 8 & 255) + (pixels[p] >> 16 & 255);
            covered++;
        }
        return (double) sum / Math.max(1, covered);
    }

    private static int changed(int[] first, int[] second, BoardScene scene, Coords at) {
        int id = VulkanScene.id(scene, at);
        int count = first.length / 3;
        int changed = 0;
        for (int p = 0; p < count; p++) {
            if (first[count + p] == id && first[p] != second[p]) { changed++; }
        }
        return changed;
    }

    private static int visible(int[] clear, int[] lit, BoardScene scene, Coords source) {
        int count = clear.length / 3;
        if (!Arrays.equals(clear, count, clear.length, lit, count, lit.length)) {
            throw new AssertionError("A light changed geometry or picking");
        }
        int warm = 0;
        for (int p = 0; p < count; p++) {
            int id = clear[p + count];
            if (id == 0 || id > scene.tiles().size() || (lit[p] & 255) <= (clear[p] & 255)) { continue; }
            int distance = scene.tiles().get(id - 1).coords().distance(source);
            if (distance == 1) { warm++; }
            if (distance > 3) { throw new AssertionError("Spill from a hidden hex at " + id); }
        }
        return warm;
    }

    private static int[] sample(VulkanBoardSession view, VulkanBuffer readback, BoardScene s,
          BoardFieldOfView.Hex crust, BoardFieldOfView.Hex fire) {
        var cells = new BoardFieldOfView.Hex[s.tiles().size()];
        Arrays.fill(cells, BoardFieldOfView.Hex.VISIBLE);
        cells[VulkanScene.id(s, CRUST) - 1] = crust;
        cells[VulkanScene.id(s, FIRE) - 1] = fire;
        var mask = new BoardFieldOfView(s.width(), s.height(), List.of(cells), 0, 0, true, false, false);
        var changed = new BoardScene(s.boardId(), s.width(), s.height(), s.tiles(), s.units(), s.plannedPath(),
              s.selectedId(), s.phase(), s.commands(), s.light(), s.firingLines(), s.rangeBorders(), s.markers(),
              s.tactical(), s.rangeLabels(), mask);
        if (!view.board().units(changed, new UnitPlayback())) { throw new AssertionError("Unexpected terrain rebuild"); }
        return sample(view, readback);
    }

    private static int[] sample(VulkanBoardSession view, VulkanBuffer readback) {
        var target = view.target();
        var pixels = VulkanBoardPreview.render(view.board(), target, view.commands(), readback, 0);
        var data = new int[3 * target.width() * target.height()];
        pixels.order(ByteOrder.nativeOrder()).asIntBuffer().get(data);
        return data;
    }
}
