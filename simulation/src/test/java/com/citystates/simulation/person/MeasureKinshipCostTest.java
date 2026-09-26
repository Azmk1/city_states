package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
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
class MeasureKinshipCostTest {

    @Test
    void measureKinshipAtRepresentativeWorldSizes() {
        Settlement settlement = new Settlement(SettlementId.of(1L), "A", SimulationTime.ZERO,
                WorldPosition.overworld(0, 0));
        for (int size : List.of(1_000, 10_000, 100_000)) {
            List<Person> people = familyPopulation(size);
            PersonId middle = PersonId.of(size / 2L);
            Persons warm = Persons.restore(people);
            for (int i = 0; i < 1_000; i++) {
                warm.parentsOf(middle);
                warm.spouseOf(middle);
                warm.childrenOf(middle);
            }

            long parentLookupStart = System.nanoTime();
            for (int i = 0; i < 100_000; i++) {
                warm.parentsOf(middle);
            }
            long parentLookupNanos = System.nanoTime() - parentLookupStart;

            long spouseLookupStart = System.nanoTime();
            for (int i = 0; i < 10_000; i++) {
                warm.spouseOf(PersonId.of(size));
            }
            long spouseLookupNanos = System.nanoTime() - spouseLookupStart;

            int chainDepth = Math.min(size, 10_000);
            List<Person> lineage = lineage(chainDepth);
            Persons restoredLineage = Persons.restore(lineage);
            long ancestryStart = System.nanoTime();
            boolean rejected = false;
            try {
                restoredLineage.assignParent(PersonId.of(1L), PersonId.of(chainDepth));
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            long ancestryNanos = System.nanoTime() - ancestryStart;
            assertTrue(rejected, "deep ancestry validation must still reject a cycle");

            List<Settlement> settlements = List.of(settlement);
            SimulationData data = new SimulationData(SimulationData.CURRENT_VERSION, 0L,
                    SimulationData.DEFAULT_SEED, settlements, people, List.of(), List.of(), List.of());
            long restoreStart = System.nanoTime();
            Persons restored = Persons.restore(data.people());
            Households.restore(data.households());
            WorldHistory.restore(data.history());
            long restoreNanos = System.nanoTime() - restoreStart;

            assertEquals(size, restored.size());
            System.out.printf("kinship n=%d restore=%.3fms parentLookup=%.1fns "
                            + "spouseReverseLookup=%.1fns lineageDepth=%d ancestryReject=%.3fms%n",
                    size, restoreNanos / 1_000_000.0, parentLookupNanos / 100_000.0,
                    spouseLookupNanos / 10_000.0, chainDepth, ancestryNanos / 1_000_000.0);
        }
    }

    private static List<Person> familyPopulation(int size) {
        List<Person> people = new ArrayList<>(size);
        for (int i = 1; i <= size; i++) {
            long id = i;
            List<PersonId> parents = id <= 2L ? List.of() : List.of(PersonId.of(id - 1L));
            Optional<PersonId> spouse = (id < size && id % 2L == 1L)
                    ? Optional.of(PersonId.of(id + 1L)) : Optional.empty();
            people.add(new Person(PersonId.of(id), "P" + id, SettlementId.of(1L), true, 0L, false,
                    parents, spouse));
        }
        return List.copyOf(people);
    }

    private static List<Person> lineage(int depth) {
        List<Person> people = new ArrayList<>(depth);
        for (int i = 1; i <= depth; i++) {
            long id = i;
            people.add(new Person(PersonId.of(id), "L" + id, SettlementId.of(1L), true, 0L, false,
                    id == 1L ? List.of() : List.of(PersonId.of(id - 1L)), Optional.empty()));
        }
        return List.copyOf(people);
    }
}
