/* Copyright (C) 2027 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.IntStream;

import jakarta.annotation.Nullable;
import megamek.common.board.Coords;
import org.megamek.render.math.MathUtils;
import org.megamek.render.math.Vector3;

/**
 * What the board's relief and buildings hide of a frame's fireballs. Every shadow of a fireball runs straight away from
 * it, so its map lies round it by direction and distance. One pass outwards along a direction then finds the height up
 * to which each distance lies in the shadow of whatever stands nearer. The map holds that height for the fireball's
 * foot and for its top: a point between the two sees part of it, and one look-up tells how much.
 */
final class GpuBlastShadows {
    /** Directions round a fireball, as in lava-lighting.glsl. The distances grow so that a map's cells stay square. */
    static final int DIRECTIONS = 512;
    private static final float TURN = MathUtils.PI2 / DIRECTIONS;
    /** The cells of the board's heights, and of a map beside its fireball. */
    private static final float CELL_METRES = 2.5f;
    /** Places looked at from one distance of a map to the next. */
    private static final int FINER = 4;
    /** A map's heights are signed 16-bit numbers of this part of a world unit, as in lava-lighting.glsl. */
    private static final int STEPS = 4;
    /** Lower than all that can cast or receive a shadow: the lowest such number. */
    private static final float NOTHING = (float) Short.MIN_VALUE / STEPS;

    private Board board;
    private final Map<Long, Shade> shades = new HashMap<>();
    private GpuLavaLighting.Source coming;

    /** The heights the next maps are drawn from. A blast under way keeps its map until the new board's is ready. */
    void install(BoardScene scene, Function<Coords, BoardTacticalGeometry.Surface> ground, TerrainSettings settings) {
        if (board == null || board.scene.tiles() != scene.tiles() || !board.settings.equals(settings)) {
            board = new Board(scene, ground, settings);
        }
    }

    /**
     * The fireball of a strike that still waits for the ground it changes to be built, or null. Its map is drawn
     * meanwhile, from the board before it, so that not even its first frame is without shadows.
     */
    void expect(@Nullable GpuLavaLighting.Source coming) { this.coming = coming; }

    /** Maps for the fireballs among this frame's lights and the one that is coming. Returns the words the lights' maps fill. */
    int prepare(List<GpuLavaLighting.Source> lights) {
        for (Shade shade : shades.values()) { shade.used = false; }
        lights.forEach(this::follow);
        if (coming != null) { follow(coming); }
        shades.values().removeIf(shade -> !shade.used);
        // Several fireballs of one place share what stands round it, but each has its own height and so its own map.
        int words = 0;
        for (var light : lights) {
            var shade = of(light);
            if (shade != null) { words += shade.words(); }
        }
        return words;
    }

    private void follow(GpuLavaLighting.Source light) {
        if (!light.fireball() || board == null) { return; }
        var shade = shades.computeIfAbsent(key(light), ignored -> new Shade());
        shade.used = true;
        shade.follow(board, light);
    }

    /** The prepared map of a light, or null while it has none. */
    Shade of(GpuLavaLighting.Source light) {
        var shade = light.fireball() ? shades.get(key(light)) : null;
        return shade == null || shade.map == null ? null : shade;
    }

    private static long key(GpuLavaLighting.Source light) {
        return (long) Float.floatToIntBits(light.position().x) << 32 | Integer.toUnsignedLong(Float.floatToIntBits(light.position().y));
    }

    /** What stands round one place, for every fireball there. */
    static final class Shade {
        /** The highest between a distance and the one before it, and how far before the distance that ends. */
        private record Survey(float[] distances, short[] tops, short[] ends, float ground, float spread) { }

        private Board board;
        private float reach;
        private CompletableFuture<Survey> loading;
        private Survey map;
        private boolean used;
        private final float[] rise = new float[DIRECTIONS], headRise = new float[DIRECTIONS];

        private void follow(Board next, GpuLavaLighting.Source light) {
            if (board != next || reach < light.reach()) {
                board = next;
                float x = light.position().x, y = light.position().y, far = reach = light.reach(), radius = light.radius();
                loading = CompletableFuture.supplyAsync(() -> next.settings.call(() -> survey(next, x, y, radius, far)));
            }
            if (loading != null && loading.isDone()) {
                map = loading.join();
                loading = null;
            }
        }

        int distances() { return map.distances.length; }
        int words() { return map.tops.length; }
        /** The height the map's own are measured from. */
        float ground() { return map.ground; }
        /** The distance n cells out is spread * (e^(n * TURN) - 1). */
        float spread() { return map.spread; }

        private static Survey survey(Board board, float x, float y, float radius, float reach) {
            float cell = BoardRelief.metres(CELL_METRES), spread = cell / TURN;
            var distances = new float[2 + (int) Math.ceil(Math.log(1 + Math.min(reach, board.farthest(x, y)) / spread) / TURN)];
            for (int i = 0; i < distances.length; i++) { distances[i] = spread * (float) Math.expm1(i * TURN); }
            var tile = BoardGeometry.tile(board.scene, x, y);
            float ground = tile == null ? 0 : BoardGeometry.surfaceZ(tile);
            short[] tops = new short[DIRECTIONS * distances.length], ends = tops.clone();
            board.load(x, y, distances[distances.length - 1] + cell);
            // A fireball stands over its own ground, and a building within it is gone.
            float clear = BoardGeometry.width() / 2;
            IntStream.range(0, DIRECTIONS).parallel().forEach(d -> board.settings.run(() -> {
                float cos = (float) Math.cos(d * TURN), sin = (float) Math.sin(d * TURN), from = clear;
                for (int i = 0; i < distances.length; i++) {
                    float top = NOTHING, last = distances[i];
                    // Finer than a cell, or a shadow would begin in the steps of these distances behind a slanted wall.
                    for (int n = 1; n <= FINER && distances[i] > from; n++) {
                        float r = from + (distances[i] - from) * n / FINER, height = board.height(x + cos * r, y + sin * r, r > radius) - ground;
                        if (height >= top) {
                            top = height;
                            last = r;
                        }
                    }
                    tops[i * DIRECTIONS + d] = (short) Math.clamp(Math.round(STEPS * top), Short.MIN_VALUE, Short.MAX_VALUE);
                    ends[i * DIRECTIONS + d] = (short) (STEPS * (distances[i] - last));
                    from = Math.max(from, distances[i]);
                }
            }));
            return new Survey(distances, tops, ends, ground, spread);
        }

        /**
         * Two heights per cell: how high the shadow reaches of what stands nearer, for the fireball's foot and for its
         * top. A cell never counts its own top, so a wall does not shade its own lit face.
         */
        void write(Vector3 centre, float radius, int[] data, int at) {
            // The light of its lowest quarter only grazes the ground, so what hides no more than that takes nothing away.
            float foot = Math.max(0, centre.z - radius / 2 - map.ground), head = centre.z + radius - map.ground;
            Arrays.fill(rise, NOTHING);
            Arrays.fill(headRise, NOTHING);
            for (int i = 0, row = 0; i < map.distances.length; i++, row += DIRECTIONS) {
                float distance = map.distances[i];
                // Plain loops over all directions, each of which the compiler turns into vector instructions.
                for (int d = 0; d < DIRECTIONS; d++) {
                    data[at + row + d] = steps(foot + rise[d] * distance) & 0xffff | steps(head + headRise[d] * distance) << 16;
                }
                raise(rise, row, foot, distance);
                raise(headRise, row, head, distance);
            }
        }

        private static int steps(float height) {
            return Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, (int) (STEPS * height)));
        }

        /** The steepest way up from {@code height} to anything as far out as this row. */
        private void raise(float[] rise, int row, float height, float distance) {
            short[] tops = map.tops, ends = map.ends;
            for (int d = 0; d < DIRECTIONS; d++) {
                rise[d] = Math.max(rise[d], (tops[row + d] - STEPS * height) / Math.max(1, STEPS * distance - ends[row + d]));
            }
        }
    }

    /**
     * The heights of one board: the ground as it is drawn, and the structures on it. They are read in square tiles, each
     * once and only where a fireball's light reaches, and shared by all blasts whose light overlaps.
     */
    private static final class Board {
        private static final int TILE = 64;
        /** The ground alone, and with what is built on it. */
        private record Heights(float[] ground, float[] built) { }
        final BoardScene scene;
        final TerrainSettings settings;
        private final Function<Coords, BoardTacticalGeometry.Surface> ground;
        private final float cell, right, bottom;
        private final int across;
        private final Heights[] tiles;

        Board(BoardScene scene, Function<Coords, BoardTacticalGeometry.Surface> ground, TerrainSettings settings) {
            this.scene = scene;
            this.ground = ground;
            this.settings = settings;
            cell = BoardRelief.metres(CELL_METRES);
            right = (.75f * scene.width() + .25f) * BoardGeometry.width();
            bottom = -(scene.height() + .5f) * BoardGeometry.height();
            across = 1 + (int) (right / cell) / TILE;
            tiles = new Heights[across * (1 + (int) (-bottom / cell) / TILE)];
        }

        /** From a place to the farthest corner of the board. */
        float farthest(float x, float y) {
            return (float) Math.hypot(Math.max(Math.abs(x), Math.abs(right - x)), Math.max(Math.abs(y), Math.abs(y - bottom)));
        }

        /** Reads what lies within a distance of a place. A blast that goes off at the same time waits, and finds it read. */
        synchronized void load(float x, float y, float reach) {
            float span = TILE * cell;
            int first = (int) (Math.max(0, x - reach) / span), last = (int) (Math.min(right, x + reach) / span);
            int lowest = (int) (Math.max(0, y - reach - bottom) / span), highest = (int) ((Math.min(0, y + reach) - bottom) / span);
            IntStream.range(0, tiles.length).parallel().filter(n -> tiles[n] == null && n % across >= first && n % across <= last
                        && n / across >= lowest && n / across <= highest)
                  .forEach(n -> settings.run(() -> tiles[n] = read(n % across * span, bottom + n / across * span)));
        }

        /** Between four cells the ground is a slope, but a wall runs along a line: a slanted one would cast the steps of its cells. */
        float height(float x, float y, boolean built) {
            float across = x / cell - .5f, up = (y - bottom) / cell - .5f;
            int column = (int) Math.floor(across), row = (int) Math.floor(up);
            float a = at(column, row, built), b = at(column + 1, row, built), c = at(column, row + 1, built), d = at(column + 1, row + 1, built);
            float low = Math.min(Math.min(a, b), Math.min(c, d)), high = Math.max(Math.max(a, b), Math.max(c, d));
            across -= column;
            float mean = MathUtils.lerp(MathUtils.lerp(a, b, across), MathUtils.lerp(c, d, across), up - row);
            return high - low < cell ? mean : mean < (low + high) / 2 ? low : high;
        }

        private float at(int column, int row, boolean built) {
            if (column < 0 || row < 0 || column * cell >= right || bottom + row * cell >= 0) { return NOTHING; }
            var heights = tiles[row / TILE * across + column / TILE];
            return (built ? heights.built : heights.ground)[row % TILE * TILE + column % TILE];
        }

        private Heights read(float left, float low) {
            float span = TILE * cell;
            float tolerance = .001f * BoardGeometry.hexScale();
            var heights = new float[TILE * TILE];
            Arrays.fill(heights, Float.NEGATIVE_INFINITY);
            // A hex's ground and structures stay within a hex of its middle.
            var near = scene.tiles().stream().filter(tile -> {
                float x = BoardGeometry.centerX(tile.coords()) - left, y = BoardGeometry.centerY(tile.coords()) - low;
                return Math.min(x, y) > -BoardGeometry.width() && Math.max(x, y) < span + BoardGeometry.width();
            }).toList();
            for (var tile : near) {
                var surface = ground.apply(tile.coords());
                if (surface == null) { continue; }
                BoardTacticalGeometry.Faces.visit(surface.faces(), face -> {
                    if (!BoardSurface.GROUND.contains(face.finish())) { return; }
                    Vector3 a = face.a(), b = face.b(), c = face.c();
                    int first = Math.max(0, (int) Math.ceil((Math.min(a.x, Math.min(b.x, c.x)) - left) / cell - .5f));
                    int last = Math.min(TILE - 1, (int) Math.floor((Math.max(a.x, Math.max(b.x, c.x)) - left) / cell - .5f));
                    int lowest = Math.max(0, (int) Math.ceil((Math.min(a.y, Math.min(b.y, c.y)) - low) / cell - .5f));
                    int highest = Math.min(TILE - 1, (int) Math.floor((Math.max(a.y, Math.max(b.y, c.y)) - low) / cell - .5f));
                    for (int row = lowest; row <= highest; row++) {
                        for (int column = first; column <= last; column++) {
                            int at = row * TILE + column;
                            heights[at] = Math.max(heights[at], face.height(left + (column + .5f) * cell, low + (row + .5f) * cell, tolerance));
                        }
                    }
                });
            }
            for (int i = 0; i < heights.length; i++) {
                if (Float.isFinite(heights[i])) { continue; }
                var tile = BoardGeometry.tile(scene, left + (i % TILE + .5f) * cell, low + (i / TILE + .5f) * cell);
                heights[i] = tile == null ? NOTHING : BoardGeometry.groundZ(tile);
            }
            float[] built = heights.clone(), tops = heights.clone();
            for (var tile : near) {
                if (tile.cover().structure() == 0) { continue; }
                for (var body : BoardObstacles.structures(scene, tile)) {
                    var roof = BoardSkyVisibility.project(body, left, low, cell, TILE, TILE);
                    if (roof != null) { roof.add(TILE, tops, built); }
                }
            }
            return new Heights(heights, built);
        }
    }
}
