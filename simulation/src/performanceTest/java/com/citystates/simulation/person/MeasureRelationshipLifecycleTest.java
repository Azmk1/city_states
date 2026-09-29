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
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.RelationshipLifecycleResearch.EndedPair;
import com.citystates.simulation.person.RelationshipLifecycleResearch.EndedPairs;
import com.citystates.simulation.person.RelationshipLifecycleResearch.Migration;
import com.citystates.simulation.person.RelationshipLifecycleResearch.Projection;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * What a relationship lifecycle would cost, measured rather than assumed, at the scales this model has
 * to answer for.
 *
 * <p><b>The question these numbers answer.</b> {@code Person.canonicalSpouse} carries two meanings
 * today: the <i>current</i> pair, which is what Fertility V1 and Pairing V1 read it as, and — because
 * nothing in the model removes a link — the <i>only</i> pair a person will ever have. A survivor whose
 * partner has died therefore keeps a link to a dead person and is permanently unavailable to the rule
 * B1.3 registered. B1.4's first job is to say what "this pair has ended" is, and this harness measures
 * the shape the R&amp;D proposes ({@link RelationshipLifecycleResearch}) beside the two shapes it
 * rejects, so the choice is made on evidence rather than on generality.
 *
 * <ul>
 *   <li><b>What a store of ended pairs costs</b> — the chosen flat list against a symmetric copy of the
 *       same records and against one container per person, because "how do you keep a history on an
 *       immutable record" is the decision with the multiplicative answer.
 *   <li><b>What the current-pair read still costs</b> — the two rules that read it are unchanged by this
 *       design, and this measures that they stay that way: a million identities, the derived index
 *       rebuilt, a million lookups from each side of a pair.
 *   <li><b>What ending <i>k</i> pairs costs</b> — the number that made B1.2 necessary: a window of ends
 *       must ride inside the publication the death batch already pays for, not add <i>k</i> rebuilds of
 *       the world.
 *   <li><b>What a migration would cost</b> — one pass over the people of 10,000, 100,000 and 1,000,000
 *       identities, splitting the links that are still current from the ones a dead endpoint has ended.
 *   <li><b>What a century of a lifecycle-aware world would offer</b> — a production century on the
 *       production composition, with the stranded survivors counted at 25, 50, 75 and 100 years and the
 *       pairs an enlarged availability would have proposed. It is an <i>availability projection</i> and
 *       not a simulated world, and it says so.
 * </ul>
 *
 * <p><b>Nothing here is a gate except the counts that catch a wrong world.</b> Durations and sizes are
 * printed; the assertions check that the fixture really held what a timing claims to have walked.
 */
class MeasureRelationshipLifecycleTest {

    /** The store's own footprint, which needs no people at all: a record holds two ids and a tick. */
    private static final int[] STORE_SIZES = {100_000, 500_000, 1_000_000};

    /** Where the migration and the pairing reads are measured. */
    private static final int[] SCALES = {10_000, 100_000, 1_000_000};

    /**
     * Windows of ends, from one to a volume larger than any single mortality window at this scale.
     *
     * <p>The one-end row is a single allocation sample and is read as one; the columns that carry the
     * claim are per-end cost and per-end allocation not rising with <i>k</i>, which is what "O(k) and not
     * O(n)" means on this workload.
     */
    private static final int[] END_COUNTS = {1, 100, 1_000, 10_000};

    private static final long[] SEEDS = {1L, 7L, 20_260_929L};
    private static final int[] REPORT_YEARS = {25, 50, 75, 100};
    private static final long WINDOW_TICKS = PairingV1Policy.WINDOW_TICKS;
    private static final long WINDOWS_PER_YEAR = PairingV1Policy.WINDOWS_PER_YEAR;
    private static final long ANNUAL_TICKS = PairingV1Policy.EVALUATION_WINDOW_TICKS;
    private static final WorldPosition POSITION = WorldPosition.overworld(-64, 96);

    /** A fixture link points at this offset instead of the id above it, which is dead at that offset. */
    private static final long DEAD_PARTNER_OFFSET = 3L;

    /**
     * One link in ten names a dead partner, which is the legacy mixture a migration would meet.
     *
     * <p>The fixture links the ids that are two modulo five, so an owner travels this fast and only one
     * of those ids in ten is two modulo fifty: the modulus is stated on the owner pattern the fixture
     * already has rather than on a second pattern invented here.
     */
    private static final long DEAD_PARTNER_OWNER_MODULUS = 50L;

    /** How many links the pattern above makes name a dead partner: one in ten of them. */
    private static final long DEAD_PARTNER_LINK_DIVISOR = 10L;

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

    /**
     * What keeping an ended pair costs, three ways, with no people in the measurement at all.
     *
     * <p><b>Only the store is measured, and the ids are built outside the measured region</b>, so the
     * difference between the three columns is the shape and not the identities they name. The three are
     * the proposal and the two rejected alternatives:
     *
     * <ul>
     *   <li><b>flat</b> — one ordered list, one record per ended pair, which is what {@link EndedPairs}
     *       is: <i>m</i> records for <i>m</i> ends.
     *   <li><b>symmetric</b> — the same records held at <i>both</i> endpoints, which is how a history is
     *       naively written and is two copies of one fact free to disagree after a partial write.
     *   <li><b>per-person</b> — one list on every identity, which is what a {@code pastSpouses}
     *       component on {@code Person} would cost: a container on all <i>n</i> identities whether or
     *       not they ever held a pair, plus the records.
     * </ul>
     *
     * <p><b>Methodology and its limits.</b> Footprint is the process's used heap after settling it, read
     * immediately before and after one structure and nothing else — the only retained-size measurement a
     * test process can take without a size-instrumentation library, with the usual caveats: it includes
     * whatever the allocator and the collector retained and it is specific to this JVM and heap. Each
     * shape is built <b>twice</b>: a warm-up build that is dropped, so the previous shape's garbage is
     * retired before the reading rather than collected during it, and then the measured build, which the
     * caller keeps alive to the second reading. Without the warm-up a later shape reads low — the shape
     * before it is collected inside the measurement window — and the first attempt at this table showed a
     * per-person column of <i>minus</i> nine mebibytes at half a million ends, which is a number that
     * cannot mean anything.
     */
    @Test
    void measureWhatAnEndedPairStoreCosts() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.1: what a store of ended pairs costs, three ways ===%n"
                        + "nothing but the store is measured: the ids it names are built outside the"
                        + " measured region, so the columns differ by shape and not by identity.%n%n");
        System.out.printf(Locale.ROOT, "%12s %10s %12s %10s %10s %10s%n",
                "ends", "flat MiB", "flat B/rec", "symmetric", "per-person", "B/rec/side");
        for (int ends : STORE_SIZES) {
            // The ids are built here, outside every measured region, so each column is the shape and
            // nothing else. Built inside a shape, the identity objects would be charged to the store.
            List<PersonId> ids = ids(ends);
            long perPerson = measured(() -> perPersonShape(ids, ends));
            long symmetric = measured(() -> symmetricShape(ids, ends));
            long flat = measured(() -> flatShape(ids, ends));
            System.out.printf(Locale.ROOT, "%12d %10s %12.0f %10s %10s %10.0f%n",
                    ends, mebibytes(flat), (double) flat / ends, mebibytes(symmetric),
                    mebibytes(perPerson), (double) symmetric / ends);
            // A store that cost more than a fixed number of bytes per record would be a different
            // design wearing this one's name, which is what the assertion catches.
            assertTrue(flat < (long) ends * 128L,
                    "an ended pair cost more than 128 bytes to keep: " + flat + " for " + ends);
            assertTrue(symmetric > flat, "the symmetric copy must cost more than the canonical one");
            assertTrue(perPerson > flat,
                    "one container per person must cost more than one record per ended pair");
        }
        System.out.printf(Locale.ROOT,
                "  read honestly: `symmetric` is the same fact written twice, which is the failure"
                        + " ADR-0015 exists to prevent, and `per-person` is a container on every"
                        + " identity whether or not it ever held a pair — so the flat store is chosen"
                        + " for more than its size.%n%n");
    }

    /**
     * The current-pair read and the migration at the target scale, and what ending <i>k</i> pairs costs
     * there.
     *
     * <p><b>The reads are unchanged by this design, and that is the claim being checked.</b> Pairing V1
     * asks whether a person holds a link and Fertility V1 walks the links themselves, both on paths that
     * run over every living person; the lifecycle adds no second lookup to either, because a current
     * pair is still one field on one endpoint with a derived index beside it. So this measures the same
     * read at a million identities, with that index rebuilt from the record on load.
     *
     * <p><b>The ends are staged, not committed.</b> No production operation ends a pair yet, so what is
     * measured is the work an ending would add to a death commit: build the record that no longer holds
     * the link, append one ended record. It must be <i>k</i> and not <i>n</i>, and the death batch it
     * would ride inside is measured beside it because that publication already exists. The store's
     * duplicate check is a whole-store {@code validate()}, not a scan before each append, because the
     * first version of this measurement showed exactly what a scan costs: 5.6 µs per end at a hundred
     * ends against 26.9 µs at a thousand, which is the quadratic commit shape three slices have now
     * refused.
     */
    @Test
    void measureCurrentPairReadsAndTheEndOfKPairsAtTheTargetScale() {
        List<Person> people = linkedFixture(1_000_000);
        long links = people.stream().filter(person -> person.canonicalSpouse().isPresent()).count();
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.1: a million identities, %d current links, %d of them naming a dead"
                        + " partner ===%n%n",
                links, links / DEAD_PARTNER_LINK_DIVISOR);

        long beforeRestore = System.nanoTime();
        Persons persons = Persons.restore(people);
        long restoreNanos = System.nanoTime() - beforeRestore;
        System.out.printf(Locale.ROOT, "restore (record validation + derived index): %.1f ms%n",
                restoreNanos / 1e6);

        long ownerNanos = 0L;
        long otherNanos = 0L;
        int found = 0;
        for (Person person : persons.all()) {
            if (person.canonicalSpouse().isEmpty()) {
                continue;
            }
            long start = System.nanoTime();
            Optional<PersonId> partner = persons.spouseOf(person.id());
            ownerNanos += System.nanoTime() - start;
            long other = System.nanoTime();
            Optional<PersonId> back = persons.spouseOf(partner.orElseThrow());
            otherNanos += System.nanoTime() - other;
            if (back.isPresent() && back.orElseThrow().equals(person.id())) {
                found++;
            }
        }
        System.out.printf(Locale.ROOT,
                "spouseOf from the owning endpoint: %.3f us/read over %d reads; from the derived"
                        + " endpoint: %.3f us/read; %d pairs answered both ways round%n",
                ownerNanos / 1e3 / links, links, otherNanos / 1e3 / links, found);
        assertEquals(links, found, "every link must answer from both endpoints");

        // One unmeasured rehearsal of the same work, so the smallest window is not charged for a cold
        // JIT and a first allocation: without it the one-end row read 248 us/end against 1.4 us/end at
        // a thousand, which is a number about the harness rather than about the design.
        stageEnds(persons, firstLivingLinks(persons, 100).subList(0, 100));

        for (int ends : END_COUNTS) {
            List<PersonId> owners = firstLivingLinks(persons, ends);
            List<PersonId> partners = new ArrayList<>(ends);
            for (PersonId owner : owners) {
                partners.add(persons.spouseOf(owner).orElseThrow());
            }
            long allocationBefore = allocatedBytes();
            long start = System.nanoTime();
            EndedPairs store = new EndedPairs();
            List<Person> survivors = new ArrayList<>(ends);
            for (int index = 0; index < ends; index++) {
                Person owner = persons.find(owners.get(index)).orElseThrow();
                survivors.add(RelationshipLifecycleResearch.withoutCurrentPair(owner));
                store.record(owners.get(index), partners.get(index), Optional.empty());
            }
            store.validate();
            long stageNanos = System.nanoTime() - start;
            long staged = allocatedBytes() - allocationBefore;
            assertEquals(ends, store.size(), "one record per end");
            assertEquals(ends, survivors.size());
            System.out.printf(Locale.ROOT,
                    "end %5d pairs: staged in %.3f ms (%.1f us/end), %.0f B/end; the publication it"
                            + " rides in is the death batch below%n",
                    ends, stageNanos / 1e6, stageNanos / 1e3 / ends, (double) staged / ends);
        }

        List<PersonId> doomed = firstLivingLinks(persons, 100);
        long start = System.nanoTime();
        List<Person> dead = persons.recordDeathsBatch(doomed);
        long nanos = System.nanoTime() - start;
        assertEquals(100, dead.size());
        System.out.printf(Locale.ROOT,
                "recordDeathsBatch of 100 at a million identities: %.1f ms (%.2f ms/death), one"
                        + " rebuild of the people%n%n",
                nanos / 1e6, nanos / 1e6 / 100.0);
    }

    /** What a migration of the current schema would do, at three scales. */
    @Test
    void measureTheMigrationProbe() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.1: what a migration would find and write, one pass over the people ===%n"
                        + "a link whose two endpoints are alive is left exactly as it is; a link with a"
                        + " dead endpoint becomes one ended record with no tick, because a save holds"
                        + " no relationship time and the model does not invent one.%n%n");
        System.out.printf(Locale.ROOT, "%12s %10s %10s %10s %10s %12s %10s%n",
                "identities", "links", "current", "archived", "undated", "probe ms", "B/identity");
        for (int size : SCALES) {
            List<Person> people = linkedFixture(size);
            long links = people.stream().filter(person -> person.canonicalSpouse().isPresent()).count();
            long allocationBefore = allocatedBytes();
            long start = System.nanoTime();
            Migration migration = RelationshipLifecycleResearch.migrate(people);
            long nanos = System.nanoTime() - start;
            long allocated = allocatedBytes() - allocationBefore;
            System.out.printf(Locale.ROOT, "%12d %10d %10d %10d %10d %12.1f %10.1f%n",
                    size, links, migration.current(), migration.cleared(), migration.undated(),
                    nanos / 1e6, (double) allocated / size);
            assertEquals(links, migration.current() + migration.cleared(),
                    "every link is either still current or archived, and none is dropped");
            assertEquals(migration.cleared(), migration.records().size(),
                    "one ended record per archived link");
            assertEquals(migration.cleared(), migration.undated(),
                    "a migration witnesses no end, so it dates none");
        }
        System.out.printf(Locale.ROOT,
                "  read honestly: the archived column is the whole of the behaviour change. An ended"
                        + " link cleared here is a survivor the registered pairing rule can reach at"
                        + " its next annual boundary, because that rule's availability test is \"no"
                        + " current link\" and nothing else.%n%n");
    }

    /**
     * A century of a founded world on the production composition, with the stranded survivors counted
     * and the pairs an enlarged availability would have offered.
     *
     * <p><b>This is a projection and not a simulated world.</b> The world runs exactly as it does today
     * — the founding policy, the three Campaign A rules and the registered pairing rule — and at every
     * annual boundary, after the real rule has committed, one extra pass asks the counterfactual
     * question: if this person's ended link were already cleared, would this pair be a candidate, and
     * would the same addressed draw form it? Nothing is committed, so the next boundary is projected
     * against the world as it is rather than against the world plus this pass's pairs. The result is a
     * bound on the pair formation a lifecycle would unlock, and the honest reading of it is
     * <i>availability</i>: how much of the population the current ontology holds out of the pool.
     *
     * <p><b>The predicate is production's, with one clause reinterpreted</b>
     * ({@link RelationshipLifecycleResearch#eligibleUnderLifecycle}), which is what keeps this from
     * being a second, weaker rule: everything but the pair clause is
     * {@link PairingV1Policy#whyNotEligible}'s own answer.
     */
    @Test
    void projectACenturyOntoALifecycleThatEndsPairs() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.1: a century of the production composition, with the stranded counted ===%n"
                        + "`widows` are living people whose canonical link names a dead partner — the"
                        + " population the current ontology holds permanently out of the pairing pool;"
                        + " `avail` are the ones that same person would be with the ended link cleared;"
                        + " `cand` is every candidate the enlarged pool produced at that boundary; `draws`"
                        + " is the addressed draws at it and `projected` is the running total of those"
                        + " draws over the century; `same-hh` is how many of that boundary's draws would"
                        + " share a household. Each row is the first annual boundary at or after its"
                        + " year, because a founded world's epoch is not a multiple of the rule's"
                        + " interval and its boundaries therefore fall at a fixed offset inside the year.%n%n");
        for (long seed : SEEDS) {
            runProjectedCentury(seed);
        }
        System.out.printf(Locale.ROOT,
                "  read honestly: this is an availability projection, not a century a lifecycle-aware"
                        + " rule would produce — a pair formed in it would change the next boundary's"
                        + " pool, and it cannot, because no production operation ends a pair yet. The"
                        + " widowed column is the artifact and it grows: this model can form a"
                        + " second-generation pair and can never form a second pair in one life. A rate"
                        + " selected against a world where nobody remarries is a rate selected against"
                        + " the wrong world, which is why that calibration is B1.4's own work and not"
                        + " this slice's to inherit.%n%n");
    }

    /** One century of one founded world, reporting each checkpoint and the projected additions. */
    private static void runProjectedCentury(long seed) {
        WorldSimulation world = freshWorld(seed);
        Set<Long> foundingLinks = canonicalLowerIds(world);
        long projectedDraws = 0L;
        long projectedCandidates = 0L;
        System.out.printf(Locale.ROOT, "--- seed %d ---%n", seed);
        System.out.printf(Locale.ROOT,
                "%5s %8s %9s %7s %7s %6s %7s %7s %6s %6s %5s %6s %9s %9s%n",
                "year", "living", "identities", "births", "deaths", "live", "widows", "avail",
                "cand", "draws", "same", "proj-n", "proj-cand", "proj-draw");
        int window = 0;
        int nextReport = 0;
        // One year past the last checkpoint, because the last annual boundary at or after year 100
        // falls inside the year after it rather than at the century's own window.
        while (window <= (REPORT_YEARS[REPORT_YEARS.length - 1] + 1L) * WINDOWS_PER_YEAR) {
            if (window > 0) {
                stepWindow(world);
            }
            long tick = world.tickCount();
            // The annual boundary is the clock's business, not this harness's: the rule runs when the
            // tick is a multiple of its declared interval, and the founded world's epoch is not a
            // multiple of it, so the boundaries fall at a fixed offset inside each year rather than on
            // the year's own window. That offset is why the checkpoint is "the first annual boundary at
            // or after this year" and not "the window this year divides into".
            if (tick % ANNUAL_TICKS == 0L) {
                Projection projection = RelationshipLifecycleResearch.project(world.persons(),
                        world.households(), new SimulationRandom(seed), tick,
                        PairingV1Policy.PAIRING_HAZARD_NUMERATOR);
                projectedDraws += projection.draws();
                projectedCandidates += projection.candidates();
                if (nextReport < REPORT_YEARS.length
                        && window / WINDOWS_PER_YEAR >= REPORT_YEARS[nextReport]) {
                    report(world, window, tick, projection, projectedDraws, projectedCandidates);
                    nextReport++;
                }
            }
            window++;
        }
        System.out.printf(Locale.ROOT,
                "  the century holds %d pairs formed by the registered rule, and the widowed are still"
                        + " carrying their links%n%n",
                canonicalLowerIds(world).size() - foundingLinks.size());
    }

    private static void report(WorldSimulation world, int window, long tick, Projection projection,
            long projectedDraws, long projectedCandidates) {
        int year = (int) (window / WINDOWS_PER_YEAR);
        long living = 0L;
        long livePairs = 0L;
        long widows = 0L;
        long available = 0L;
        for (Person person : world.persons().all()) {
            if (!person.alive()) {
                continue;
            }
            living++;
            boolean ended = RelationshipLifecycleResearch.pairHasEnded(person, world.persons());
            if (ended) {
                widows++;
                if (RelationshipLifecycleResearch.availableUnderLifecycle(person, world.persons(),
                        tick)) {
                    available++;
                }
                continue;
            }
            Optional<PersonId> partner = world.spouseOf(person.id());
            if (partner.isPresent() && partner.orElseThrow().value() > person.id().value()
                    && world.persons().find(partner.orElseThrow())
                            .filter(stored -> stored.alive()).isPresent()) {
                livePairs++;
            }
        }
        System.out.printf(Locale.ROOT,
                "%5d %8d %9d %7d %7d %6d %7d %7d %6d %6d %5d %6d %9d %9d%n",
                year, living, world.persons().size(), facts(world, PersonBorn.class),
                facts(world, PersonDied.class), livePairs, widows, available, projection.candidates(),
                projection.draws(), projection.coResident(), projection.drawnEndpoints() / 2,
                projectedCandidates, projectedDraws);
    }

    /** The lower id of every canonical link the world holds, which is one per pair. */
    private static Set<Long> canonicalLowerIds(WorldSimulation world) {
        Set<Long> lowerIds = new LinkedHashSet<>();
        for (Person person : world.persons().all()) {
            if (person.canonicalSpouse().isPresent()) {
                lowerIds.add(person.id().value());
            }
        }
        return lowerIds;
    }

    /**
     * Records one end for each of these owners, which is the work an ending adds to a death commit:
     * the survivor's record with no link, and one appended record. It writes to a store and a local
     * list and commits nothing, because no production operation ends a pair yet.
     */
    private static long stageEnds(Persons persons, List<PersonId> owners) {
        long allocationBefore = allocatedBytes();
        long start = System.nanoTime();
        EndedPairs store = new EndedPairs();
        List<Person> survivors = new ArrayList<>(owners.size());
        for (PersonId owner : owners) {
            Person stored = persons.find(owner).orElseThrow();
            survivors.add(RelationshipLifecycleResearch.withoutCurrentPair(stored));
            store.record(owner, persons.spouseOf(owner).orElseThrow(), Optional.empty());
        }
        store.validate();
        assertEquals(owners.size(), store.size());
        assertEquals(owners.size(), survivors.size());
        return allocatedBytes() - allocationBefore == 0L ? 0L : System.nanoTime() - start;
    }

    /** The fixture's own links, re-pointed so one in ten names a partner the fixture made dead. */
    private static List<Person> linkedFixture(int size) {
        List<Person> people = IdentityScaleFixture.detailed(size, 0L).people();
        List<Person> linked = new ArrayList<>(people.size());
        for (Person person : people) {
            long id = person.id().value();
            if (id % 5L != 2L) {
                linked.add(person);
                continue;
            }
            long partner = id % DEAD_PARTNER_OWNER_MODULUS == 2L ? id + DEAD_PARTNER_OFFSET : id + 1L;
            linked.add(partner <= size ? person.withCanonicalSpouse(PersonId.of(partner)) : person);
        }
        return linked;
    }

    /** The first {@code count} living people who own a link, in creation order. */
    private static List<PersonId> firstLivingLinks(Persons persons, int count) {
        List<PersonId> owners = new ArrayList<>(count);
        for (Person person : persons.all()) {
            if (owners.size() == count) {
                break;
            }
            if (person.alive() && person.canonicalSpouse().isPresent()) {
                owners.add(person.id());
            }
        }
        assertEquals(count, owners.size(), "the fixture did not hold enough links to sample");
        return owners;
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

/**
     * One shape's retained size, measured after a warm-up build of the same shape.
     *
     * <p>The warm-up exists so the previous shape cannot be collected inside this window, and the
     * built value is held across the second reading so the allocator cannot retire it early.
     */
    private static long measured(Supplier<Object> shape) {
        Object warmUp = shape.get();
        assertTrue(warmUp != null, "a shape must be built to be measured");
        long before = usedHeapAfterGc();
        Object held = shape.get();
        long used = usedHeapAfterGc() - before;
        assertTrue(held != null, "a shape must be held across the reading");
        return Math.max(0L, used);
    }

    private static Object flatShape(List<PersonId> ids, int ends) {
        EndedPairs store = new EndedPairs();
        for (int index = 0; index < ends; index++) {
            store.record(ids.get(index), ids.get(index + ends), Optional.empty());
        }
        store.validate();
        assertEquals(ends, store.size());
        return store;
    }

    private static Object symmetricShape(List<PersonId> ids, int ends) {
        Map<PersonId, List<EndedPair>> atBothEndpoints = new LinkedHashMap<>();
        for (int index = 0; index < ends; index++) {
            EndedPair record = new EndedPair(ids.get(index), ids.get(index + ends), Optional.empty());
            atBothEndpoints.computeIfAbsent(record.first(), id -> new ArrayList<>()).add(record);
            atBothEndpoints.computeIfAbsent(record.second(), id -> new ArrayList<>()).add(record);
        }
        assertEquals(2L * ends, totalRecords(atBothEndpoints));
        return atBothEndpoints;
    }

    /**
     * One container per identity holding the same number of records as the other two shapes.
     *
     * <p>That is what a {@code pastSpouses} component on {@code Person} would cost every world: the
     * container exists on all <i>n</i> identities, whether or not the identity ever held a pair, and the
     * records are on top of it. Holding the record count equal across the three columns is what makes
     * them comparable — a first attempt gave this shape a fixed 200,000 records whatever the row, which
     * compared two different worlds and read lower than the flat store at half a million ends.
     */
    private static Object perPersonShape(List<PersonId> ids, int ends) {
        int people = 1_000_000;
        List<List<EndedPair>> perPerson = new ArrayList<>(people);
        for (int index = 0; index < people; index++) {
            perPerson.add(index < ends
                    ? List.of(new EndedPair(ids.get(index), ids.get(index + ends), Optional.empty()))
                    : List.<EndedPair>of());
        }
        assertEquals(people, perPerson.size());
        return perPerson;
    }

    private static long totalRecords(Map<PersonId, List<EndedPair>> map) {
        long total = 0L;
        for (List<EndedPair> records : map.values()) {
            total += records.size();
        }
        return total;
    }

    /** Distinct ids for one measurement, built outside the measured region. */
    private static List<PersonId> ids(int ends) {
        List<PersonId> ids = new ArrayList<>(2 * ends);
        for (long id = 1L; id <= 2L * ends; id++) {
            ids.add(PersonId.of(id));
        }
        return ids;
    }

    /** A genuinely new world's beginning, on the composition a server runs. */
    private static WorldSimulation freshWorld(long seed) {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(seed), Persons.empty(),
                Buildings.empty(), Households.empty());
        List<Subsystem> composition = List.of(new SubsistenceDriftSubsystem(),
                new ConstructionSubsystem(), new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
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

    private static String mebibytes(long bytes) {
        return String.format(Locale.ROOT, "%.2f", bytes / (1024.0 * 1024.0));
    }

    private static long usedHeapAfterGc() {
        return IdentityScaleFixture.usedHeapAfterGc();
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
        } catch (RuntimeException | LinkageError ignored) {
            // A JVM without the counter is a missing instrument, not a wrong mechanism.
        }
        return null;
    }

    private static long allocatedBytes() {
        return ALLOCATION_BEAN == null
                ? 0L
                : ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }
}
