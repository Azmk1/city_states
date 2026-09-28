package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** No threshold or benchmark dependency: prints observations for docs/PERFORMANCE.md. */
class MeasureTemporalCostTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final long BIRTH_TICK = 1_000L;
    private static final long START_TICK = 2_000L;
    private static final long ADVANCE_TICKS = 4_000L;

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("temporal identity must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("temporal identity must not inspect or load chunks");
        }
    };

    @Test
    void measureTemporalIdentityAtRepresentativeWorldSizes() {
        // A settlement whose capacity can hold the largest fixture, at the population the identities
        // give it: the count is a projection of them, so a fixture that stored one of its own would be
        // corrected as the world loaded and would measure the correction instead of the query.
        Settlement settlement = new Settlement(AQUILEIA, "A", SimulationTime.ZERO,
                WorldPosition.overworld(0, 0), 0L, Settlement.MAX_CAPACITY);
        for (int size : List.of(1_000, 10_000, 100_000)) {
            List<Person> people = population(size);

            long restoreStart = System.nanoTime();
            Persons restored = Persons.restore(people);
            long restoreNanos = System.nanoTime() - restoreStart;

            // The save-side shape: the document constructor that validates every person, including
            // that no known birth is later than the clock the document is written at.
            long validateStart = System.nanoTime();
            new SimulationData(SimulationData.CURRENT_VERSION, START_TICK, SimulationData.DEFAULT_SEED,
                    List.of(settlement), restored.all(), List.of(), List.of(), List.of());
            long validateNanos = System.nanoTime() - validateStart;

            PersonId middle = PersonId.of(size / 2L);
            restored.lifetimeAt(middle, SimulationTime.of(START_TICK));
            long queryStart = System.nanoTime();
            for (int i = 0; i < 100_000; i++) {
                restored.lifetimeAt(middle, SimulationTime.of(START_TICK));
            }
            long queryNanos = System.nanoTime() - queryStart;

            // Advancing a real clock with a very large population and no subsystem at all: if aging
            // were a sweep, this is where it would show, and the identity check below is the claim
            // that it is not.
            // The settlement the fixture's people name is restored with the world rather than founded
            // after it, because a load reconciles each settlement against the identities that name it
            // and refuses an identity whose settlement is not there (docs/adr/0035-demographic-authority.md).
            WorldSimulation simulation = new WorldSimulation(
                    new SimulationContext(SimulationTime.of(START_TICK), NO_WORLD,
                            Settlements.restore(List.of(settlement)), WorldHistory.empty(),
                            new SimulationRandom(SimulationData.DEFAULT_SEED), restored,
                            Buildings.empty(), Households.empty()),
                    List.of());
            List<Person> before = simulation.persons().all();
            long advanceStart = System.nanoTime();
            for (long i = 0L; i < ADVANCE_TICKS; i++) {
                simulation.tick();
            }
            long advanceNanos = System.nanoTime() - advanceStart;

            List<Person> after = simulation.persons().all();
            assertEquals(size, after.size());
            for (int i = 0; i < after.size(); i++) {
                assertSame(before.get(i), after.get(i),
                        "advancing time must not rewrite a person; person " + (i + 1L) + " replaced");
            }
            assertEquals(START_TICK + ADVANCE_TICKS - BIRTH_TICK,
                    simulation.lifetimeAt(middle, SimulationTime.of(START_TICK + ADVANCE_TICKS))
                            .orElseThrow());

            System.out.printf("temporal n=%d restore=%.3fms validate=%.3fms lifetimeQuery=%.1fns "
                            + "advanceTicks=%d=%.3fms perTick=%.1fns%n",
                    size, restoreNanos / 1_000_000.0, validateNanos / 1_000_000.0, queryNanos / 100_000.0,
                    ADVANCE_TICKS, advanceNanos / 1_000_000.0, advanceNanos / (double) ADVANCE_TICKS);
        }
    }

    private static List<Person> population(int size) {
        List<Person> people = new ArrayList<>(size);
        for (long id = 1L; id <= (long) size; id++) {
            people.add(new Person(PersonId.of(id), "P" + id, AQUILEIA, true, 0L, false, List.of(),
                    Optional.empty(), Optional.of(SimulationTime.of(BIRTH_TICK))));
        }
        return List.copyOf(people);
    }
}
