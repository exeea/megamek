/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import org.megamek.render.math.MathUtils;

/**
 * How a token acts out a conversion, on {@link UnitConversion}'s clock. A LAM hops high into a backflip and lands with a
 * bounce; a QuadVee rolls over low and lands with a thud that shakes it. Either is upside down as its form changes, so
 * its plain underside hides the change of artwork. At both ends of the clock the token is at rest.
 *
 * @param flip     degrees it has turned nose over tail
 * @param roll     degrees it has turned over its side
 * @param shudder  degrees it is turned on its base, from the thud
 * @param hop      board levels it is off its support
 * @param squash   the share of its height it has lost, below 0 while it stretches
 */
record MeepleConversion(float flip, float roll, float shudder, float hop, float squash) {
    /** The share of the clock at which it leaves its support. */
    static final float LAUNCH = .15f;
    /** The share at which it is back down. The form changes halfway between the two, when it is upside down. */
    static final float LAND = 2 * UnitConversion.SWAP - LAUNCH;
    private static final float LAM_HOP = 2.5f;
    private static final float QUAD_VEE_HOP = .8f;

    static MeepleConversion of(UnitConversion conversion) {
        float share = conversion.share();
        float crouch = MathUtils.sin(Math.min(1, share / LAUNCH) * MathUtils.PI);
        float air = Math.clamp((share - LAUNCH) / (LAND - LAUNCH), 0, 1);
        float settle = Math.clamp((share - LAND) / (1 - LAND), 0, 1);
        float turn = 360 * air * air * (3 - 2 * air);
        float arc = MathUtils.sin(air * MathUtils.PI);
        float fade = (1 - settle) * (1 - settle);
        float bounce = MathUtils.sin(settle * MathUtils.PI * 3) * fade;
        if (UnitConversion.quadVee(conversion.event.after())) {
            float shudder = 5 * MathUtils.sin(settle * MathUtils.PI * 7) * fade;
            return new MeepleConversion(0, turn, shudder, QUAD_VEE_HOP * arc, .25f * crouch + .45f * Math.max(0, bounce));
        }
        return new MeepleConversion(turn, 0, 0, LAM_HOP * arc, .3f * crouch + .22f * bounce);
    }

    /**
     * The turn of a token drawn as a flat icon, which has no underside: it goes over like a card, edge-on as its form
     * changes, and never shows its artwork from behind.
     */
    static float card(float degrees) { return degrees < 180 ? degrees / 2 : 180 + degrees / 2; }

    /** How much wider the token is while it is squashed. */
    float spread() { return 1 + .35f * squash; }
}
