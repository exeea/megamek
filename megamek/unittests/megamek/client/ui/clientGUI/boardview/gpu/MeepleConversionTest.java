/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;

import megamek.client.ui.tileset.MekTileset;
import megamek.common.Configuration;
import megamek.common.board.Coords;
import megamek.common.units.LandAirMek;
import megamek.common.units.Mek;
import megamek.common.units.QuadVee;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.megamek.render.math.Vector3;

/** How a token acts out a conversion: a LAM's backflip and a QuadVee's heavy roll. */
class MeepleConversionTest {
    private static final Coords HEX = new Coords(4, 4);
    private static final int FRAMES = 200;

    private final GpuUnitModel token = GpuUnitModel.meeple(new BoardScene.Pixels(
          new BufferedImage(48, 40, BufferedImage.TYPE_INT_RGB)));
    private final GpuUnitInstance instance = new GpuUnitInstance(token);
    private final Vector3 ground = BoardGeometry.center(HEX, 0);

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void aTokenGoesOverOnceAboveItsHexAndIsUpsideDownAsItsFormChanges(boolean quadVee) throws Exception {
        UnitConversion conversion = conversion(quadVee, 0);
        place(conversion.event.before(), null);
        float[] start = instance.transform.val.clone();
        place(conversion.event.after(), null);
        float[] end = instance.transform.val.clone();

        BoardScene.Unit last = conversion.event.before();
        float lastUp = 1;
        for (int frame = 0; frame <= FRAMES; frame++) {
            conversion.seconds = UnitConversion.DURATION_SECONDS * frame / FRAMES;
            place(conversion.displayed(), conversion);
            float up = new Vector3(Vector3.Z).rot(instance.transform).nor().z;
            if (frame == 0) { assertArrayEquals(start, instance.transform.val, .001f, "It starts at rest"); }
            if (conversion.displayed() != last) {
                assertTrue(up < -.98f && lastUp < -.98f, "Its underside hides the change: " + lastUp + ", " + up);
            }
            assertTrue(instance.world().min.z >= ground.z + .499f, "It never sinks into its hex, frame " + frame);
            var middle = new Vector3(0, 0, MeepleVisual.HEIGHT / 2).mul(instance.transform);
            assertEquals(ground.x, middle.x, .01f, "It stays over its hex, frame " + frame);
            assertEquals(ground.y, middle.y, .01f, "It stays over its hex, frame " + frame);
            last = conversion.displayed();
            lastUp = up;
        }
        assertSame(conversion.event.after(), last);
        assertArrayEquals(end, instance.transform.val, .001f, "It ends at rest");
    }

    @Test
    void aLamFlipsHighAndAQuadVeeRollsLow() throws Exception {
        UnitConversion lam = conversion(false, 0);
        UnitConversion quadVee = conversion(true, 0);
        lam.seconds = quadVee.seconds = UnitConversion.SWAP * UnitConversion.DURATION_SECONDS;
        MeepleConversion flip = MeepleConversion.of(lam);
        MeepleConversion roll = MeepleConversion.of(quadVee);
        assertEquals(180, flip.flip(), .01f);
        assertEquals(0, flip.roll(), 0);
        assertEquals(180, roll.roll(), .01f);
        assertEquals(0, roll.flip(), 0);
        assertTrue(flip.hop() > 2 * roll.hop());
    }

    @Test
    void aFormThatStandsHigherIsReachedWithoutAJump() throws Exception {
        UnitConversion conversion = conversion(false, 3);
        float last = Float.NaN;
        for (int frame = 0; frame <= FRAMES; frame++) {
            conversion.seconds = UnitConversion.DURATION_SECONDS * frame / FRAMES;
            place(conversion.displayed(), conversion);
            float height = new Vector3(0, 0, MeepleVisual.HEIGHT / 2).mul(instance.transform).z;
            if (frame > 0) { assertEquals(last, height, BoardGeometry.level() * .35f, "frame " + frame); }
            last = height;
        }
    }

    /** The tactical view draws only the artwork, from both sides. */
    @Test
    void aFlatIconTurnsOverLikeACardAndNeverShowsItsBack() throws Exception {
        for (var part : instance.joint(MeepleVisual.ROOT).parts) {
            part.enabled(MeepleVisual.ARTWORK.equals(part.material()));
        }
        for (boolean quadVee : new boolean[] { true, false }) {
            UnitConversion conversion = conversion(quadVee, 0);
            for (int frame = 0; frame <= FRAMES; frame++) {
                conversion.seconds = UnitConversion.DURATION_SECONDS * frame / FRAMES;
                place(conversion.displayed(), conversion);
                assertTrue(new Vector3(Vector3.Z).rot(instance.transform).z >= -.001f, "frame " + frame);
            }
        }
    }

    private void place(BoardScene.Unit unit, UnitConversion conversion) {
        // The playback stands a unit without a movement at its own location.
        var at = BoardGeometry.center(HEX, unit.location().elevation());
        MeepleAnimator.place(token, instance, unit, UnitMotion.Sample.STILL, Vector3.Y, at, 60, conversion, false);
    }

    /** From the unit's Mek form on the ground to its other one, {@code rise} levels higher. */
    private static UnitConversion conversion(boolean quadVee, int rise) throws Exception {
        var tileset = new MekTileset(Configuration.unitImagesDir());
        tileset.loadFromFile("mekset.txt");
        Mek mek = quadVee ? new QuadVee() : new LandAirMek(Mek.GYRO_STANDARD, Mek.COCKPIT_STANDARD, LandAirMek.LAM_STANDARD);
        mek.setId(61);
        for (int location = 0; location < mek.locations(); location++) { mek.initializeInternal(10, location); }
        var before = unit(mek, tileset, 0);
        mek.setConversionMode(quadVee ? QuadVee.CONV_MODE_VEHICLE : LandAirMek.CONV_MODE_AIR_MEK);
        return new UnitConversion(new BoardScene.Conversion(0, before, unit(mek, tileset, rise)));
    }

    private static BoardScene.Unit unit(Mek mek, MekTileset tileset, int elevation) {
        return new BoardScene.Unit(mek.getId(), -1, "Converting", new BoardScene.Waypoint(HEX, elevation, 1), null, false,
              null, mek.height() + 1, false, UnitModelSelection.capture(mek, -1, false, tileset), 0);
    }
}
