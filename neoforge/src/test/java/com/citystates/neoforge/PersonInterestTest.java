package com.citystates.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.neoforge.PersonInterest.PlayerSnapshot;
import com.citystates.neoforge.PersonInterest.ProjectionAction;
import com.citystates.neoforge.PersonInterest.Relevance;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.person.PersonId;
import java.util.List;
import org.junit.jupiter.api.Test;

class PersonInterestTest {

    private static final WorldPosition ANCHOR = WorldPosition.overworld(0, 0);

    @Test
    void acquisitionAndRetentionThresholdsAreInclusiveAndHysteretic() {
        Relevance inner = relevance(player(0.0, 32.0));
        Relevance outer = relevance(player(0.0, 48.0));
        Relevance beyondOuter = relevance(player(0.0, 48.01));

        assertTrue(inner.withinMaterializeRadius());
        assertTrue(inner.withinRetainRadius());
        assertFalse(outer.withinMaterializeRadius());
        assertTrue(outer.withinRetainRadius());
        assertFalse(beyondOuter.withinRetainRadius());

        assertEquals(ProjectionAction.MATERIALIZE,
                PersonInterest.action(true, false, false, false, inner));
        assertEquals(ProjectionAction.NONE,
                PersonInterest.action(true, false, false, false, outer));
        assertEquals(ProjectionAction.NONE,
                PersonInterest.action(true, true, true, true, inner));
        assertEquals(ProjectionAction.NONE,
                PersonInterest.action(true, true, true, true, outer));
        assertEquals(ProjectionAction.DEMATERIALIZE,
                PersonInterest.action(true, true, true, true, beyondOuter));
    }

    @Test
    void movementWithinTheHysteresisBandNeverRematerializes() {
        int materializations = 0;
        for (double distance : new double[] {31.0, 33.0, 40.0, 32.0, 48.0, 47.0}) {
            ProjectionAction action = PersonInterest.action(
                    true, true, true, true, relevance(player(distance, 0.0)));
            if (action == ProjectionAction.MATERIALIZE) {
                materializations++;
            }
            assertEquals(ProjectionAction.NONE, action);
        }

        assertEquals(0, materializations, "remaining between the thresholds must not recreate the entity");
    }

    @Test
    void anyRelevantPlayerKeepsOneLogicalProjection() {
        List<PlayerSnapshot> bothNear = List.of(player(0.0, 0.0), player(32.0, 0.0));
        assertEquals(ProjectionAction.MATERIALIZE,
                PersonInterest.action(true, false, false, false, relevance(bothNear)));

        List<PlayerSnapshot> firstLeft = List.of(player(49.0, 0.0), player(40.0, 0.0));
        assertEquals(ProjectionAction.NONE,
                PersonInterest.action(true, true, true, true, relevance(firstLeft)));

        List<PlayerSnapshot> bothLeft = List.of(player(49.0, 0.0), player(100.0, 0.0));
        assertEquals(ProjectionAction.DEMATERIALIZE,
                PersonInterest.action(true, true, true, true, relevance(bothLeft)));
    }

    @Test
    void teleportDimensionChangeAndDisconnectAllBecomeIrrelevant() {
        Relevance farOnServer = relevance(player(100.0, 0.0));
        Relevance nearInAnotherDimension = relevance(
                new PlayerSnapshot("minecraft:the_nether", 0.0, 0.0));
        Relevance disconnected = relevance(List.of());

        assertFalse(farOnServer.withinRetainRadius());
        assertFalse(nearInAnotherDimension.withinRetainRadius());
        assertFalse(disconnected.withinRetainRadius());
        assertEquals(ProjectionAction.DEMATERIALIZE,
                PersonInterest.action(true, true, true, true, farOnServer));
        assertEquals(ProjectionAction.DEMATERIALIZE,
                PersonInterest.action(true, true, true, true, nearInAnotherDimension));
        assertEquals(ProjectionAction.DEMATERIALIZE,
                PersonInterest.action(true, true, true, true, disconnected));
    }

    @Test
    void anUnloadedAutomaticProjectionRetriesWithoutChangingItsRetentionState() {
        Relevance stillInRange = relevance(player(48.0, 0.0));

        assertEquals(ProjectionAction.MATERIALIZE,
                PersonInterest.action(true, true, true, false, stillInRange));
        assertEquals(ProjectionAction.NONE,
                PersonInterest.action(true, true, true, true, stillInRange));
        assertEquals(ProjectionAction.NONE,
                PersonInterest.action(true, false, false, false, stillInRange, false),
                "a semantically valid but not-yet-materializable home waits without changing location");
        assertEquals(ProjectionAction.NONE,
                PersonInterest.action(true, true, true, false, stillInRange, false),
                "an obstructed/unready physical anchor does not trigger a location rewrite");
    }

    @Test
    void explicitProjectionIsOutsideAutomaticDematerialization() {
        Relevance nobodyNear = relevance(List.of());
        assertEquals(ProjectionAction.NONE,
                PersonInterest.action(true, true, false, true, nobodyNear));
    }

    @Test
    void deadPeopleAreOutsideAutomaticInterest() {
        Relevance nearby = relevance(player(0.0, 0.0));

        assertEquals(ProjectionAction.NONE,
                PersonInterest.action(false, false, false, false, nearby));
    }

    @Test
    void automaticOwnershipIsIdempotentAndCanBeReleased() {
        PersonProjector projector = new PersonProjector();
        PersonId id = PersonId.of(7L);

        assertFalse(projector.isAutomaticProjection(id));
        projector.acquireAutomatic(id);
        projector.acquireAutomatic(id);
        assertTrue(projector.isAutomaticProjection(id));
        projector.releaseAutomatic(id);
        projector.releaseAutomatic(id);
        assertFalse(projector.isAutomaticProjection(id));
    }

    @Test
    void interestCheckUsesOneSecondSimulationCadence() {
        assertFalse(PersonInterest.isCheckTick(1L));
        assertFalse(PersonInterest.isCheckTick(19L));
        assertTrue(PersonInterest.isCheckTick(20L));
        assertFalse(PersonInterest.isCheckTick(21L));
        assertTrue(PersonInterest.isCheckTick(40L));
        assertTrue(PersonInterest.hasPhysicalBudget(0));
        assertTrue(PersonInterest.hasPhysicalBudget(15));
        assertFalse(PersonInterest.hasPhysicalBudget(16));
        assertEquals(16, PersonInterest.MAX_PHYSICAL_CHANGES_PER_CHECK);
    }

    private static Relevance relevance(PlayerSnapshot player) {
        return PersonInterest.relevance(List.of(player), ANCHOR);
    }

    private static Relevance relevance(List<PlayerSnapshot> players) {
        return PersonInterest.relevance(players, ANCHOR);
    }

    private static PlayerSnapshot player(double x, double z) {
        return new PlayerSnapshot(ANCHOR.dimension().id(), x, z);
    }
}
