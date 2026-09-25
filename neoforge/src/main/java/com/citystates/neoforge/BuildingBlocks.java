package com.citystates.neoforge;

import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.building.BlockKind;
import com.citystates.simulation.building.BlueprintCell;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The one place where Minecraft blocks and the core's block vocabulary meet.
 *
 * <p>The model deliberately does not know what a stone is: it names a {@link BlockKind}, and this
 * class is the translation. Keeping the translation in one small file is what lets the whole
 * projection rule be tested against the core with no game on the classpath, and it means there is
 * exactly one place to look when a blueprint kind is mapped to a different block.
 *
 * <p>Two directions, and they are not symmetric on purpose:
 *
 * <ul>
 *   <li><b>Outbound</b> — a blueprint cell names a placeable kind and this returns the block to
 *       write. {@link BlockKind#AIR} and {@link BlockKind#UNMANAGED} have no block here at all: a
 *       projection is additive, so it can never be asked to clear a cell or to write a block it
 *       does not place.
 *   <li><b>Inbound</b> — any block in the world is reported as one of the kinds above. Anything not
 *       recognised becomes {@link BlockKind#UNMANAGED}, which is what turns "a player built here"
 *       into a recorded conflict instead of a silent overwrite.
 * </ul>
 */
final class BuildingBlocks {

    private BuildingBlocks() {
    }

    /** The block a blueprint cell is placed as. */
    static Block blockFor(BlockKind kind) {
        return switch (kind) {
            case STONE -> Blocks.STONE;
            case BRICKS -> Blocks.BRICKS;
            case AIR, UNMANAGED -> throw new IllegalArgumentException(
                    "a projection never places " + kind);
        };
    }

    /** The kind to report for a block found in the world. */
    static BlockKind kindOf(BlockState state) {
        if (state.isAir()) {
            return BlockKind.AIR;
        }
        Block block = state.getBlock();
        if (block == Blocks.STONE) {
            return BlockKind.STONE;
        }
        if (block == Blocks.BRICKS) {
            return BlockKind.BRICKS;
        }
        return BlockKind.UNMANAGED;
    }

    /** The world position of one blueprint cell, from the building's anchor, base height and offsets. */
    static BlockPos cellPosition(WorldPosition anchor, int baseY, BlueprintCell cell) {
        return new BlockPos(anchor.x() + cell.x(), baseY + cell.y(), anchor.z() + cell.z());
    }
}
