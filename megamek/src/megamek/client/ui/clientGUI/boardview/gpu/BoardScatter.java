/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import megamek.common.Hex;
import megamek.common.board.Coords;
import megamek.common.units.Terrains;
import org.megamek.render.math.Vector3;

/**
 * Cosmetic scatter placement and the independently editable LOD0 meshes in scatter/*.glb; a bush's far levels are its
 * own file, scatter/bush-N-levels.glb (bushes.py), which the scatter stand draws.
 */
final class BoardScatter {
    /** 0 disables scatter, 1 is the baseline, 3 triples each biome's placement chance. */
    static final float DENSITY_MULTIPLIER = 3.0f;
    static final int BUSHES = 8;
    /** Metres, covering the widest authored bush variant for placement and culling. */
    static final float BUSH_RADIUS = 1.8f;

    private BoardScatter() { }

    // Scene capture needs only placement; defer geometry loading until a renderer requests a shape.
    private static final BoardKit<Map<String, Piece>> KIT = new BoardKit<>(BoardScatter::load);

    /** A plant turns about Z. Its footprint radius and bottom are invariant across all placements. */
    record Piece(BoardShape shape, float radius, float bottom) {
        static Piece of(BoardShape shape) {
            float radius2 = 0, bottom = Float.POSITIVE_INFINITY;
            for (var polygon : shape.polygons()) {
                for (var p : polygon.points()) {
                    radius2 = Math.max(radius2, p.x * p.x + p.y * p.y);
                    bottom = Math.min(bottom, p.z);
                }
            }
            return new Piece(shape, (float) Math.sqrt(radius2), bottom);
        }
    }

    private static Map<String, Piece> load() {
        List<String> names = new ArrayList<>(List.of("grass"));
        for (int variant = 0; variant < BUSHES; variant++) { names.add("bush-" + variant); }
        for (boolean block : new boolean[] { true, false }) {
            for (int variant = 0; variant < (block ? BoardRocks.BLOCKS : BoardRocks.BOULDERS); variant++) {
                names.add("stone-" + BoardRocks.name(block, variant));
            }
        }
        Map<String, Piece> shapes = new HashMap<>();
        for (String name : names) {
            Map<String, BoardShape> mesh = BoardShape.loadKit("scatter/" + name);
            String node = name + "-lod0";
            if (mesh.size() != 1 || !mesh.containsKey(node)) {
                throw new IllegalArgumentException("Scatter " + name + " must contain only " + node);
            }
            var shape = mesh.get(node);
            shapes.put(name, Piece.of(name.startsWith("stone-") ? shape.indexedStone() : shape));
        }
        return Map.copyOf(shapes);
    }

    static BoardShape shape(String name) {
        return KIT.get().get(name).shape();
    }

    /** Replace the complete immutable LOD0 kit. */
    static void reload() { KIT.reload(); }

    /** Slabs split along bedding planes even among worn boulders. Both scatter kits use the same variant. */
    static String stoneName(BoardScene.Surface surface, int variant, boolean slab) {
        return BoardRocks.name(slab || BoardRocks.blocks(surface), variant);
    }

    /** Low-poly support and picking mesh for loose stones. */
    static BoardShape rock(BoardScene.Surface surface, int variant, boolean slab) {
        return shape("stone-" + stoneName(surface, variant, slab));
    }

    /** Captured scatter that is loose stone rather than grass, plants or fungi. */
    static boolean stone(String asset) {
        return asset.equals("scatter-rock") || asset.equals("scatter-slab");
    }

    static BoardShape bush(BoardScene.Surface surface, int variant) {
        return shape(bushName(surface, variant));
    }

    /** The first half of the kit is dry, the second green. A meadow mixes a dry bush among every four. */
    private static String bushName(BoardScene.Surface surface, int variant) {
        int pick = Math.floorMod(variant, BUSHES * 2), half = BUSHES / 2;
        boolean green = surface == BoardScene.Surface.TROPICAL
              || surface == BoardScene.Surface.GRASS && pick < 3 * half;
        return "bush-" + ((green ? half : 0) + pick % half);
    }

    /** The bush of a captured plant: its turn picks the variant, as it does a loose stone's. */
    static int variant(BoardScene.Feature plant) { return Math.round(plant.rotation()); }

    static Piece plant(BoardScene.Surface surface, int variant) { return KIT.get().get(bushName(surface, variant)); }

    static Piece grass() { return KIT.get().get("grass"); }

    /** The instanced model for a captured bush. */
    static String bushAsset(BoardScene.Surface surface, int variant) {
        return "scatter/" + bushName(surface, variant) + "-levels";
    }

    /**
     * How much cosmetic cover gathers in a hex: patches a few hexes across with open ground between them, averaging 1
     * over a board. Plants and loose field stones gather in places of their own.
     */
    static float patch(Coords coords, boolean stones) {
        float x = coords.getX() * .75f, y = coords.getY() + (coords.getX() & 1) * .5f, apart = stones ? 41.3f : 0;
        return 2 * Math.clamp((BoardRelief.noise(x / 3.1f + apart, y / 3.1f - apart) - .2f) / .6f, 0, 1);
    }

    /**
     * An ordinary bush (.7) stands just above tall grass, the largest half as high again and a group's small ones
     * within it, with a level cap to keep unusually shallow boards readable.
     */
    static float bushScale(BoardShape shape, float scale) {
        float height = BoardGeometry.width() * GroundCoverPlan.MAX_HEIGHT_FRACTION * (1.15f + .8f * (scale - .7f));
        return Math.min(height, BoardGeometry.level() * .45f) / shape.height();
    }

    /**
     * Shared by captured scatter and the relief's field stones and shrubs: bare rock takes neither, and only exposed
     * depth-zero shallows can justify liquid-tile dressing; reject deeper beds before loading kits.
     */
    static boolean allowed(BoardScene.Tile tile) {
        return !tile.ultraSublevel() && !tile.backdrop().present() && !tile.bare() && !tile.liquid().volcanic()
              && !BoardFeatures.shaft(tile) && (!tile.liquid().present() || tile.waterDepth() == 0);
    }

    /** Only live scatter needs a separate plant support. Stones and dry grass use the displayed terrain. */
    static boolean plantable(BoardScene.Tile tile, BoardSurface surface, BoardScene.Feature feature) {
        return (feature.asset().equals("scatter-plant") || BoardFungus.asset(feature.asset()))
              && !feature.authoredPlacement() && feature.decoration() == null
              && !tile.liquid().present() && surface.ramps == 0 && allowed(tile);
    }

    /** Scatter never enters a pit; dry-bank placements stay above water and shallow stones break its surface. */
    static boolean visible(BoardScene scene, BoardScene.Tile owner, Vector3 base, float height) {
        if (!allowed(owner)) { return false; }
        var receiving = BoardGeometry.tile(scene, base.x, base.y);
        if (receiving != null && (receiving.ultraSublevel() || receiving.backdrop().present())) { return false; }
        if (receiving == null || !receiving.liquid().present()) { return true; }
        float water = BoardGeometry.waterZ(receiving);
        if (!owner.liquid().present() && base.z >= water) { return true; }
        return allowed(receiving) && base.z + height > water + BoardRelief.metres(.1f);
    }

    /** Cosmetic clusters leave the unit centre clear; terrain updates never reshuffle neighboring details. */
    static void capture(Hex hex, Coords coords, List<BoardScene.Feature> result) {
        boolean tundra = BoardFeatures.biome(hex) == BoardScene.Biome.TUNDRA;
        if (hex.containsTerrain(Terrains.WATER) && hex.terrainLevel(Terrains.WATER) > 0
              || hex.containsAnyTerrainOf(Terrains.ICE, Terrains.ROAD, Terrains.PAVEMENT,
              Terrains.BRIDGE, Terrains.BUILDING, Terrains.FUEL_TANK, Terrains.INDUSTRIAL, Terrains.FIELDS,
              Terrains.WOODS, Terrains.JUNGLE, Terrains.SPACE, Terrains.SKY, Terrains.MAGMA, Terrains.FIRE,
              Terrains.GEYSER, Terrains.SWAMP, Terrains.MUD, Terrains.HAZARDOUS_LIQUID, Terrains.FORTIFIED, Terrains.ROUGH)) {
            return;
        }
        BoardScene.Surface surface = BoardFeatures.surface(hex);
        float density = switch (surface) {
            case GRASS, TROPICAL -> .16f;
            case ROCK, LUNAR, VOLCANO -> .18f;
            case FUNGUS -> .09f;
            case DIRT -> .12f;
            case SAND, DESERT, MARS -> .10f;
            case SNOW -> .06f;
            case CONCRETE -> 0;
        };
        Random random = new Random(coords.getX() * 0x9E3779B97F4A7C15L
              ^ coords.getY() * 0xC2B2AE3D27D4EB4FL ^ 0x165667B19E3779F9L);
        if (random.nextFloat() >= density * DENSITY_MULTIPLIER * patch(coords, false)) {
            return;
        }
        int count = 3 + random.nextInt(4);
        // One loose group on one side of the hex: its largest piece in the middle, smaller ones scattered round it.
        double heading = random.nextDouble() * Math.PI * 2;
        float reach = 17 + 9 * random.nextFloat();
        String theme = hex.getTheme() == null ? "" : hex.getTheme().toLowerCase(Locale.ROOT);
        boolean plants = !hex.containsTerrain(Terrains.SAND)
              && !theme.contains("lunar") && !theme.contains("mars") && !theme.contains("volcan");
        for (int index = 0; index < count; index++) {
            int choice = random.nextInt(10);
            String asset = choice % 2 == 0 ? "scatter-rock" : "scatter-slab";
            if (plants && surface == BoardScene.Surface.TROPICAL && choice < 8) {
                asset = "scatter-plant";
            } else if (plants && surface == BoardScene.Surface.GRASS) {
                if (choice < 5) {
                    asset = null;
                } else if (choice < 8) {
                    asset = "scatter-plant";
                }
            } else if (plants && surface == BoardScene.Surface.DIRT && choice < 4) {
                asset = "scatter-dry-grass";
            } else if (plants && (surface == BoardScene.Surface.SAND || surface == BoardScene.Surface.DESERT) && choice == 0) {
                asset = "scatter-plant";
            }
            if (surface == BoardScene.Surface.FUNGUS) {
                asset = BoardFungus.SCATTER.get(random.nextInt(BoardFungus.SCATTER.size()));
            }
            double angle = random.nextDouble() * Math.PI * 2;
            float apart = index == 0 ? 0 : 4 + 9 * random.nextFloat();
            float rotation = random.nextFloat() * 360, size = random.nextFloat();
            float scale = index == 0 ? 1 + .45f * size : .4f + .55f * size;
            float height = (.08f + .06f * random.nextFloat()) * (.6f + .7f * scale);
            float x = (float) (Math.cos(heading) * reach + Math.cos(angle) * apart);
            float y = (float) (Math.sin(heading) * reach + Math.sin(angle) * apart);
            // Keep the whole piece between the unit's anchor and the hex's edge.
            float from = (float) Math.hypot(x, y);
            float room = Math.clamp(from, 16, 32.5f - 4 * scale) / from;
            // Native grass has its own instanced cover. Keep the random sequence for the other scatter placements.
            if (asset == null) { continue; }
            var feature = new BoardScene.Feature(asset, x * room, y * room, rotation, scale, height, 0,
                  BoardScene.FeatureKind.SCATTER);
            // Replace only tundra's plants with support-rooted dwarf shrubs. Consume the same random values so
            // its loose rocks and slabs retain their original positions, sizes and rotations.
            if (!tundra || stone(asset)) { result.add(feature); }
        }
    }
}
