package com.citystates.simulation.building;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The one fixed blueprint this slice knows how to project, in a fixed and explicit cell order.
 *
 * <p>The blueprint is <b>code, not save data</b>. A world stores which cells a projection has
 * confirmed, never the shape itself, so editing this class changes what a future projection builds
 * and changes nothing about what an existing world has already confirmed. That is deliberate: the
 * logical building is the identity, the anchor and the fact that a projection was requested, and it
 * stays intact whether or not any of these cells exist in the world.
 *
 * <p><b>Order is part of the contract.</b> Cells are listed by ascending {@code y}, then
 * {@code z}, then {@code x}, so a projection lays the floor before the posts, and so two runs of the
 * same version place the same cells in the same sequence. Order matters for more than tidiness: it
 * decides which cell a conflict is reported at, and it is what makes the per-cycle budget resume
 * from the same place every time.
 *
 * <p>There is no procedural architecture, no rotation, no mirroring, no variant table and no
 * building-from-rules here. One shape, written out.
 */
public final class BuildingBlueprint {

    /**
     * Hard cap on the number of cells one building may have in V0, because confirmed progress is
     * one bit per cell in a {@code long}.
     *
     * <p>The cap is stated rather than hidden: a blueprint that outgrew it would need a wider
     * progress representation, which is a real schema and design change rather than something to
     * discover by overflowing.
     */
    public static final int MAX_CELLS = 64;

    /** Built once per type; immutable and shared, so reading a blueprint allocates nothing. */
    private static final Map<BuildingType, List<BlueprintCell>> CELLS = Map.of(
            BuildingType.HALL, hall());

    private BuildingBlueprint() {
    }

    /** The fixed cells of the given type, in the documented projection order. */
    public static List<BlueprintCell> cells(BuildingType type) {
        return CELLS.get(type);
    }

    public static int cellCount(BuildingType type) {
        return cells(type).size();
    }

    /**
     * The mask with every cell's bit set: the value a projection holds once it is complete.
     *
     * <p>The 64-cell case is spelled out because {@code 1L << 64} is {@code 1L} in Java, which would
     * silently produce a mask of one bit for a full blueprint.
     */
    public static long fullMask(BuildingType type) {
        int count = cellCount(type);
        return count >= MAX_CELLS ? -1L : (1L << count) - 1L;
    }

    /** The lowest local Y the blueprint occupies. */
    public static int minLocalY(BuildingType type) {
        int min = Integer.MAX_VALUE;
        for (BlueprintCell cell : cells(type)) {
            min = Math.min(min, cell.y());
        }
        return min;
    }

    /** The highest local Y the blueprint occupies. */
    public static int maxLocalY(BuildingType type) {
        int max = Integer.MIN_VALUE;
        for (BlueprintCell cell : cells(type)) {
            max = Math.max(max, cell.y());
        }
        return max;
    }

    /**
     * A three-by-three stone pad with four brick corner posts two blocks high: seventeen cells.
     *
     * <p>Small enough to hold in one's head and to check by hand after a projection, which is the
     * point. It has two kinds so the reconciliation rule is exercised against a cell that wants one
     * thing and finds another, and a vertical extent so the anchor's height is genuinely part of
     * the building rather than decoration.
     */
    private static List<BlueprintCell> hall() {
        List<BlueprintCell> cells = new ArrayList<>(17);
        for (int y = 0; y <= 2; y++) {
            for (int z = 0; z <= 2; z++) {
                for (int x = 0; x <= 2; x++) {
                    boolean corner = (x == 0 || x == 2) && (z == 0 || z == 2);
                    if (y == 0) {
                        cells.add(new BlueprintCell(x, y, z, BlockKind.STONE));
                    } else if (corner) {
                        cells.add(new BlueprintCell(x, y, z, BlockKind.BRICKS));
                    }
                }
            }
        }
        if (cells.size() > MAX_CELLS) {
            throw new IllegalStateException("blueprint for " + BuildingType.HALL + " has " + cells.size()
                    + " cells, over the " + MAX_CELLS + " a V0 building can track");
        }
        return List.copyOf(cells);
    }
}
