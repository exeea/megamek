/* Copyright (C) 2027 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import megamek.common.Hex;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import org.junit.jupiter.api.Test;
import org.megamek.render.math.Vector3;

class GpuBlastShadowsTest {
    private static final Coords BLAST = new Coords(3, 5), RIDGE = new Coords(6, 5), BEHIND = new Coords(9, 5), OPEN = new Coords(3, 1);

    private static BoardScene scene(int ridge) throws Exception {
        var board = Board.createEmptyBoard(12, 11);
        for (int y = 4; y <= 6; y++) { board.setHex(new Coords(RIDGE.getX(), y), new Hex(ridge, "pavement:1", "")); }
        return BoardScenes.scene(board);
    }

    private static GpuLavaLighting.Source fireball(Coords at, float level, float radius) {
        var centre = BoardGeometry.center(at, level);
        return new GpuLavaLighting.Source(-1, centre, 1, new Vector3(1, 1, 1), BoardRelief.metres(200), null, radius * BoardGeometry.level());
    }

    private static GpuBlastShadows.Shade ready(GpuBlastShadows shadows, GpuLavaLighting.Source... lights) throws InterruptedException {
        for (int i = 0; i < 2000; i++) {
            shadows.prepare(List.of(lights));
            var shade = shadows.of(lights[lights.length - 1]);
            if (shade != null) { return shade; }
            Thread.sleep(5);
        }
        throw new AssertionError("No map after ten seconds");
    }

    /** The hidden share at a level over the middle of a hex: lava-lighting.glsl for the nearest cell. */
    private static float hidden(GpuBlastShadows.Shade shade, GpuLavaLighting.Source light, Coords at, float level) {
        var data = new int[shade.words()];
        shade.write(light.position(), light.radius(), data, 0);
        var to = BoardGeometry.center(at, 0).sub(light.position());
        double turn = 2 * Math.PI / GpuBlastShadows.DIRECTIONS;
        int direction = Math.floorMod(Math.round(Math.atan2(to.y, to.x) / turn), GpuBlastShadows.DIRECTIONS);
        int distance = (int) Math.round(Math.log(1 + Math.hypot(to.x, to.y) / shade.spread()) / turn);
        int cell = data[distance * GpuBlastShadows.DIRECTIONS + direction];
        float foot = .25f * (short) cell, head = .25f * (cell >> 16);
        return Math.clamp((foot - level * BoardGeometry.level() + shade.ground()) / Math.max(foot - head, .001f), 0, 1);
    }

    @Test
    void aRidgeHidesTheFireballFromTheGroundBehindItOnly() throws Exception {
        var shadows = new GpuBlastShadows();
        shadows.install(scene(4), ignored -> null, TerrainSettings.capture());
        // The ridge stands at level 4. The fireball reaches from level 3 to level 7.
        var light = fireball(BLAST, 5, 2);
        var shade = ready(shadows, light);
        assertEquals(1, hidden(shade, light, BEHIND, 0), "The ground behind the ridge sees nothing of the fireball");
        float half = hidden(shade, light, BEHIND, 3);
        assertTrue(half > .1f && half < .9f, "Higher up there the top of it shows: " + half);
        assertEquals(0, hidden(shade, light, BEHIND, 6), "And above the ridge all of it");
        assertEquals(0, hidden(shade, light, RIDGE, 4.5f), "The ridge does not shade its own top");
        assertEquals(0, hidden(shade, light, OPEN, .1f), .02f, "Open ground is lit");
        var risen = fireball(BLAST, 15, 2);
        assertEquals(0, hidden(ready(shadows, risen), risen, BEHIND, .1f), "The same map lets a risen fireball look over the ridge");
    }

    @Test
    void onlyABuildingVanishesWithinTheFireball() throws Exception {
        // In one line with the middle of the hex between them.
        Coords near = new Coords(4, 5), far = new Coords(8, 5);
        var light = fireball(near, 5, 2);
        var wide = new GpuLavaLighting.Source(-1, light.position(), 1, light.color(), light.size(), null, 4 * BoardGeometry.width());
        var block = "pavement:1;building:2:0;bldg_elev:4;bldg_cf:40";
        for (var hex : List.of(new Hex(4, "pavement:1", ""), new Hex(0, block, ""))) {
            var board = Board.createEmptyBoard(12, 11);
            board.setHex(RIDGE, hex);
            var scene = BoardScenes.scene(board);
            var shadows = new GpuBlastShadows();
            shadows.install(scene, ignored -> null, TerrainSettings.capture());
            assertEquals(1, hidden(ready(shadows, light), light, far, 0), "Farther away both cast a shadow");
            shadows.prepare(List.of());
            float share = hidden(ready(shadows, wide), wide, far, 0);
            assertEquals(hex.getLevel() > 0, share > .1f, "Within the fireball only the hill does: " + share);
        }
    }

    @Test
    void packedGroundShowsTheSameFacesWithoutUnpacking() throws Exception {
        var scene = scene(4);
        var surfaces = new BoardSurface.Cache();
        // A flat hex alone has too few faces to be packed.
        var faces = new ArrayList<BoardSurface.Face>();
        for (var tile : scene.tiles()) { faces.addAll(surfaces.get(scene, tile).faces); }
        var ground = BoardTacticalGeometry.Faces.copyOf(faces);
        var shown = new ArrayList<BoardSurface.Face>();
        BoardTacticalGeometry.Faces.visit(ground, face -> shown.add(new BoardSurface.Face(face.a().cpy(), face.b().cpy(), face.c().cpy(),
              face.finish(), face.landEdge(), face.scatter())));
        assertInstanceOf(BoardTacticalGeometry.Faces.class, ground);
        assertEquals(faces, shown);
    }

    @Test
    void overlappingBlastsReadTheGroundOnce() throws Exception {
        var shadows = new GpuBlastShadows();
        var asked = new AtomicInteger();
        shadows.install(scene(4), ignored -> {
            asked.incrementAndGet();
            return null;
        }, TerrainSettings.capture());
        var first = fireball(BLAST, 5, 2);
        ready(shadows, first);
        int once = asked.get();
        assertTrue(once > 0);
        var second = fireball(BEHIND, 5, 2);
        assertEquals(1, hidden(ready(shadows, first, second), second, BLAST, 0), "Seen from the other side the ridge hides the first place");
        assertEquals(once, asked.get(), "Both lights reach all of this small board");
    }

    @Test
    void aStrikeThatWasExpectedHasShadowsInItsFirstFrame() throws Exception {
        var shadows = new GpuBlastShadows();
        shadows.install(scene(4), ignored -> null, TerrainSettings.capture());
        var light = fireball(BLAST, 5, 2);
        shadows.expect(light);
        for (int i = 0; i < 2000 && shadows.of(light) == null; i++) {
            assertEquals(0, shadows.prepare(List.of()), "It shades nothing yet");
            Thread.sleep(5);
        }
        // The ground changes with the flash.
        shadows.install(scene(3), ignored -> null, TerrainSettings.capture());
        shadows.expect(null);
        assertTrue(shadows.prepare(List.of(light)) > 0);
        assertEquals(1, hidden(shadows.of(light), light, BEHIND, 0));
        shadows.prepare(List.of());
        assertNull(shadows.of(light), "Nothing of a board is kept for a blast that is over");
    }

    @Test
    void aBlastKeepsItsShadowsWhileTheBoardChangesUnderIt() throws Exception {
        var shadows = new GpuBlastShadows();
        shadows.install(scene(4), ignored -> null, TerrainSettings.capture());
        var light = fireball(BLAST, 5, 2);
        ready(shadows, light);
        shadows.install(scene(0), ignored -> null, TerrainSettings.capture());
        for (int i = 0; i < 2000; i++) {
            shadows.prepare(List.of(light));
            var shade = shadows.of(light);
            assertNotNull(shade, "No frame is without its map");
            if (hidden(shade, light, BEHIND, .1f) == 0) { return; }
            Thread.sleep(5);
        }
        throw new AssertionError("The levelled ridge still casts its shadow");
    }
}
