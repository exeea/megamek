/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import jakarta.annotation.Nullable;
import org.megamek.render.math.MathUtils;
import org.megamek.render.math.Vector3;

/**
 * Rounded DropShip bodies made from their artwork alone. A spheroid's picture is a side view, so its outline is turned
 * round the upright axis. An Aerodyne's is a top view, so it swells from its edges: deep at the hull, thin at the wings.
 * Both are in artwork pixels in every direction, Y up and standing on Z = 0.
 */
final class MeepleHull {
    /** How a picture becomes a token. {@link #FLAT} is the ordinary cutout. */
    enum Shape { FLAT, SPHEROID, AERODYNE, LANDED_AERODYNE }

    /**
     * @param top       the surface that shows the artwork
     * @param belly     an Aerodyne's lower surface, which shows it darkened; {@code null} for a spheroid
     * @param underside a spheroid's flat, plain base; {@code null} for an Aerodyne
     * @param gear      a landed Aerodyne's legs; {@code null} for the others
     */
    record Body(GpuStandee.Part top, @Nullable GpuStandee.Part belly, @Nullable GpuStandee.Part underside,
          @Nullable GpuStandee.Part gear) { }

    /** Leaves out the soft shadows and engine glow around the art. */
    private static final int SOLID_ALPHA = 200;
    private static final int GLOW_BLUE = 90;
    private static final int GLOW_EXCESS = 50;

    private static final int SIDES = 48;
    private static final int MAX_RINGS = 64;
    /** A row needs more solid pixels than this to be hull and not an antenna. */
    private static final int THIN_ROW = 3;
    /** Fins and pods shorter than twice this share of the height would become discs round the whole ship. */
    private static final float SMOOTHED_ROWS = .11f;
    /** How deep inside its outline the art is read, as a share of the height: the outline itself is drawn dark. */
    private static final float ART_INSET = .05f;
    /** A side view with more open space than this between its parts, as between an Octopus's arms, is no round ship. */
    private static final float MIN_FILL = .87f;

    private static final float MAX_CELLS = 72;
    /** The level of the blurred outline's edge. Slightly under half keeps gun barrels one pixel wide. */
    private static final float EDGE = .45f;
    private static final int SOLVER_STEPS = 200;
    private static final float SOLVER_RELAXATION = 1.9f;
    /** The proportions below are for art this many pixels long. */
    private static final float REFERENCE_LENGTH = 78;
    private static final float FULLNESS = .85f;
    private static final float MAX_SWELL = 17;
    private static final float BELLY = .45f;
    private static final float GEAR_LENGTH = 8;
    private static final float GEAR_HALF_WIDTH = 2.2f;

    private MeepleHull() { }

    /** The rounded body of {@code artwork}; {@code null} when nothing in it is solid. */
    static @Nullable Body build(BoardScene.Pixels artwork, Shape shape) {
        var pixels = artwork.mould();
        return switch (shape) {
            case FLAT -> null;
            case SPHEROID -> spheroid(pixels);
            case AERODYNE -> new Swell(pixels).body(false);
            case LANDED_AERODYNE -> new Swell(pixels).body(true);
        };
    }

    private static boolean solid(BoardScene.Pixels pixels, int x, int y) {
        if (x < 0 || y < 0 || x >= pixels.width() || y >= pixels.height()) { return false; }
        int rgba = pixels.rgba(y * pixels.width() + x);
        int red = rgba >>> 24;
        int blue = (rgba >>> 8) & 255;
        boolean glow = (blue > red + GLOW_EXCESS) && (blue > GLOW_BLUE);
        return ((rgba & 255) > SOLID_ALPHA) && !glow;
    }

    // Spheroids

    private static @Nullable Body spheroid(BoardScene.Pixels pixels) {
        int width = pixels.width();
        float[] middles = new float[pixels.height()];
        float[] halves = new float[pixels.height()];
        int first = -1;
        int last = -1;
        int found = 0;
        for (int y = 0; y < pixels.height(); y++) {
            int left = width;
            int right = -1;
            int count = 0;
            for (int x = 0; x < width; x++) {
                if (solid(pixels, x, y)) {
                    left = Math.min(left, x);
                    right = x;
                    count++;
                }
            }
            if (count > THIN_ROW) {
                if (first < 0) { first = y; }
                last = y;
                middles[found++] = (left + right + 1) / 2f;
                halves[y] = (right + 1 - left) / 2f;
            } else if (first >= 0) {
                halves[y] = halves[y - 1];
            }
        }
        if (last <= first) { return null; }
        Arrays.sort(middles, 0, found);
        float axis = middles[found / 2];
        float[] radii = smooth(Arrays.copyOfRange(halves, first, last + 1));
        int rows = radii.length;
        int rings = Math.min(rows, MAX_RINGS);

        var hull = new GpuStandee.Writer();
        var base = new GpuStandee.Writer();
        for (int ring = 0; ring < rings; ring++) {
            float row = ring * (rows - 1f) / (rings - 1);
            float radius = sample(radii, row);
            float slope = (sample(radii, row + 2) - sample(radii, row - 2)) / 4;
            // Step inward from the outline, across it: near the top it runs almost level and a step sideways stays on it.
            float inset = rows * ART_INSET / (float) Math.hypot(1, slope);
            float reach = Math.max(0, radius - inset);
            // The end rings lie on the ends of the hull, so its height is exactly the outline's.
            float z = rows * (1 - (float) ring / (rings - 1));
            for (int side = 0; side < SIDES; side++) {
                float angle = side * MathUtils.PI2 / SIDES;
                var normal = new Vector3(MathUtils.cos(angle), MathUtils.sin(angle), slope).nor();
                float v = artRow(row + Math.abs(across(side)) * inset * slope, first, rows) / pixels.height();
                hull.vertex(MathUtils.cos(angle) * radius, MathUtils.sin(angle) * radius, z,
                      normal.x, normal.y, normal.z, (axis + across(side) * reach) / width, v);
            }
        }
        for (int ring = 0; ring + 1 < rings; ring++) {
            for (int side = 0; side < SIDES; side++) {
                int next = (side + 1) % SIDES;
                int upper = ring * SIDES;
                int lower = upper + SIDES;
                hull.quad(lower + side, lower + next, upper + next, upper + side);
            }
        }
        cap(hull, radii[0], rows, 1, axis / width, Math.max(0, radii[0] - rows * ART_INSET) / width,
              artRow(0, first, rows) / pixels.height());
        cap(base, radii[rows - 1], 0, -1, 0, 0, 0);
        return new Body(hull.part(), null, base.part(), null);
    }

    /** The picture row that row {@code row} of the hull shows: never the outline along the top and bottom. */
    private static float artRow(float row, int first, int rows) {
        return first + Math.clamp(row, rows * ART_INSET, rows * (1 - ART_INSET));
    }

    /** Whether a side view is solid enough to be turned into a round ship. */
    static boolean round(BoardScene.Pixels pixels) {
        int filled = 0;
        int spanned = 0;
        for (int y = 0; y < pixels.height(); y++) {
            int left = -1;
            int right = -1;
            int count = 0;
            for (int x = 0; x < pixels.width(); x++) {
                if (solid(pixels, x, y)) {
                    if (left < 0) { left = x; }
                    right = x;
                    count++;
                }
            }
            if (count > THIN_ROW) {
                filled += count;
                spanned += right + 1 - left;
            }
        }
        return filled > spanned * MIN_FILL;
    }

    /** Where on the art a side lies, -1 to 1. The art covers the south half; its mirror image covers the north without a seam. */
    private static float across(int side) {
        float turn = side * 4f / SIDES;
        return turn <= 2 ? 1 - turn : turn - 3;
    }

    private static void cap(GpuStandee.Writer writer, float radius, float z, int up, float u, float reach, float v) {
        int center = writer.vertex(0, 0, z, 0, 0, up, u, v);
        for (int side = 0; side < SIDES; side++) {
            float angle = side * MathUtils.PI2 / SIDES;
            writer.vertex(MathUtils.cos(angle) * radius, MathUtils.sin(angle) * radius, z, 0, 0, up, u + across(side) * reach, v);
        }
        for (int side = 0; side < SIDES; side++) {
            int here = center + 1 + side;
            int next = center + 1 + (side + 1) % SIDES;
            if (up > 0) { writer.triangle(center, here, next); } else { writer.triangle(center, next, here); }
        }
    }

    /** The outline without short protrusions, its remaining steps evened out. */
    private static float[] smooth(float[] radii) {
        int reach = Math.max(1, (int) (radii.length * SMOOTHED_ROWS));
        float[] opened = extreme(extreme(radii, reach, false), reach, true);
        float[] result = new float[radii.length];
        for (int i = 0; i < result.length; i++) {
            result[i] = (sample(opened, i - 1) + 2 * opened[i] + sample(opened, i + 1)) / 4;
        }
        return result;
    }

    private static float[] extreme(float[] values, int reach, boolean largest) {
        float[] result = new float[values.length];
        for (int i = 0; i < values.length; i++) {
            float value = values[i];
            for (int j = Math.max(0, i - reach); j <= Math.min(values.length - 1, i + reach); j++) {
                value = largest ? Math.max(value, values[j]) : Math.min(value, values[j]);
            }
            result[i] = value;
        }
        return result;
    }

    private static float sample(float[] values, float at) {
        float place = Math.clamp(at, 0, values.length - 1);
        int below = (int) place;
        int above = Math.min(values.length - 1, below + 1);
        return values[below] + (values[above] - values[below]) * (place - below);
    }

    // Aerodynes

    /**
     * The outline on a grid no finer than the art, and how far the hull rises there. The height solves the shape of a
     * film blown up inside the outline, so it follows the distance to every edge without ridges.
     */
    private static final class Swell {
        private final BoardScene.Pixels pixels;
        private final float cell;
        private final int columns;
        private final int rows;
        private final float[] cover;
        private final float[] heights;
        private float left = Float.POSITIVE_INFINITY;
        private float right;
        private float top = Float.POSITIVE_INFINITY;
        private float bottom;
        private float proportion;
        private float peak;

        Swell(BoardScene.Pixels pixels) {
            this.pixels = pixels;
            cell = Math.max(1, Math.max(pixels.width(), pixels.height()) / MAX_CELLS);
            // An empty border closes the outline of art that touches its picture's edge.
            columns = (int) Math.ceil(pixels.width() / cell) + 3;
            rows = (int) Math.ceil(pixels.height() / cell) + 3;
            cover = new float[columns * rows];
            heights = new float[columns * rows];
            outline();
            if (right > 0) { inflate(); }
        }

        private float x(float column) { return (column - 1) * cell; }
        private float y(float row) { return (row - 1) * cell; }

        private void outline() {
            float[] solid = new float[pixels.width() * pixels.height()];
            for (int y = 0; y < pixels.height(); y++) {
                for (int x = 0; x < pixels.width(); x++) {
                    if (solid(pixels, x, y)) { solid[y * pixels.width() + x] = 1; }
                }
            }
            for (int row = 1; row < rows - 1; row++) {
                for (int column = 1; column < columns - 1; column++) {
                    int at = row * columns + column;
                    cover[at] = blurred(solid, x(column), y(row)) - EDGE;
                    if (cover[at] > 0) {
                        left = Math.min(left, x(column));
                        right = Math.max(right, x(column));
                        top = Math.min(top, y(row));
                        bottom = Math.max(bottom, y(row));
                    }
                }
            }
            for (int at = 0; at < cover.length; at++) {
                boolean border = at < columns || at >= columns * (rows - 1) || at % columns == 0 || at % columns == columns - 1;
                if (border) { cover[at] = -EDGE; }
            }
        }

        /** The share of solid pixels around a point, the nearest weighing most. */
        private float blurred(float[] solid, float centerX, float centerY) {
            float reach = cell + .5f;
            float sum = 0;
            float weights = 0;
            for (int y = (int) Math.floor(centerY - reach); y <= centerY + reach; y++) {
                float vertical = Math.max(0, reach - Math.abs(y + .5f - centerY));
                for (int x = (int) Math.floor(centerX - reach); x <= centerX + reach; x++) {
                    float weight = vertical * Math.max(0, reach - Math.abs(x + .5f - centerX));
                    weights += weight;
                    if (x >= 0 && y >= 0 && x < pixels.width() && y < pixels.height()) {
                        sum += weight * solid[y * pixels.width() + x];
                    }
                }
            }
            return sum / weights;
        }

        private void inflate() {
            float push = 2 * cell * cell;
            for (int step = 0; step < SOLVER_STEPS; step++) {
                for (int at = columns; at < heights.length - columns; at++) {
                    if (cover[at] > 0) {
                        float level = (heights[at - 1] + heights[at + 1] + heights[at - columns] + heights[at + columns] + push) / 4;
                        heights[at] += SOLVER_RELAXATION * (level - heights[at]);
                    }
                }
            }
            proportion = Math.max(right - left, bottom - top) / REFERENCE_LENGTH;
            float limit = MAX_SWELL * proportion;
            for (int at = 0; at < heights.length; at++) {
                heights[at] = limit * (float) Math.tanh(Math.sqrt(Math.max(0, heights[at])) * FULLNESS / limit);
                peak = Math.max(peak, heights[at]);
            }
        }

        @Nullable Body body(boolean landed) {
            if (peak == 0) { return null; }
            float waterline = peak * BELLY + (landed ? GEAR_LENGTH * proportion : 0);
            return new Body(surface(waterline, 1), surface(waterline, -BELLY), null, landed ? gear(waterline) : null);
        }

        /** One side of the hull: {@code rise} is its height above the waterline as a share of the swell, negative below. */
        private GpuStandee.Part surface(float waterline, float rise) {
            var positions = new ArrayList<Vector3>();
            var triangles = new ArrayList<int[]>();
            int[] nodes = new int[cover.length];
            int[] acrossEdges = new int[cover.length];
            int[] downEdges = new int[cover.length];
            Arrays.fill(nodes, -1);
            Arrays.fill(acrossEdges, -1);
            Arrays.fill(downEdges, -1);
            for (int row = 0; row + 1 < rows; row++) {
                for (int column = 0; column + 1 < columns; column++) {
                    int at = row * columns + column;
                    int[] corners = { at, at + 1, at + columns + 1, at + columns };
                    int[] ring = new int[8];
                    int count = 0;
                    for (int corner = 0; corner < 4; corner++) {
                        int here = corners[corner];
                        int next = corners[(corner + 1) % 4];
                        if (cover[here] > 0) {
                            if (nodes[here] < 0) {
                                nodes[here] = positions.size();
                                positions.add(new Vector3(x(here % columns), y(here / columns), waterline + rise * heights[here]));
                            }
                            ring[count++] = nodes[here];
                        }
                        if ((cover[here] > 0) != (cover[next] > 0)) {
                            int low = Math.min(here, next);
                            int high = Math.max(here, next);
                            int[] edges = high - low == 1 ? acrossEdges : downEdges;
                            if (edges[low] < 0) {
                                float along = cover[low] / (cover[low] - cover[high]);
                                edges[low] = positions.size();
                                positions.add(new Vector3(MathUtils.lerp(x(low % columns), x(high % columns), along),
                                      MathUtils.lerp(y(low / columns), y(high / columns), along), waterline));
                            }
                            ring[count++] = edges[low];
                        }
                    }
                    for (int i = 1; i + 1 < count; i++) {
                        // The ring runs clockwise as seen from above once image Y is turned up.
                        triangles.add(rise > 0 ? new int[] { ring[0], ring[i + 1], ring[i] }
                              : new int[] { ring[0], ring[i], ring[i + 1] });
                    }
                }
            }
            return part(positions, triangles);
        }

        private GpuStandee.Part part(List<Vector3> positions, List<int[]> triangles) {
            var normals = new ArrayList<Vector3>();
            for (var position : positions) {
                position.set(position.x - pixels.width() / 2f, pixels.height() / 2f - position.y, position.z);
                normals.add(new Vector3());
            }
            for (int[] triangle : triangles) {
                var a = positions.get(triangle[0]);
                var face = positions.get(triangle[1]).cpy().sub(a).crs(positions.get(triangle[2]).cpy().sub(a));
                for (int vertex : triangle) { normals.get(vertex).add(face); }
            }
            var writer = new GpuStandee.Writer();
            for (int i = 0; i < positions.size(); i++) {
                var position = positions.get(i);
                var normal = normals.get(i).nor();
                writer.vertex(position.x, position.y, position.z, normal.x, normal.y, normal.z,
                      position.x / pixels.width() + .5f, .5f - position.y / pixels.height());
            }
            for (int[] triangle : triangles) { writer.triangle(triangle[0], triangle[1], triangle[2]); }
            return writer.part();
        }

        /** A nose leg and two main legs, each reaching from the ground into the hull above it. */
        private @Nullable GpuStandee.Part gear(float waterline) {
            var writer = new GpuStandee.Writer();
            float middle = (left + right) / 2;
            float length = bottom - top;
            leg(writer, waterline, middle, top + length * .25f);
            float main = top + length * .7f;
            float span = 0;
            // The legs stand under the thick of the hull, whatever the wings do.
            while (span < (right - left) / 2 && swell(middle + span, main) > peak * .6f) { span += cell; }
            leg(writer, waterline, middle - span * .8f, main);
            leg(writer, waterline, middle + span * .8f, main);
            var part = writer.part();
            return part.indices().length == 0 ? null : part;
        }

        private float swell(float x, float y) {
            int column = Math.clamp(Math.round(x / cell) + 1, 0, columns - 1);
            int row = Math.clamp(Math.round(y / cell) + 1, 0, rows - 1);
            return heights[row * columns + column];
        }

        private void leg(GpuStandee.Writer writer, float waterline, float x, float y) {
            float reach = swell(x, y);
            if (reach < peak * .3f) { return; }
            float half = GEAR_HALF_WIDTH * proportion;
            float centerX = x - pixels.width() / 2f;
            float centerY = pixels.height() / 2f - y;
            float head = waterline;
            for (int side = 0; side < 4; side++) {
                var out = new Vector3(side == 0 ? 1 : side == 2 ? -1 : 0, side == 1 ? 1 : side == 3 ? -1 : 0, 0);
                var along = new Vector3(-out.y, out.x, 0);
                int[] corners = new int[4];
                for (int corner = 0; corner < 4; corner++) {
                    float sign = corner == 1 || corner == 2 ? 1 : -1;
                    corners[corner] = writer.vertex(centerX + (out.x + sign * along.x) * half,
                          centerY + (out.y + sign * along.y) * half, corner < 2 ? 0 : head, out.x, out.y, 0, 0, 0);
                }
                writer.quad(corners[0], corners[1], corners[2], corners[3]);
            }
            for (int up = -1; up <= 1; up += 2) {
                float z = up < 0 ? 0 : head;
                int southWest = writer.vertex(centerX - half, centerY - half, z, 0, 0, up, 0, 0);
                int southEast = writer.vertex(centerX + half, centerY - half, z, 0, 0, up, 0, 0);
                int northEast = writer.vertex(centerX + half, centerY + half, z, 0, 0, up, 0, 0);
                int northWest = writer.vertex(centerX - half, centerY + half, z, 0, 0, up, 0, 0);
                if (up > 0) { writer.quad(southWest, southEast, northEast, northWest); }
                else { writer.quad(southWest, northWest, northEast, southEast); }
            }
        }
    }
}
