/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import megamek.common.board.Coords;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.megamek.render.FloatArray;
import org.megamek.render.IntArray;
import org.megamek.render.math.BoundingBox;
import org.megamek.render.math.Vector3;

class MeepleHullTest {
    private static final int BLUE_GLOW = 0xFF2040FF;

    /** An egg 40 wide and 60 tall, seen from the side, with an antenna, a stubby fin and engine glow. */
    private static BoardScene.Pixels egg() {
        var image = new BufferedImage(84, 72, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        graphics.setColor(Color.GRAY);
        graphics.fillOval(22, 5, 40, 60);
        graphics.fillRect(62, 34, 12, 3);
        graphics.fillRect(41, 0, 2, 6);
        graphics.setColor(new Color(BLUE_GLOW));
        graphics.fillRect(30, 65, 24, 7);
        graphics.dispose();
        return new BoardScene.Pixels(image);
    }

    /** A fuselage 16 wide with wings 6 deep, nose up, {@code scale} times the size of a one-hex picture. */
    private static BoardScene.Pixels plane(int scale) {
        var image = new BufferedImage(84 * scale, 72 * scale, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        graphics.setColor(Color.GRAY);
        graphics.fillRect(34 * scale, 4 * scale, 16 * scale, 64 * scale);
        graphics.fillRect(8 * scale, 36 * scale, 68 * scale, 6 * scale);
        graphics.dispose();
        return new BoardScene.Pixels(image);
    }

    private static BoardScene.Pixels shaped(MeepleHull.Shape shape) {
        var art = shape == MeepleHull.Shape.SPHEROID ? egg() : plane(1);
        return art.shaped(shape, art, art);
    }

    @ParameterizedTest
    @EnumSource(value = MeepleHull.Shape.class, names = "FLAT", mode = EnumSource.Mode.EXCLUDE)
    void everyHullIsClosedAndFacesOutward(MeepleHull.Shape shape) {
        var root = MeepleVisual.build(shaped(shape)).joint(MeepleVisual.ROOT);
        assertTrue(MeepleVisual.rounded(root));
        Map<String, Integer> edges = new HashMap<>();
        double volume = 0;
        for (var part : root.parts) {
            var mesh = part.geometry();
            var vertices = mesh.vertices();
            for (int i = 0; i < part.count(); i += 3) {
                var points = new ArrayList<Vector3>();
                var normal = new Vector3();
                for (int corner = 0; corner < 3; corner++) {
                    int at = mesh.offset(part.first() + i + corner);
                    points.add(new Vector3(vertices[at], vertices[at + 1], vertices[at + 2]));
                    normal.add(vertices[at + 3], vertices[at + 4], vertices[at + 5]);
                }
                var a = points.get(0);
                var face = points.get(1).cpy().sub(a).crs(points.get(2).cpy().sub(a));
                assertTrue(face.dot(normal) >= -.001f, "A triangle faces against its normals");
                volume += a.dot(points.get(1).cpy().crs(points.get(2))) / 6;
                for (int corner = 0; corner < 3; corner++) {
                    String from = key(points.get(corner));
                    String to = key(points.get((corner + 1) % 3));
                    if (!from.equals(to)) {
                        edges.merge(from + ">" + to, 1, Integer::sum);
                        edges.merge(to + ">" + from, -1, Integer::sum);
                    }
                }
            }
        }
        assertTrue(volume > 0);
        assertTrue(edges.values().stream().allMatch(count -> count == 0), "The hull has open edges");
    }

    /** In the air: landing gear runs up inside the hull, where a cut fills both only once, so its ends cannot be measured alone. */
    @ParameterizedTest
    @EnumSource(value = MeepleHull.Shape.class, names = "FLAT", mode = EnumSource.Mode.EXCLUDE)
    void aDestroyedHullBreaksIntoSolidPieces(MeepleHull.Shape shape) {
        var root = MeepleVisual.build(shaped(shape)).joint(MeepleVisual.ROOT);
        MeepleVisual.show(root, false, true);
        root.parts.removeIf(part -> !part.enabled());
        float whole = MeepleShatterTest.volume(MeepleShatterTest.triangles(root), Vector3.Zero);
        var pieces = MeepleShatter.cutter(root, Vector3.Z, 4, 271).get().pieces().children;
        assertTrue(pieces.size() >= 8);
        float total = 0;
        for (var piece : pieces) {
            var triangles = MeepleShatterTest.triangles(piece);
            assertTrue(MeepleShatterTest.opening(triangles) < whole * 1e-4f, piece.id + " has an unsealed cross section");
            total += MeepleShatterTest.volume(triangles, Vector3.Zero);
        }
        assertEquals(whole, total, whole * .01f);
    }

    private static String key(Vector3 point) {
        return Math.round(point.x * 100) + "," + Math.round(point.y * 100) + "," + Math.round(point.z * 100);
    }

    @Test
    void aSpheroidIsAsTallAndAsWideAsItsSideViewWithoutAntennaFinsOrGlow() {
        var bounds = GpuUnitModel.meeple(shaped(MeepleHull.Shape.SPHEROID)).restPose().local();
        assertEquals(0, bounds.min.z, .001f);
        assertEquals(60, bounds.max.z, 3);
        assertEquals(40, bounds.getWidth(), 2, "A fin is not spun into a disc round the ship");
        assertEquals(40, bounds.getHeight(), 2);
    }

    @Test
    void blueCamouflageIsNotTakenForEngineGlow() {
        var plain = egg();
        var painted = new BufferedImage(84, 72, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < 84 * 72; i++) {
            if ((plain.rgba(i) & 255) > 0) { painted.setRGB(i % 84, i / 84, BLUE_GLOW); }
        }
        var art = new BoardScene.Pixels(painted);
        var expected = MeepleHull.build(plain, MeepleHull.Shape.SPHEROID).top().vertices();
        assertArrayEquals(expected, MeepleHull.build(art.shaped(MeepleHull.Shape.SPHEROID, art, plain), MeepleHull.Shape.SPHEROID).top().vertices());
    }

    @Test
    void anAerodyneIsDeepAtTheHullAndThinAtTheWings() {
        var top = MeepleHull.build(plane(1), MeepleHull.Shape.AERODYNE).top();
        float hull = highest(top, 0, 0);
        float wing = highest(top, 28, -3);
        assertTrue(hull > 2 * wing, "Hull " + hull + " wing " + wing);
        assertTrue(wing > 0);
    }

    private static float highest(GpuStandee.Part part, float x, float y) {
        float highest = Float.NEGATIVE_INFINITY;
        float rim = Float.POSITIVE_INFINITY;
        for (int at = 0; at < part.vertices().length; at += GpuStandee.STRIDE) {
            rim = Math.min(rim, part.vertices()[at + 2]);
            if (Math.abs(part.vertices()[at] - x) < 4 && Math.abs(part.vertices()[at + 1] - y) < 4) {
                highest = Math.max(highest, part.vertices()[at + 2]);
            }
        }
        return highest - rim;
    }

    @Test
    void anAerodyneStandsOnItsGear() {
        var hull = MeepleHull.build(plane(1), MeepleHull.Shape.AERODYNE);
        assertEquals(0, lowest(hull.gear()), .001f);
        assertTrue(lowest(hull.belly()) > 4);
    }

    /** A ship that takes off ends its move in the air, but its replay starts on the ground, and the other way round. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void theGearFollowsTheReplayAndNotTheEndOfTheMove(boolean endsAirborne) {
        var image = shaped(MeepleHull.Shape.AERODYNE);
        var model = GpuUnitModel.meeple(image);
        var instance = new GpuUnitInstance(model);
        var root = instance.joint(MeepleVisual.ROOT);
        var gear = MeepleVisual.gear(root);
        assertSame(root.parts.getLast(), gear);
        float[] hullHeight = new float[2];
        for (var state : List.of(BoardScene.AeroState.LANDED, BoardScene.AeroState.AIRBORNE)) {
            var at = new BoardScene.Waypoint(new Coords(5, 5), 0, 0, null, state);
            var unit = new BoardScene.Unit(1, -1, "Plane", at, image, false, null, 1, endsAirborne, null, 0);
            boolean airborne = UnitMotion.Sample.STILL.airborne(unit);
            MeepleVisual.show(root, false, airborne);
            assertEquals(state == BoardScene.AeroState.LANDED, gear.enabled());
            MeepleAnimator.place(model, instance, unit, UnitMotion.Sample.STILL, Vector3.Y, new Vector3(), 0);
            hullHeight[airborne ? 1 : 0] = instance.transform.getTranslation(new Vector3()).z;
        }
        assertEquals(hullHeight[0], hullHeight[1], .001f, "The hull does not drop as the gear retracts");
        MeepleVisual.show(root, true, false);
        assertFalse(gear.enabled(), "The tactical view shows the flat icon alone");
    }

    @Test
    void onlyAnAerodyneHasGearToRetract() {
        for (var shape : MeepleHull.Shape.values()) {
            var root = MeepleVisual.build(shaped(shape)).joint(MeepleVisual.ROOT);
            assertEquals(shape == MeepleHull.Shape.AERODYNE, MeepleVisual.gear(root) != null);
            MeepleVisual.show(root, false, true);
            long hidden = root.parts.stream().filter(part -> !part.enabled()).count();
            assertEquals(shape == MeepleHull.Shape.AERODYNE ? 1 : 0, hidden, "A flat token keeps its painted walls");
        }
    }

    private static float lowest(GpuStandee.Part part) {
        float lowest = Float.POSITIVE_INFINITY;
        for (int at = 2; at < part.vertices().length; at += GpuStandee.STRIDE) { lowest = Math.min(lowest, part.vertices()[at]); }
        return lowest;
    }

    @Test
    void aStitchedPictureKeepsItsProportionsInAMeshOfTheSameSize() {
        var small = MeepleHull.build(plane(1), MeepleHull.Shape.AERODYNE);
        var large = MeepleHull.build(plane(3), MeepleHull.Shape.AERODYNE);
        assertEquals(3 * highest(small.top(), 0, 0), highest(large.top(), 0, 0), 2);
        assertTrue(large.top().vertices().length < 1.5 * small.top().vertices().length);
    }

    @Test
    void aPictureWithNothingSolidFallsBackToTheCutout() {
        var empty = new BoardScene.Pixels(new BufferedImage(84, 72, BufferedImage.TYPE_INT_ARGB));
        for (var shape : MeepleHull.Shape.values()) {
            assertNull(MeepleHull.build(empty, shape));
            assertTrue(MeepleVisual.build(empty.shaped(shape, empty, empty)).joint(MeepleVisual.ROOT).parts.isEmpty());
        }
    }

    @Test
    void aSideViewWithWideGapsIsNotARoundShip() {
        assertTrue(MeepleHull.round(egg()));
        var arms = new BufferedImage(84, 72, BufferedImage.TYPE_INT_ARGB);
        var graphics = arms.createGraphics();
        graphics.setColor(Color.GRAY);
        graphics.fillRect(10, 5, 15, 60);
        graphics.fillRect(60, 5, 15, 60);
        graphics.dispose();
        assertFalse(MeepleHull.round(new BoardScene.Pixels(arms)));
    }

    @Test
    void aHullIsAnotherPictureThanItsIcon() {
        var icon = plane(1);
        var hull = icon.shaped(MeepleHull.Shape.AERODYNE, icon, icon);
        assertNotEquals(icon, hull);
        assertNotEquals(hull, icon.shaped(MeepleHull.Shape.SPHEROID, icon, icon));
        assertNotEquals(hull, icon.shaped(MeepleHull.Shape.AERODYNE, plane(2), icon));
        assertEquals(hull, plane(1).shaped(MeepleHull.Shape.AERODYNE, plane(1), plane(1)));
        assertEquals(hull.hashCode(), plane(1).shaped(MeepleHull.Shape.AERODYNE, plane(1), plane(1)).hashCode());
        assertSame(icon, hull.icon());
        assertSame(icon, icon.icon());
    }

    @Test
    void theArtworkIsMarkedToShowOnEverySideOfAHullOnly() {
        for (var shape : MeepleHull.Shape.values()) {
            var image = shaped(shape);
            var tokens = new VulkanArtwork().tokens(List.of(image));
            var vertices = new FloatArray();
            var token = tokens.contours().getFirst();
            token.append(vertices, new IntArray(), image, tokens.layers(), 2, false);
            int vertex = 0;
            for (var part : token.visual().restPose().joint(MeepleVisual.ROOT).parts) {
                boolean marked = shape != MeepleHull.Shape.FLAT && MeepleVisual.ARTWORK.equals(part.material());
                for (int i = 0; i < part.geometry().count(); i++) {
                    assertEquals(marked ? 2.5f : 2, vertices.get(vertex++ * 16 + 15));
                }
            }
        }
    }

    @Test
    void aGroundedSpheroidStandsRoundOnTheShipInItsStitchedPicture() {
        // The ship in the stitched picture is 160 wide, 10 right of the picture's middle and 6 below it.
        var stitched = new BufferedImage(210, 216, BufferedImage.TYPE_INT_ARGB);
        var graphics = stitched.createGraphics();
        graphics.setColor(Color.GRAY);
        graphics.fillOval(35, 34, 160, 160);
        graphics.dispose();
        var icon = new BoardScene.Pixels(stitched);
        var image = egg().shaped(MeepleHull.Shape.SPHEROID, icon, egg());
        var origin = new Coords(5, 5);
        List<Coords> flower = new ArrayList<>(List.of(origin));
        for (int facing = 0; facing < 6; facing++) { flower.add(origin.translated(facing)); }
        var unit = new BoardScene.Unit(1, -1, "Egg", new BoardScene.Waypoint(origin, 0, 0), image, false, null, 10, false, null, 0, flower);
        float scale = UnitFootprint.imageScale(UnitFootprint.layout(origin, flower, 0), icon);

        var hull = placed(image, unit);
        assertEquals(160 * scale, hull.getWidth(), 4);
        assertEquals(hull.getWidth() * 1.5f, hull.getDepth(), 15, "As tall for its width as in its side view");
        var flat = placed(icon, unit);
        assertEquals(flat.getCenterX(), hull.getCenterX(), 1);
        assertEquals(flat.getCenterY(), hull.getCenterY(), 1);
        assertEquals(flat.min.z, hull.min.z, .01f);
        assertEquals(160 * scale, flat.getWidth(), 3, "The tactical icon keeps its size");
    }

    @Test
    void aFlyingShipKeepsItsProportionsOnItsOneHex() {
        var image = shaped(MeepleHull.Shape.SPHEROID);
        var unit = new BoardScene.Unit(1, -1, "Egg", new BoardScene.Waypoint(new Coords(5, 5), 4, 0), image, false, null, 1, true, null, 0);
        var bounds = placed(image, unit);
        assertEquals(1.5f, bounds.getDepth() / bounds.getWidth(), .1f);
        assertFalse(bounds.getWidth() > BoardGeometry.width());
    }

    private static BoundingBox placed(BoardScene.Pixels picture, BoardScene.Unit unit) {
        var model = GpuUnitModel.meeple(picture);
        var instance = new GpuUnitInstance(model);
        MeepleAnimator.place(model, instance, unit, UnitMotion.Sample.STILL, Vector3.Y, new Vector3(), 0);
        return instance.world();
    }
}
