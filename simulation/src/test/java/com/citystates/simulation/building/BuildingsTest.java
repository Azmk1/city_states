package com.citystates.simulation.building;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.settlement.SettlementId;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Building identity, ordering and validation.
 *
 * <p>The properties here are the ones a projection depends on and cannot itself guarantee: that two
 * runs allocate the same ids, that enumeration order is creation order rather than hash order, and
 * that a corrupt save is rejected rather than quietly reshaped.
 */
class BuildingsTest {

    @Test
    void idsAreAllocatedInCreationOrderFromOne() {
        Buildings buildings = Buildings.empty();

        assertEquals(BuildingId.of(1L), buildings.create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(0, 0), 64).id());
        assertEquals(BuildingId.of(2L), buildings.create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(8, 0), 64).id());
        assertEquals(BuildingId.of(3L), buildings.create(BuildingType.HALL, SettlementId.of(2L),
                WorldPosition.overworld(16, 0), 64).id());
    }

    @Test
    void enumerationIsCreationOrderRegardlessOfLookup() {
        Buildings buildings = Buildings.empty();
        Building first = buildings.create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(5, 5), 64);
        Building second = buildings.create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(1, 9), 64);
        Building third = buildings.create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(3, 3), 64);

        // Look the middle one up first: a hash index must not be able to reorder the list.
        buildings.find(second.id()).orElseThrow();

        assertEquals(List.of(first.id(), second.id(), third.id()), buildings.ids());
        assertEquals(List.of(first, second, third), buildings.all());
    }

    /** The determinism the persistence layer depends on: same operations, same world. */
    @Test
    void twoIndependentlyBuiltWorldsAreIndistinguishable() {
        Buildings one = Buildings.empty();
        Buildings other = Buildings.empty();
        for (int index = 0; index < 50; index++) {
            WorldPosition anchor = new WorldPosition(WorldDimension.of("minecraft:the_nether"),
                    index * 3, index * 5);
            one.create(BuildingType.HALL, SettlementId.of(1L), anchor, 64 + index);
            other.create(BuildingType.HALL, SettlementId.of(1L), anchor, 64 + index);
        }

        assertEquals(one.all(), other.all());
        assertEquals(one.ids(), other.ids());
    }

    /** A new building starts unbuilt, with no projection started on its behalf. */
    @Test
    void aCreatedBuildingStartsConstructingAndNotProjecting() {
        Buildings buildings = Buildings.empty();

        Building building = buildings.create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(0, 0), 64);

        assertEquals(Construction.starting(), building.construction());
        assertEquals(0L, building.construction().work());
        assertEquals(BuildingProjection.Status.NOT_STARTED, building.projection().status());
    }

    @Test
    void restoreKeepsTheGivenOrderAndContinuesTheIdSequence() {
        Buildings original = Buildings.empty();
        original.create(BuildingType.HALL, SettlementId.of(1L), WorldPosition.overworld(0, 0), 64);
        original.create(BuildingType.HALL, SettlementId.of(1L), WorldPosition.overworld(4, 0), 64);

        Buildings restored = Buildings.restore(original.all());

        assertEquals(original.all(), restored.all());
        assertEquals(BuildingId.of(3L), restored.create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(8, 0), 64).id(), "ids continue past the highest restored one");
    }

    @Test
    void restoreRejectsDuplicateIds() {
        Building building = Buildings.empty().create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(0, 0), 64);

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> Buildings.restore(List.of(building, building)));

        assertTrue(thrown.getMessage().contains("duplicate building id"));
    }

    @Test
    void anEmptyWorldRestoresToAnEmptyWorld() {
        Buildings restored = Buildings.restore(List.of());

        assertTrue(restored.isEmpty());
        assertEquals(BuildingId.of(1L), restored.create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(0, 0), 64).id());
    }

    @Test
    void anAnchorOutsideTheBuildableRangeIsRejected() {
        BuildingId id = BuildingId.of(1L);
        WorldPosition anchor = WorldPosition.overworld(0, 0);

        assertThrows(IllegalArgumentException.class, () -> new Building(id, BuildingType.HALL,
                SettlementId.of(1L), anchor, 400, Construction.starting(), BuildingProjection.notStarted()));
        assertThrows(IllegalArgumentException.class, () -> new Building(id, BuildingType.HALL,
                SettlementId.of(1L), anchor, -500, Construction.starting(), BuildingProjection.notStarted()));
    }

    /** The blueprint's vertical extent has to fit under the anchor it is given. */
    @Test
    void aBlueprintThatWouldReachAboveTheBuildLimitIsRejected() {
        int tooHigh = Building.MAX_BASE_Y - BuildingBlueprint.maxLocalY(BuildingType.HALL) + 1;

        assertThrows(IllegalArgumentException.class, () -> new Building(BuildingId.of(1L),
                BuildingType.HALL, SettlementId.of(1L), WorldPosition.overworld(0, 0), tooHigh,
                Construction.starting(), BuildingProjection.notStarted()));
    }

    @Test
    void progressOutsideTheBlueprintIsRejected() {
        long oneBitTooMany = 1L << BuildingBlueprint.cellCount(BuildingType.HALL);

        assertNotEquals(0L, oneBitTooMany, "the blueprint must have at least one cell");
        assertThrows(IllegalArgumentException.class, () -> new Building(BuildingId.of(1L),
                BuildingType.HALL, SettlementId.of(1L), WorldPosition.overworld(0, 0), 64,
                Construction.starting(),
                new BuildingProjection(oneBitTooMany, BuildingProjection.Status.IN_PROGRESS,
                        java.util.Optional.empty())));
    }

    /** Complete and "every cell confirmed" are one statement, not two that can disagree. */
    @Test
    void aCompleteProjectionMustHaveConfirmedEveryCell() {
        int cells = BuildingBlueprint.cellCount(BuildingType.HALL);
        WorldPosition anchor = WorldPosition.overworld(0, 0);
        Construction finished = new Construction(Construction.DEFAULT_REQUIRED_WORK,
                Construction.DEFAULT_REQUIRED_WORK);

        assertThrows(IllegalArgumentException.class, () -> new Building(BuildingId.of(1L),
                BuildingType.HALL, SettlementId.of(1L), anchor, 64, finished,
                new BuildingProjection(1L, BuildingProjection.Status.COMPLETE, java.util.Optional.empty())));
        assertThrows(IllegalArgumentException.class, () -> new Building(BuildingId.of(1L),
                BuildingType.HALL, SettlementId.of(1L), anchor, 64, finished,
                new BuildingProjection(BuildingBlueprint.fullMask(BuildingType.HALL),
                        BuildingProjection.Status.IN_PROGRESS, java.util.Optional.empty())));
    }

    @Test
    void aConflictExistsExactlyWhenTheStatusSaysSo() {
        assertThrows(IllegalArgumentException.class, () -> new BuildingProjection(0L,
                BuildingProjection.Status.IN_PROGRESS, java.util.Optional.of(
                        new BuildingProjection.Conflict(0, 0, 0, BlockKind.UNMANAGED))));
        assertThrows(IllegalArgumentException.class, () -> new BuildingProjection(0L,
                BuildingProjection.Status.CONFLICTED, java.util.Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new BuildingProjection(1L,
                BuildingProjection.Status.NOT_STARTED, java.util.Optional.empty()));
    }

    /** A blueprint cell can only ask for something the projection knows how to place. */
    @Test
    void aBlueprintCellCannotAskForAirOrForAnUnmanagedBlock() {
        assertThrows(IllegalArgumentException.class, () -> new BlueprintCell(0, 0, 0, BlockKind.AIR));
        assertThrows(IllegalArgumentException.class,
                () -> new BlueprintCell(0, 0, 0, BlockKind.UNMANAGED));
    }

    @Test
    void theFixedBlueprintIsTheSmallShapeThisSlicePromised() {
        List<BlueprintCell> cells = BuildingBlueprint.cells(BuildingType.HALL);

        assertEquals(17, cells.size());
        assertEquals(9, cells.stream().filter(cell -> cell.kind() == BlockKind.STONE).count());
        assertEquals(8, cells.stream().filter(cell -> cell.kind() == BlockKind.BRICKS).count());
        assertEquals(0, BuildingBlueprint.minLocalY(BuildingType.HALL));
        assertEquals(2, BuildingBlueprint.maxLocalY(BuildingType.HALL));
        assertEquals(BuildingBlueprint.fullMask(BuildingType.HALL), (1L << cells.size()) - 1L);
        // Order is part of the contract: the floor is laid before the posts stand on it.
        for (int index = 1; index < cells.size(); index++) {
            BlueprintCell previous = cells.get(index - 1);
            BlueprintCell current = cells.get(index);
            assertTrue(previous.y() < current.y()
                    || (previous.y() == current.y() && previous.z() < current.z())
                    || (previous.y() == current.y() && previous.z() == current.z()
                            && previous.x() < current.x()),
                    "blueprint order must be ascending by y, then z, then x");
        }
    }
}
