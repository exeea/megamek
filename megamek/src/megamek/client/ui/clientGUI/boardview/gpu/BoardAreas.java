/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import megamek.client.ui.clientGUI.boardview.TacticalMark;
import megamek.common.board.Coords;

/** Where the marked areas' edges run. Areas that end on the same hex side keep apart in lanes inside each other. */
final class BoardAreas {
    /** The lanes that fit between a hex's side and its centre. */
    static final int LANES = 8;

    private BoardAreas() { }

    /** One area on a hex: the sides its edge runs along as bits by direction, and the lane of its line. */
    record Part(TacticalMark.Area area, int sides, int lane) { }

    /** The hexes of {@code areas} that show something: an edge, or a fill. */
    static Map<Coords, List<Part>> parts(BoardScene scene, List<TacticalMark.Area> areas) {
        Map<Coords, List<Part>> parts = new LinkedHashMap<>();
        List<Map<Coords, Integer>> lanes = new ArrayList<>();
        for (TacticalMark.Area area : areas) {
            Map<Coords, Integer> edge = edge(scene, area);
            int lane = 0;
            while (lane < lanes.size() && lane < LANES - 1 && meets(edge, lanes.get(lane))) { lane++; }
            if (lane == lanes.size()) { lanes.add(new HashMap<>()); }
            Map<Coords, Integer> taken = lanes.get(lane);
            int own = lane;
            edge.forEach((coords, sides) -> {
                taken.merge(coords, sides, (a, b) -> a | b);
                if (sides != 0 || area.filled()) {
                    parts.computeIfAbsent(coords, hex -> new ArrayList<>()).add(new Part(area, sides, own));
                }
            });
        }
        return parts;
    }

    /** The sides of each hex the area ends on, beside a hex outside it. The map's own border ends nothing. */
    private static Map<Coords, Integer> edge(BoardScene scene, TacticalMark.Area area) {
        Map<Coords, Integer> edge = new HashMap<>();
        for (Coords coords : area.hexes()) {
            if (scene.tile(coords) == null) { continue; }
            int sides = 0;
            for (int direction = 0; direction < 6; direction++) {
                Coords beside = coords.translated(direction);
                if (scene.tile(beside) != null && !area.hexes().contains(beside)) { sides |= 1 << direction; }
            }
            edge.put(coords, sides);
        }
        return edge;
    }

    private static boolean meets(Map<Coords, Integer> edge, Map<Coords, Integer> taken) {
        return edge.entrySet().stream().anyMatch(hex -> (hex.getValue() & taken.getOrDefault(hex.getKey(), 0)) != 0);
    }
}
