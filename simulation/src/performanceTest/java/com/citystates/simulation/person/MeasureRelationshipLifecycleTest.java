package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * What the relationship lifecycle this model <b>has</b> costs, and what a century of it does.
 *
 * <p><b>This harness used to measure a prototype, and it now measures production.</b> B1.4.1's
 * research model lived in {@code RelationshipLifecycleResearch} and this file measured it beside the
 * two shapes it rejected; B1.4.2 built it, so the prototype is gone and the numbers below come from
 * {@link EndedPair}, {@link EndedPairs}, {@link Persons#recordDeathsBatch} and
 * {@link SimulationDataMigrations} themselves. The rejected shapes are still measured, because
 * {@code docs/adr/0054-relationship-lifecycle.md} §7's table is a decision this harness has to keep
 * reproducible.
 *
 * <p><b>The question these numbers answer.</b> {@code Person.canonicalSpouse} used to carry two
 * meanings: the <i>current</i> pair, which is what Fertility V1 and Pairing V1 read it as, and —
 * because nothing removed a link — the <i>only</i> pair a person would ever have. A survivor whose
 * partner died therefore kept a link to a dead person and was permanently unavailable to the pairing
 * rule. The lifecycle splits that one field into two states, and the columns that carry the claim are:
 *
 * <ul>
 *   <li><b>The migration costs one pass over the people</b> — at 10,000, 100,000 and 1,000,000
 *       identities, with a link mixture a schema 23 world could plausibly hold, and with the count of
 *       undated records asserted to be <i>every</i> record: a migrated end has no tick and must not
 *       acquire one.
 *   <li><b>Ending pairs inside a death window is O(k) and not O(n)</b> — the shape B1.2 exists for. The
 *       window pays one rebuild of the people whatever it kills, including the awkward case where the
 *       survivor, not the corpse, is the record that has to be rewritten.
 *   <li><b>The store is one flat list</b>, measured against a symmetric copy and against a container on
 *       every identity, because "how do you keep a history on an immutable record" is the decision with
 *       the multiplicative answer.
 *   <li><b>A century of the registered composition, with the lifecycle in it</b> — and the column that
 *       matters is {@code stale}, living people whose current link names a dead partner. Under the old
 *       ontology that number <i>was</i> the live-pairs column, because every live pair ends by stranding
 *       its survivor; it must now be zero at every boundary.
 * </ul>
 *
 * <p><b>Nothing here is a gate except the counts that catch a wrong world.</b> Durations and sizes are
 * printed; the assertions check that the fixture really held what a timing claims to have walked, and
 * that the invariants the slice is about hold in the century.
 */
class MeasureRelationshipLifecycleTest {

    /** The store's own footprint. Each size holds half that many ends, i.e. two endpoints apiece. */
    private static final int[] STORE_SIZES = {100_000, 500_000, 1_000_000};

    /** Where the migration, the death windows and the restore are measured. */
    private static final int[] SCALES = {10_000, 100_000, 1_000_000};

    /**
     * Windows of ends, from one to a volume larger than any single mortality window at this scale.
     *
     * <p>The one-end row is a single allocation sample and is read as one; the columns that carry the
     * claim are per-end cost and per-end allocation <i>not rising with k</i>, which is what "O(k) and not
     * O(n)" means on this workload.
     */
    private static final int[] END_COUNTS = {1, 100, 1_000, 10_000};

    /** How many links in a hundred a schema 23 fixture has already ended by a death. */
    private static final int DEAD_LINK_PERCENT = 10;

    private static final long[] SEEDS = {1L, 7L, 20_260_929L};
    private static final int[] REPORT_YEARS = {0, 25, 50, 75, 100};
    private static final long WINDOW_TICKS = PairingV1Policy.WINDOW_TICKS;
    private static final long WINDOWS_PER_YEAR = PairingV1Policy.WINDOWS_PER_YEAR;
    private static final int CENTURY = (int) (WINDOWS_PER_YEAR * 100L);
    private static final WorldPosition POSITION = WorldPosition.overworld(-64, 96);
    private static final int ROUNDS = 5;

    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation core must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation core must not inspect or load chunks");
        }
    };

    // ------------------------------------------------------------------------------------------
    // The store, against the two shapes it beat
    // ------------------------------------------------------------------------------------------

    /**
     * What a store of ended pairs costs, in the three shapes production can actually be in and in the
     * shape that was rejected.
     *
     * <p><b>The three flat columns differ in what the record OWNS, which is the whole of the difference
     * between this table and ADR-0054's.</b> The R&amp;D built its id objects <i>outside</i> the measured
     * region and left every record undated, so its 29–32 B/record was the record and its slot and
     * nothing else. Both production paths are at least as cheap as that for the ids — a death hands the
     * archive the very {@code PersonId} objects the people already hold, and the migration hands it the
     * ids out of the link it is clearing — but every end the simulation commits also carries a
     * {@code SimulationTime}, and a fixture that allocates fresh ids inside the measured region pays for
     * two more objects per record. All three are real and all three are recorded, because the first
     * version of this table measured only the third and read the difference as a regression.
     *
     * <p><b>Every shape is built before anything is measured and held at the same time as the others</b>,
     * so no earlier shape can be collected inside a later shape's window: the first version of this table
     * reported a negative number for one column because it measured one shape at a time and the collector
     * ran in between.
     */
    @Test
    void aStoreOfEndedPairsCostsWhatTheChosenFlatListCosts() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.2: the ended-pair store, and the shape it beat ===%n"
                        + "one record per ended pair in every flat column. \\\"shared ids/undated\\\" is the"
                        + " migration's shape and ADR-0054's method (ids built outside the window, no end"
                        + " tick); \\\"shared ids/dated\\\" is the runtime shape, where the ids are ones the"
                        + " world already holds and every end is dated; \\\"owned ids/dated\\\" is the"
                        + " counterfactual, and what this harness measured first. The container column also"
                        + " holds one list per identity, which is what a pastSpouses component on Person"
                        + " would cost.%n%n");
        System.out.printf(Locale.ROOT, "%10s %10s %14s %14s %14s %14s%n",
                "identities", "ends", "shared/und", "shared/dated", "owned/dated", "container");
        for (int identities : STORE_SIZES) {
            int ends = identities / 2;
            List<PersonId> ids = pairIds(ends);
            List<Supplier<Object>> shapes = List.of(
                    () -> sharedIdStore(ids, ends, false),
                    () -> sharedIdStore(ids, ends, true),
                    () -> ownedIdStore(ends),
                    () -> perPersonContainer(identities, ends));

            // Every shape is built once and every build stays reachable for the whole row, so a later
            // measurement cannot be paid for by an earlier shape's collection.
            List<Object> held = new ArrayList<>(shapes.size() + 1);
            for (Supplier<Object> shape : shapes) {
                held.add(warmAndHold(shape));
            }
            long[] bytes = new long[shapes.size()];
            for (int index = 0; index < shapes.size(); index++) {
                bytes[index] = retainedBytes(shapes.get(index));
            }

            assertEquals(ends, ((EndedPairs) held.get(0)).size(), "the flat store holds half as many"
                    + " records as there are identities");
            assertEquals(identities, ((Map<?, ?>) held.get(3)).size(),
                    "the container shape holds a list per identity, which is the whole of its cost");
            System.out.printf(Locale.ROOT, "%10d %10d %11s %11s %11s %11s%n", identities, ends,
                    mebibytes(bytes[0]), mebibytes(bytes[1]), mebibytes(bytes[2]), mebibytes(bytes[3]));
            System.out.printf(Locale.ROOT, "%10s %10s %11.1f %11.1f %11.1f %11.1f%n", "", "bytes/record",
                    (double) bytes[0] / ends, (double) bytes[1] / ends, (double) bytes[2] / ends,
                    (double) bytes[3] / ends);
            assertTrue((double) bytes[0] / ends < 64.0,
                    "an undated record over ids the world already holds costs tens of bytes, which is"
                            + " ADR-0054's shape: 29-32 B/record there, and this reproduces it rather than"
                            + " contradicting it");
            assertTrue(bytes[1] < bytes[2], "and a store that allocates its own ids pays for them: the"
                    + " delta between the two dated columns is two PersonId objects per record and not"
                    + " anything the store added");
            assertTrue((double) bytes[1] / ends < 128.0,
                    "the runtime record — the ids the world already holds, plus the end tick every"
                            + " committed end carries — is still tens of bytes, not hundreds");
            assertTrue(bytes[1] < bytes[3], "and the flat store is smaller than one list per identity,"
                    + " which is the shape that was rejected");
        }
    }

    /** Ids for {@code ends} pairs, built outside the measured region so a column differs by shape. */
    private static List<PersonId> pairIds(int ends) {
        List<PersonId> ids = new ArrayList<>(ends * 2);
        for (long id = 1L; id <= ends * 2L; id++) {
            ids.add(PersonId.of(id));
        }
        return ids;
    }

    /**
     * One record per pair over ids the world already holds, which is what both production paths write.
     *
     * @param dated whether each record carries the tick its end was witnessed at, which every committed
     *     end does and no migrated one can
     */
    private static EndedPairs sharedIdStore(List<PersonId> ids, int ends, boolean dated) {
        List<EndedPair> records = new ArrayList<>(ends);
        for (int index = 0; index < ends; index++) {
            records.add(new EndedPair(ids.get(index * 2), ids.get(index * 2 + 1),
                    dated ? Optional.of(SimulationTime.of(index)) : Optional.empty()));
        }
        return EndedPairs.restore(records);
    }

    /** The same, with the store owning its ids too: the counterfactual column. */
    private static EndedPairs ownedIdStore(int ends) {
        return EndedPairs.restore(endedRecords(ends, 1L));
    }

    /** One container per identity, the shape a {@code pastSpouses} list on {@code Person} would be. */
    private static Map<PersonId, List<EndedPair>> perPersonContainer(int identities, int ends) {
        Map<PersonId, List<EndedPair>> byPerson = new LinkedHashMap<>(identities * 2);
        long next = 1L;
        while (byPerson.size() < identities) {
            byPerson.put(PersonId.of(next++), new ArrayList<>(1));
        }
        for (EndedPair record : endedRecords(ends, 1L)) {
            byPerson.get(record.first()).add(record);
            byPerson.get(record.second()).add(record);
        }
        return byPerson;
    }

    /** One record per ended pair over a fresh id range, which is what a fixture can honestly own. */
    private static List<EndedPair> endedRecords(int ends, long firstId) {
        List<EndedPair> records = new ArrayList<>(ends);
        for (int index = 0; index < ends; index++) {
            records.add(new EndedPair(PersonId.of(firstId + index * 2L),
                    PersonId.of(firstId + index * 2L + 1L), Optional.of(SimulationTime.of(index))));
        }
        return records;
    }

    // ------------------------------------------------------------------------------------------
    // The migration
    // ------------------------------------------------------------------------------------------

    /**
     * The schema 23 → 24 step at three scales: one pass, no invented tick, and the survivor freed.
     *
     * <p>The fixture is the mixture a real schema 23 world has: links that are still current and links
     * whose endpoint has died. What the assertions pin is what the ADR decided — everything still
     * current is untouched, everything else becomes exactly one <b>undated</b> record, no person is
     * added or lost, and history comes out byte-identical.
     */
    @Test
    void theSchemaTwentyThreeMigrationArchivesEveryPairWithADeadEndpoint() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.2: the schema 23 to 24 migration at scale ===%n"
                        + "one pass over the people and one archived record per link with a dead"
                        + " endpoint. \\\"cleared\\\" is the survivor count: every one of them is"
                        + " available to the pairing rule the moment the world loads.%n%n");
        System.out.printf(Locale.ROOT, "%10s %8s %9s %9s %9s %8s %10s%n",
                "identities", "links", "current", "cleared", "undated", "ms", "ms/identity");
        for (int size : SCALES) {
            SimulationData schemaTwentyThree = schemaTwentyThree(size, DEAD_LINK_PERCENT);
            long links = links(schemaTwentyThree.people());
            long dead = deadLinks(schemaTwentyThree.people());

            long nanos = Long.MAX_VALUE;
            SimulationData migrated = null;
            for (int round = 0; round < ROUNDS; round++) {
                long start = System.nanoTime();
                migrated = SimulationDataMigrations.migrate(schemaTwentyThree);
                long elapsed = System.nanoTime() - start;
                if (elapsed < nanos) {
                    nanos = elapsed;
                }
            }

            assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion(),
                    "the migration must land on this build's schema");
            assertEquals(size, migrated.people().size(), "no person is added or lost");
            assertEquals(links - dead, links(migrated.people()),
                    "every link whose endpoints are both alive is left exactly as it was");
            assertEquals(dead, migrated.endedPairs().size(),
                    "every link with a dead endpoint becomes exactly one ended record");
            assertEquals(dead, migrated.endedPairs().stream()
                            .filter(record -> record.endedAt().isEmpty()).count(),
                    "and none of them is dated: a migrated end has no tick to carry forward");
            assertTrue(migrated.history().isEmpty(), "migrating writes no fact of any kind");
            assertEquals(schemaTwentyThree.endedPairs(), List.of(),
                    "a schema 23 document could not hold an ended pair in the first place");

            long undated = migrated.endedPairs().stream()
                    .filter(record -> record.endedAt().isEmpty()).count();
            System.out.printf(Locale.ROOT, "%10d %8d %9d %9d %9d %8.1f %10.3f%n", size, links,
                    links - dead, dead, undated, nanos / 1_000_000.0, nanos / 1_000_000.0 / size);
        }
    }

    // ------------------------------------------------------------------------------------------
    // A death window that ends pairs
    // ------------------------------------------------------------------------------------------

    /**
     * What ending pairs inside a death window costs, which is the number that made B1.2 necessary.
     *
     * <p>Both orientations are measured, because they are different work: when the <b>dying</b> person
     * carries the link their own record is rewritten anyway, and when the <b>survivor</b> carries it a
     * living person's record is rewritten by a death window — a shape the death batch did not have
     * before this slice. Either way it is one publication, and the assertion is that the store ends up
     * with exactly one record per pair.
     */
    @Test
    void endingPairsInsideOneDeathWindowCostsOnePublication() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.2: a death window that ends pairs ===%n"
                        + "\"owner\" is the endpoint the window has to rewrite because it carries the"
                        + " link: \\\"corpse\\\" means the dead person carried it and \\\"survivor\\\" means a"
                        + " LIVING person's record is rewritten by a death window, which is the shape"
                        + " this slice added to A5.2. Per-end cost must not rise with k: there is no scan"
                        + " on the append path.%n%n");
        System.out.printf(Locale.ROOT, "%10s %7s %7s %10s %10s %12s %10s%n",
                "identities", "kills", "ends", "link owner", "ms", "ms/end", "B/end");
        for (int size : SCALES) {
            // The control A5.2 already measured: the window kills people in no pair, so it ends none.
            measureDeathWindow(size, 100, 0, LinkOwner.NONE);
            for (int ends : END_COUNTS) {
                if (ends * 2 >= size) {
                    continue;
                }
                measureDeathWindow(size, ends, ends, LinkOwner.SURVIVOR);
                if (ends <= 1_000) {
                    measureDeathWindow(size, ends, ends, LinkOwner.CORPSE);
                }
            }
        }
    }

    /** Which endpoint of an ended pair this window rewrote, which is the shape being measured. */
    private enum LinkOwner {

        /** No pair ends: the deaths name people who hold no link. */
        NONE,

        /** The lower id holds the link, so the dead person's own record is rewritten anyway. */
        CORPSE,

        /** The higher id dies, so the LIVING lower endpoint has to be rewritten. */
        SURVIVOR
    }

    /**
     * One measured death window: kill {@code kills} people in one commit and see what it cost.
     *
     * @param size identities in the fixture, with pairs on adjacent ids from 1 so pair p is
     *     {@code (2p - 1, 2p)} and the link is on the odd id
     * @param kills how many people the window kills
     * @param ends how many pairs those deaths end, which is zero only for {@link LinkOwner#NONE}
     * @param owner which endpoint the window has to rewrite
     */
    private static void measureDeathWindow(int size, int kills, int ends, LinkOwner owner) {
        List<Person> people = fixture(size, size / 2);
        List<PersonId> doomed = new ArrayList<>(kills);
        for (int index = 0; index < kills; index++) {
            doomed.add(switch (owner) {
                case NONE -> PersonId.of(size - index);
                case CORPSE -> PersonId.of(index * 2L + 1L);
                case SURVIVOR -> PersonId.of(index * 2L + 2L);
            });
        }

        long nanos = Long.MAX_VALUE;
        long bytes = -1L;
        for (int round = 0; round < ROUNDS; round++) {
            Persons persons = Persons.restore(people);
            long before = allocatedBytes();
            long start = System.nanoTime();
            Persons.DeathBatch batch = persons.recordDeathsBatch(doomed, SimulationTime.of(7L));
            long elapsed = System.nanoTime() - start;
            long allocated = allocatedSince(before);

            assertEquals(ends, batch.endedPairs().size(),
                    "one record per ended pair, whatever order the window met them in");
            if (ends > 0) {
                assertEquals(7L, batch.endedPairs().get(0).endedAt().orElseThrow().tick(),
                        "every end this simulation commits is dated at the death it came from");
                // The invariant the batch exists to keep: whoever died, nobody is left holding a
                // current link to a dead person — and the record that carried it is the only one
                // rewritten beyond the corpses.
                for (EndedPair record : batch.endedPairs()) {
                    assertTrue(persons.spouseOf(record.first()).isEmpty()
                                    && persons.spouseOf(record.second()).isEmpty(),
                            "nobody is left paired to a dead person");
                }
            }
            if (elapsed < nanos) {
                nanos = elapsed;
                bytes = allocated;
            }
        }
        System.out.printf(Locale.ROOT, "%10d %7d %7d %10s %10.2f %12s %10s%n", size, kills, ends,
                owner == LinkOwner.NONE ? "none" : owner.name().toLowerCase(Locale.ROOT),
                nanos / 1_000_000.0, ends == 0 ? "-" :
                        String.format(Locale.ROOT, "%.3f", nanos / 1_000_000.0 / ends),
                bytes < 0L ? "n/a" : String.format(Locale.ROOT, "%.0f", (double) bytes / Math.max(1, ends)));
    }

    // ------------------------------------------------------------------------------------------
    // Restore
    // ------------------------------------------------------------------------------------------

    /**
     * What a load costs: the identity index, the ended-pair store, and the whole-document validation.
     *
     * <p>Three separate numbers on purpose. {@code Persons.restore} rebuilds the current-pair index and
     * the ancestry check, {@code EndedPairs.restore} checks the store's own identity rule, and
     * {@code document()} is the expensive whole-document validation a save is built through — the same
     * split {@code SimulationSnapshot} documents, and the reason a load cannot be quoted as one number.
     */
    @Test
    void aLoadPaysForTheIdentityIndexTheEndedStoreAndTheDocument() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.2: what a load costs with relationships in it ===%n"
                        + "1,000,000 identities with 300,000 current links and 100,000 ended pairs,"
                        + " on disjoint id ranges; the store is measured on its own at three sizes.%n%n");
        int size = 1_000_000;
        List<Person> people = fixture(size, 600_000);
        // The ends name people above the paired range: a pair that is both current and ended is a
        // document the model refuses, which is how this range was corrected.
        List<EndedPair> ended = endedRecords(100_000, 600_001L);

        System.out.printf(Locale.ROOT, "%34s %10s%n", "step", "ms");
        System.out.printf(Locale.ROOT, "%34s %10.1f%n", "Persons.restore (index + ancestry)",
                millis(() -> Persons.restore(people)));
        System.out.printf(Locale.ROOT, "%34s %10.2f%n", "EndedPairs.restore (100,000)",
                millis(() -> EndedPairs.restore(ended)));
        System.out.printf(Locale.ROOT, "%34s %10.1f%n", "document() (whole-document validation)",
                millis(() -> new SimulationData(SimulationData.CURRENT_VERSION, 100_000L, 1L,
                        List.of(settlement()), people, List.of(), List.of(), List.of(), ended)));
        for (int records : new int[] {100_000, 500_000, 1_000_000}) {
            List<EndedPair> store = endedRecords(records, 1L);
            System.out.printf(Locale.ROOT, "%34s %10.2f%n",
                    "EndedPairs.restore (" + records + ")", millis(() -> EndedPairs.restore(store)));
        }

        Persons persons = Persons.restore(people);
        EndedPairs store = EndedPairs.restore(ended);
        assertEquals(600_000 / 2, countLinks(persons.all()), "the fixture really does hold the links"
                + " this measurement claims to have indexed");
        for (EndedPair record : ended) {
            assertTrue(record.first().value() > 600_000L,
                    "and no ended pair shares a person with a current one");
        }
        assertEquals(100_000, store.size());
    }

    // ------------------------------------------------------------------------------------------
    // The century
    // ------------------------------------------------------------------------------------------

    /**
     * A century of the registered composition with the lifecycle in it, at three deterministic seeds.
     *
     * <p><b>This is the behaviour half of the slice.</b> B1.3's own measurement of this century reported
     * the same number twice — every live pair is a pair that will strand its survivor, because nothing
     * removed a link. The column to read here is {@code stale}: a living person whose current link names
     * a dead partner. It must be <b>zero</b> at every boundary now, and the survivors must be visible in
     * {@code widows} (ended, unpaired, available) and {@code again} (paired a second time, by the same
     * unchanged rule).
     *
     * <p><b>No equilibrium is claimed, and the rate was re-validated elsewhere.</b> B1.3 chose
     * {@code 50/1000} against a world in which nobody remarried; B1.4.3 re-ran the candidates on this
     * lifecycle and kept it ({@code MeasurePairingRateTest}). These rows are the B1.4.2 acceptance
     * evidence, and nothing about them is a criterion.
     */
    @Test
    void aCenturyWithTheLifecycleStrandsNobody() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.2: a century of the registered composition, with the lifecycle ===%n"
                        + "the founding policy, the three Campaign A rules and the registered pairing"
                        + " rule. \\\"stale\\\" is a living person whose current link names a dead"
                        + " partner and it must be zero; \\\"widows\\\" are living people whose pair has"
                        + " ended and who hold no current link; \\\"again\\\" are people who paired a"
                        + " second time; \\\"2+\\\" are people whose two pairs have both ended; and"
                        + " \\\"rel-facts\\\" is checked to be zero everywhere. B1.4.3 re-ran this century at"
                        + " 20/50/100 on the same lifecycle and kept 50/1000; these rows are B1.4.2's"
                        + " acceptance evidence.%n%n");
        for (long seed : SEEDS) {
            System.out.printf(Locale.ROOT, "--- seed %d ---%n", seed);
            System.out.printf(Locale.ROOT,
                    "%5s %8s %10s %7s %7s %7s %8s %7s %8s %7s %7s %7s %6s %8s %10s%n",
                    "year", "living", "identities", "births", "deaths", "pairs", "live", "ends",
                    "widows", "avail", "again", "2+", "stale", "desc", "rel-facts");
            long started = System.nanoTime();
            runCentury(seed);
            System.out.printf(Locale.ROOT, "  the century took %.1f s of wall time%n%n",
                    (System.nanoTime() - started) / 1_000_000_000.0);
        }
    }

    private static void runCentury(long seed) {
        WorldSimulation world = freshWorld(seed);
        long epoch = world.tickCount();
        int nextReport = 0;
        for (int window = 0; window <= CENTURY; window++) {
            if (window > 0) {
                stepWindow(world);
            }
            int year = (int) (window / WINDOWS_PER_YEAR);
            if (nextReport < REPORT_YEARS.length && window == REPORT_YEARS[nextReport] * WINDOWS_PER_YEAR) {
                report(world, epoch, year);
                nextReport++;
            }
        }
    }

    private static void report(WorldSimulation world, long epoch, int year) {
        // A year is 365 modelled days, never a calendar claim; the founding epoch is derived, and the
        // column is the annual pairing boundary at or after the year the row names.

        long living = 0L;
        long livePairs = 0L;
        long widows = 0L;
        long available = 0L;
        long again = 0L;
        long twice = 0L;
        long stale = 0L;
        long descendantPairs = 0L;
        for (Person person : world.persons().all()) {
            if (!person.alive()) {
                continue;
            }
            living++;
            List<EndedPair> past = world.endedPairsOf(person.id());
            Optional<PersonId> current = world.spouseOf(person.id());
            if (current.isPresent()) {
                Person partner = world.persons().find(current.orElseThrow()).orElseThrow();
                if (!partner.alive()) {
                    stale++;
                }
                if (!past.isEmpty()) {
                    again++;
                }
                if (past.size() >= 2) {
                    twice++;
                }
                if (person.id().value() < current.orElseThrow().value()) {
                    if (partner.alive()) {
                        livePairs++;
                        if (bornAfter(person, epoch) && bornAfter(partner, epoch)) {
                            descendantPairs++;
                        }
                    }
                }
                continue;
            }
            if (!past.isEmpty()) {
                widows++;
                if (PairingV1Policy.available(person, world.persons(), world.tickCount())) {
                    available++;
                }
            }
        }
        System.out.printf(Locale.ROOT,
                "%5d %8d %10d %7d %7d %7d %8d %7d %8d %7d %7d %7d %6d %8d %10d%n",
                year, living, world.persons().size(), facts(world, PersonBorn.class),
                facts(world, PersonDied.class), countLinks(world.persons().all()), livePairs,
                world.endedPairs().size(), widows, available, again, twice, stale, descendantPairs,
                relationshipFacts(world));
        assertEquals(0L, stale, "a dead person is nobody's current partner at any boundary");
        assertEquals(0L, relationshipFacts(world), "pair formation and pair ending write no fact");
    }

    /** A genuinely new world's beginning, exactly as a server's startup path produces one. */
    private static WorldSimulation freshWorld(long seed) {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(seed), Persons.empty(),
                Buildings.empty(), Households.empty(), EndedPairs.empty());
        List<Subsystem> composition = List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem(), new PairingSubsystem(), new FertilitySubsystem(),
                new MortalitySubsystem());
        WorldSimulation world = new WorldSimulation(context, composition);
        FreshWorld.begin(world, POSITION);
        return world;
    }

    /** The server's own clock reaching the next thirty-day boundary, without ticking it 720,000 times. */
    private static void stepWindow(WorldSimulation world) {
        world.restoreTick(world.tickCount() + WINDOW_TICKS - 1L);
        world.tick();
    }

    // ------------------------------------------------------------------------------------------
    // Fixtures and helpers
    // ------------------------------------------------------------------------------------------

    /**
     * A world of identities with pairs in it: two people per pair, adjacent ids, the link on the lower
     * one, exactly as a commit would leave it. No birth time and no household, so nothing about the
     * fixture is doing work a measured operation could be credited for.
     *
     * @param size identities
     * @param paired how many identities are in a pair; the rest are single, and the pairs are the
     *     lowest ids so a window can choose to kill paired or unpaired people
     */
    private static List<Person> fixture(int size, int paired) {
        List<Person> people = new ArrayList<>(size);
        for (long id = 1L; id <= size; id++) {
            boolean lowerOfPair = id % 2L == 1L && id + 1L <= paired;
            Person person = new Person(PersonId.of(id), Optional.empty(), SettlementId.of(1L), true, 0L,
                    false, List.of(), Optional.empty(), Optional.empty(),
                    PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
            people.add(lowerOfPair ? person.withCanonicalSpouse(PersonId.of(id + 1L)) : person);
        }
        return people;
    }

    /** One settlement, so a document built out of the fixture validates against something. */
    private static Settlement settlement() {
        return new Settlement(SettlementId.of(1L), Optional.empty(), SimulationTime.of(0L),
                WorldPosition.overworld(0, 0));
    }

    /**
     * A schema 23 document with the link mixture a real world has: every pair a canonical link on the
     * lower id, and one link in {@code deadPercent} hundred whose higher endpoint has already died.
     */
    private static SimulationData schemaTwentyThree(int size, int deadPercent) {
        // The clock has to be at or after every recorded birth, and the births below are one tick apart
        // per identity: a fixture that dated them past the document's own tick is a document the model
        // refuses, which is how this line was found.
        long tick = (long) size * 10L + 1L;
        List<Person> people = new ArrayList<>(size);
        int pairs = size / 2;
        int deadPairs = pairs * deadPercent / 100;
        for (long id = 1L; id <= size; id++) {
            boolean lowerOfPair = id % 2L == 1L && id < size;
            boolean dead = id % 2L == 0L && id / 2L <= deadPairs;
            Person person = new Person(PersonId.of(id), Optional.empty(), SettlementId.of(1L), !dead, 0L,
                    false, List.of(), Optional.empty(),
                    Optional.of(SimulationTime.of(id * 10L)), PersonLocation.atSettlement(),
                    Occupation.UNASSIGNED, Optional.empty());
            people.add(lowerOfPair ? person.withCanonicalSpouse(PersonId.of(id + 1L)) : person);
        }
        return new SimulationData(23, tick, 1L, List.of(settlement()), people, List.of(), List.of(),
                List.of(), List.of());
    }

    private static long links(List<Person> people) {
        long links = 0L;
        for (Person person : people) {
            if (person.canonicalSpouse().isPresent()) {
                links++;
            }
        }
        return links;
    }

    private static long countLinks(List<Person> people) {
        return links(people);
    }

    /** How many canonical links in this fixture name a dead partner, read as the migration does. */
    private static long deadLinks(List<Person> people) {
        Map<PersonId, Person> byId = new LinkedHashMap<>();
        for (Person person : people) {
            byId.put(person.id(), person);
        }
        long dead = 0L;
        for (Person owner : people) {
            Optional<PersonId> partner = owner.canonicalSpouse();
            if (partner.isPresent() && (!owner.alive()
                    || !byId.get(partner.orElseThrow()).alive())) {
                dead++;
            }
        }
        return dead;
    }

    private static boolean bornAfter(Person person, long epoch) {
        return person.birthAt().map(birth -> birth.tick() > epoch).orElse(false);
    }

    private static long facts(WorldSimulation world, Class<? extends HistoricalFact> type) {
        long count = 0L;
        for (HistoricalFact fact : world.history().all()) {
            if (type.isInstance(fact)) {
                count++;
            }
        }
        return count;
    }

    /** Every historical fact that is about a relationship. There is no such type, so this is zero. */
    private static long relationshipFacts(WorldSimulation world) {
        long count = 0L;
        for (HistoricalFact fact : world.history().all()) {
            if (!(fact instanceof PersonBorn) && !(fact instanceof PersonDied)) {
                count++;
            }
        }
        return count;
    }

    private static double millis(Runnable work) {
        work.run();
        long nanos = Long.MAX_VALUE;
        for (int round = 0; round < ROUNDS; round++) {
            long start = System.nanoTime();
            work.run();
            nanos = Math.min(nanos, System.nanoTime() - start);
        }
        return nanos / 1_000_000.0;
    }

    /** Runs a builder three times, holds the third result, and returns it. */
    private static Object warmAndHold(Supplier<Object> builder) {
        builder.get();
        builder.get();
        return builder.get();
    }

    /** The retained size of one freshly built shape, with the collector asked twice first. */
    private static long retainedBytes(Supplier<Object> builder) {
        long before = settledUsedBytes();
        Object held = builder.get();
        if (held == null) {
            throw new IllegalStateException("the shape measured nothing");
        }
        long after = settledUsedBytes();
        return Math.max(0L, after - before);
    }

    private static long usedBytes() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    /**
     * The JVM's own per-thread allocation counter, when it has one.
     *
     * <p>Used instead of a heap delta for the write path, because a delta measures what the collector
     * has not yet reclaimed rather than what the operation allocated — the whole reason A5.2's own
     * harness (
     * {@code MeasureDeathVolumeCostTest}) queries this counter, and a negative "allocation" is what a
     * delta reports when a collection lands in the middle of it.
     */
    private static long allocatedBytes() {
        return ALLOCATION_BEAN == null
                ? -1L
                : ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    private static long allocatedSince(long before) {
        long after = allocatedBytes();
        return before < 0L || after < 0L ? -1L : after - before;
    }

    private static final com.sun.management.ThreadMXBean ALLOCATION_BEAN = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        try {
            java.lang.management.ThreadMXBean bean =
                    java.lang.management.ManagementFactory.getThreadMXBean();
            if (bean instanceof com.sun.management.ThreadMXBean sun
                    && sun.isThreadAllocatedMemorySupported()) {
                sun.setThreadAllocatedMemoryEnabled(true);
                return sun;
            }
        } catch (RuntimeException unavailable) {
            return null;
        }
        return null;
    }

    private static long settledUsedBytes() {
        for (int attempt = 0; attempt < 3; attempt++) {
            System.gc();
            try {
                Thread.sleep(40L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        return usedBytes();
    }

    private static String mebibytes(long bytes) {
        return String.format(Locale.ROOT, "%.2f MiB", bytes / (1024.0 * 1024.0));
    }
}
