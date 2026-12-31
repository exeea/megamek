/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import megamek.common.units.UnitLocation;

/** A bounded fold -> form switch -> deploy interval on UnitPlayback's clock. No game conversion rules live here. */
final class UnitConversion {
    static final float DURATION_SECONDS = 1.6f;
    /** The share of the clock at which the old form gives way to the new one. */
    static final float SWAP = .45f;
    final BoardScene.Conversion event;
    float seconds;

    UnitConversion(BoardScene.Conversion event) { this.event = event; }

    static UnitLocation.Form form(BoardScene.Unit unit) {
        return unit == null || unit.sensorContact() || unit.model() == null || unit.model().state() == null
              ? null : unit.model().state().pose().form();
    }

    static boolean changes(BoardScene.Unit before, BoardScene.Unit after) {
        var from = form(before);
        var to = form(after);
        return from != null && to != null && from.mode() != to.mode();
    }

    BoardScene.Unit displayed() {
        return share() < SWAP ? event.before() : event.after();
    }

    /** How much of the interval has played, 0 to 1. */
    float share() { return Math.clamp(seconds / DURATION_SECONDS, 0, 1); }

    /** An articulated body's fold: fully folded as the form changes. */
    float fold() {
        float share = share();
        float t = share < SWAP ? share / SWAP : (1 - share) / (1 - SWAP);
        return t * t * (3 - 2 * t);
    }

    static boolean quadVee(BoardScene.Unit unit) {
        return form(unit) != null && unit.model().state().structure().anatomy() != null
              && "quad".equals(unit.model().state().structure().anatomy().configuration());
    }

    float progress() {
        float t = share();
        return t * t * (3 - 2 * t);
    }

    static float vehiclePose(BoardScene.Unit unit) {
        return quadVee(unit) && form(unit).mode() == megamek.common.units.QuadVee.CONV_MODE_VEHICLE ? 1 : 0;
    }
}
