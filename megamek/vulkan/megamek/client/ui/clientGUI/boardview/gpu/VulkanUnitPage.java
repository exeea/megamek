/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.clientGUI.boardview.gpu;

import static org.megamek.render.InstancePass.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import megamek.client.ui.clientGUI.boardview.BoardMarker;
import org.megamek.render.FloatArray;
import org.megamek.render.IntArray;
import org.megamek.render.math.Vector3;
import org.megamek.render.vulkan.VulkanDevice;
import org.megamek.render.vulkan.VulkanIndexedBatch;
import org.megamek.render.vulkan.VulkanInstancePass;
import org.megamek.render.vulkan.VulkanMaterials;
import org.megamek.render.vulkan.VulkanUploads;

/** Independently uploaded token and model geometry. Each page has its own draw indices and texture layers. */
final class VulkanUnitPage {
    static final class Group {
        final GpuUnitModel model;
        final VulkanUnitRun run;
        final GpuUnitInstance[] poses, active;
        final VulkanUnitParts.Assembly[] assemblies;
        final BoardScene.Unit[] shown;
        final Vector3[] positions;
        int used, required;
        /** The flat icon that stands in for a rounded hull in the tactical view, with a slot for each of its units. */
        Group icon;
        /** The same hull without its landing gear, with a slot for each of its units. */
        Group flying;

        Group(GpuUnitModel model, VulkanUnitRun run) {
            this.model = model;
            this.run = run;
            poses = new GpuUnitInstance[run.capacity];
            active = new GpuUnitInstance[run.capacity];
            assemblies = new VulkanUnitParts.Assembly[run.capacity];
            shown = new BoardScene.Unit[run.capacity];
            positions = new Vector3[run.capacity];
        }

        /** What stands for the unit now. Playback can lift off or land a unit that ended its move the other way. */
        Group shown(boolean tactical, boolean airborne) {
            if (tactical && icon != null) { return icon; }
            return airborne && flying != null ? flying : this;
        }

        /** This group and those that can stand in for it. */
        List<Group> variants() {
            var result = new ArrayList<Group>(3);
            result.add(this);
            if (icon != null) { result.add(icon); }
            if (flying != null) { result.add(flying); }
            return result;
        }
    }

    /** A cutout and indirect draw per kind. Each instance supplies its own colour. */
    record Symbol(GpuUnitModel model, VulkanUnitRun run) { }

    final List<VulkanUnitRun> runs = new ArrayList<>();
    final BitSet symbolDraws = new BitSet();
    final Map<BoardScene.Pixels, Group> groups = new LinkedHashMap<>();
    final VulkanUnitParts models;
    VulkanMaterials.Artwork artwork;
    VulkanIndexedBatch batch;
    private VulkanScene.Batch geometry;
    int binding, transitionOffset, symbolsAndTokens, draws;
    private List<BoardScene.Pixels> paint;
    private float[] extents;
    int sharedPaint = -1;
    int iconWidth, iconHeight;
    boolean effects, clearing;

    VulkanUnitPage(VulkanUnitParts models) { this.models = models; }

    int patternLayer(BoardScene.Pixels image) {
        return paint == null ? -1 : paint.indexOf(image);
    }

    void pack(VulkanArtwork source, Map<BoardScene.Pixels, Integer> counts, Map<BoardMarker.Kind, Integer> needed,
          Map<BoardMarker.Kind, Symbol> symbols, BoardScene.Pixels contact,
          List<BoardScene.Unit> roster, int firstId, int capacity, List<VulkanUnitPage> installed) {
        var kinds = List.copyOf(needed.keySet());
        var images = new ArrayList<>(counts.keySet());
        var hulls = new ArrayList<BoardScene.Pixels>();
        for (var image : counts.keySet()) {
            if (image.icon() != image) { hulls.add(image); }
        }
        for (var hull : hulls) { images.add(hull.icon()); }
        int units = images.size();
        for (var kind : kinds) { images.add(GpuMarkers.artwork(kind)); }
        var patterns = new ArrayList<BoardScene.Pixels>();
        var surfaces = models.prepare(patterns, roster);
        // Existing paint arrays already include the complete damage mip chain. Only upload new combinations.
        float[] resident = null;
        if (surfaces != null) {
            for (var page : installed) {
                if (patterns.equals(page.paint)) {
                    paint = page.paint;
                    extents = page.extents;
                    resident = extents;
                    sharedPaint = page.binding;
                    break;
                }
            }
        }
        var tokens = source.tokens(images);
        iconWidth = tokens.layers().width();
        iconHeight = tokens.layers().height();
        artwork = source.pack(tokens.layers(), patterns, surfaces, firstId, capacity, resident);
        transitionOffset = capacity == 0 ? 0 : (int) artwork.surfaces().parameters()[1] * 4;
        if (artwork.paint() != null) {
            paint = List.copyOf(patterns);
            extents = Arrays.copyOfRange(artwork.surfaces().parameters(), surfaces.parameters().length, transitionOffset);
        }
        var vertices = new FloatArray(tokens.vertices() * 16);
        var indices = new IntArray(tokens.indices());
        for (int draw = 0; draw < images.size(); draw++) {
            var image = images.get(draw);
            var kind = draw < units ? null : kinds.get(draw - units);
            var hull = draw < counts.size() || kind != null ? null : hulls.get(draw - counts.size());
            // Leave room for more of the same symbol without rebuilding the roster after each placement.
            int count = kind == null ? counts.get(hull == null ? image : hull) : Math.max(4, Integer.highestOneBit(needed.get(kind)) * 2);
            var token = tokens.contours().get(draw);
            int vertex = vertices.size / 16, start = indices.size;
            float radius = token.append(vertices, indices, image, artwork.tokens(), draw, image == contact);
            var run = new VulkanUnitRun(this, count, vertex, start, token.indexCount(), radius);
            if (hull != null) {
                groups.get(hull).icon = new Group(token.visual(), run);
            } else if (kind == null) {
                groups.put(image, new Group(token.visual(), run));
            } else {
                symbols.put(kind, new Symbol(token.visual(), run));
            }
            if (kind != null || image == contact) { symbolDraws.set(run.draw); }
        }
        // These draw a part of a token already packed, so they follow the runs that number the artwork layers.
        for (var group : groups.values()) {
            var gear = MeepleVisual.gear(group.model.restPose().joint(MeepleVisual.ROOT));
            if (gear == null) { continue; }
            var run = group.run;
            group.flying = new Group(group.model, new VulkanUnitRun(this, run.capacity, run.vertex, run.start,
                  run.length - gear.count(), run.radius));
        }
        symbolsAndTokens = runs.size();
        models.append(this, vertices, indices);
        int draws = runs.size();
        int[] jobs = new int[draws * JOB_WORDS], parts = new int[draws * PART_WORDS];
        int[] commands = new int[draws * COMMAND_WORDS];
        float[] bounds = new float[draws * 4];
        for (var run : runs) {
            writeJob(jobs, run.draw, run.first, run.first, 0);
            writePart(parts, run.draw, run.draw, 1, run.draw, run.first);
            writeCommand(commands, run.draw, run.length, 0, run.start, run.vertex, run.first);
            bounds[4 * run.draw + 3] = run.radius;
        }
        geometry = new VulkanScene.Batch(vertices.shrink(), indices.shrink(), new float[runs.getLast().end() * INSTANCE_FLOATS],
              jobs, parts, bounds, commands, null);
    }

    int uploadBytes(VulkanDevice gpu) { return geometry.uploadBytes(gpu); }

    void upload(VulkanDevice gpu, VulkanInstancePass visibility, VulkanUploads uploads, boolean offsets) {
        batch = geometry.upload(gpu, visibility, uploads, offsets);
        geometry = null;
        artwork = null;
    }
}
