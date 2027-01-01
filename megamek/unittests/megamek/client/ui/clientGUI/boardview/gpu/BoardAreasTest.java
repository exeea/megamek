/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import megamek.client.ui.clientGUI.boardview.TacticalMark.Area;
import megamek.common.board.Coords;
import org.junit.jupiter.api.Test;

class BoardAreasTest {
    private static final Coords CENTRE = new Coords(4, 4);

    @Test
    void anAreaEndsOnlyBesideTheHexesOutsideIt() {
        Coords beside = CENTRE.translated(1);
        var parts = parts(area(List.of(CENTRE, beside)));
        assertEquals(0b111101, sides(parts, CENTRE), "No edge towards the area's own hex");
        assertEquals(0b101111, sides(parts, beside));

        // A ring: six inner sides, eighteen outer ones, and six round an island.
        Set<Coords> ring = new HashSet<>(CENTRE.allAdjacent());
        ring.add(new Coords(7, 7));
        parts = parts(area(ring));
        assertEquals(30, parts.values().stream().flatMap(List::stream).mapToInt(part -> Integer.bitCount(part.sides())).sum());
        assertFalse(parts.containsKey(CENTRE), "Nothing is drawn in the hole");
    }

    @Test
    void theMapsBorderEndsNoArea() {
        List<Coords> board = new ArrayList<>();
        for (int x = 0; x < 9; x++) {
            for (int y = 0; y < 9; y++) { board.add(new Coords(x, y)); }
        }
        board.add(new Coords(9, 4));
        assertTrue(parts(area(board)).isEmpty(), "A range over the whole map has no line");
        var filled = parts(new Area(board, Color.YELLOW, true));
        assertEquals(81, filled.size(), "A fill covers the map's hexes and no others");
        assertTrue(filled.values().stream().allMatch(parts -> parts.getFirst().sides() == 0));
    }

    @Test
    void areasThatEndOnOneSideRunInLanesInsideEachOther() {
        Area sensors = area(disc(1)), probe = new Area(disc(1), Color.MAGENTA, false);
        Area apart = new Area(List.of(new Coords(0, 0)), Color.CYAN, false);
        var parts = parts(sensors, probe, apart);
        assertEquals(0, lane(parts, sensors));
        assertEquals(1, lane(parts, probe));
        assertEquals(0, lane(parts, apart), "An area that meets none moves for none");

        List<Area> many = new ArrayList<>();
        for (int i = 0; i < BoardAreas.LANES + 3; i++) { many.add(new Area(disc(1), new Color(i, 0, 0), false)); }
        assertEquals(BoardAreas.LANES - 1, lane(parts(many.toArray(Area[]::new)), many.getLast()), "The lanes stay inside the hex");
    }

    private static Map<Coords, List<BoardAreas.Part>> parts(Area... areas) {
        List<BoardScene.Tile> tiles = new ArrayList<>();
        for (int x = 0; x < 9; x++) {
            for (int y = 0; y < 9; y++) {
                tiles.add(BoardScenes.newTile(new Coords(x, y), 0, -1, false, 0, BoardScene.Surface.GRASS, List.of(),
                      List.of()));
            }
        }
        return BoardAreas.parts(new BoardScene(0, 9, 9, tiles, List.of(), List.of(), -1, "", List.of()), List.of(areas));
    }

    private static Area area(Collection<Coords> hexes) { return new Area(hexes, Color.CYAN, false); }

    private static Set<Coords> disc(int radius) { return new HashSet<>(CENTRE.allAtDistanceOrLess(radius)); }

    private static int sides(Map<Coords, List<BoardAreas.Part>> parts, Coords coords) {
        return parts.get(coords).getFirst().sides();
    }

    private static int lane(Map<Coords, List<BoardAreas.Part>> parts, Area area) {
        return parts.values().stream().flatMap(List::stream).filter(part -> part.area().equals(area)).findFirst()
              .orElseThrow().lane();
    }
}
