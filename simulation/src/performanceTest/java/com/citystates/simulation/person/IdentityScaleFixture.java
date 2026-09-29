package com.citystates.simulation.person;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The world behind the identity-scale measurements: a realistic mixture of person records, built as
 * plain lists and then put through the real restore paths.
 *
 * <p><b>Why restore rather than create.</b> {@code Persons} is copy-on-write: every single-record
 * commit rebuilds the lookup map and the creation-ordered list, so a fixture assembled through
 * {@code create} would spend the whole measurement copying and could not reach 100,000 identities at
 * all. Persisted lists restored in one pass are the load path a real server takes, which makes them
 * both the affordable and the honest way to build a large world. What that copy-on-write commit
 * costs is measured separately, and is the reason this fixture exists in this shape.
 *
 * <p><b>What "realistic" means, and how it is held constant.</b> Every rule below is a property of
 * an identity's id inside a 240-person settlement, so the shape is identical at every scale:
 *
 * <ul>
 *   <li>one in five is dead — a retained record, costing what a living one costs;
 *   <li>three quarters of the living are householded, four to a household, each with a home
 *       building (144 members, 36 households, per full settlement);
 *   <li>two thirds have a known birth time, and each of those has a birth fact carrying a second,
 *       distinct person value — exactly what the real save file holds;
 *   <li>a third of the living hold an occupation and a fifth of those hold it at a workplace
 *       building;
 *   <li>a twentieth of the living are semantically at home and the workplace holders are at work;
 *       the rest are at their settlement, which is the one shared location value;
 *   <li>a fifth are in a spouse pair and a quarter of the known-birth people name a parent.
 * </ul>
 *
 * <p>Settlements hold at most {@link Settlement#MAX_CAPACITY} people, so a population is spread over
 * {@link #PEOPLE_PER_SETTLEMENT}-person settlements — deliberately three orders of magnitude fewer
 * settlements than people, because a settlement is the unit a daily pass iterates and a fixture with
 * one settlement would hide that. Every collection here is restored through the real constructor
 * that a load uses, so a fixture that is inconsistent does not measure anything: it throws.
 *
 * <p>Not a test class: {@link #main} builds one size and prints its retained heap, which is how the
 * heap-capacity figures in {@code docs/PERFORMANCE.md} were taken on heaps smaller than the
 * performance task's.
 */
final class IdentityScaleFixture {

    static final long SEED = 0x1D3E1717L;

    /** The clock the documents are written at: past every founding and birth below. */
    static final long DOCUMENT_TICK = 20_000_000L;

    /** A realistic town: comfortably under {@link Settlement#MAX_CAPACITY}, and not the only one. */
    static final int PEOPLE_PER_SETTLEMENT = 240;

    static final int PEOPLE_PER_HOUSEHOLD = 4;

    /** Every full settlement's 144 householded living people, four to a household. */
    static final int HOUSEHOLDS_PER_SETTLEMENT = 36;

    private static final String[] GIVEN = {"Aulus", "Berta", "Caius", "Drusilla", "Egnatius",
            "Fausta", "Gaius", "Hortensia", "Iulus", "Livia", "Marcus", "Numerius"};

    private static final String[] FAMILY = {"Verus", "Maximus", "Longinus", "Cato", "Varro",
            "Rufus", "Gallus", "Priscus", "Severus", "Nerva", "Tullus", "Vibius"};

    /** How many of the first {@code r} offsets in a settlement are householded living people. */
    private static final int[] HOUSEHOLDED_BY_OFFSET = householdedByOffset();

    /**
     * The world is never consulted by the passes measured with this, so any read of it throws
     * instead of quietly costing time. Nothing measured may be satisfied by the Minecraft world.
     */
    static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation must not inspect or load chunks");
        }
    };

    private IdentityScaleFixture() {
    }

    /** The persisted lists, before any index is built from them. */
    record Lists(List<Settlement> settlements, List<Person> people, List<Household> households,
            List<Building> buildings, List<HistoricalFact> history) {
    }

    /** The same world after the real load path has run over it. */
    record World(Settlements settlements, Persons persons, Buildings buildings, Households households,
            WorldHistory history) {

        int people() {
            return persons.size();
        }
    }

    /**
     * The full realistic mixture: households, homes, workplaces, kinship, births and history.
     *
     * @param foodPerLivingPerson FOOD credited to each settlement, so the daily consumption pass has
     *     something to allocate; zero is a legitimate argument and means every household is short
     */
    static Lists detailed(int size, long foodPerLivingPerson) {
        List<Settlement> settlements = settlements(size, foodPerLivingPerson);
        List<Person> people = detailedPeople(size);
        List<Household> households = households(people);
        List<Building> buildings = buildings(settlements.size(), households);
        return new Lists(settlements, people, households, buildings, history(settlements, people));
    }

    /**
     * The sparsest legitimate identity: an id, a name, a settlement and nothing else.
     *
     * <p>Every optional-shaped field is the shared singleton, every name is two or three characters,
     * and there are no households, buildings or facts. It is the counterpart the detailed fixture is
     * measured against, so the difference between the two is the cost of the <i>content</i> of an
     * identity rather than the cost of having one — which is the distinction the architecture turns
     * on.
     */
    static Lists sparse(int size) {
        List<Person> people = new ArrayList<>(size);
        for (long id = 1L; id <= size; id++) {
            people.add(new Person(PersonId.of(id), "P" + id, settlementOf(id), true, 0L, false,
                    List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                    Occupation.UNASSIGNED));
        }
        return new Lists(settlements(size, 0L), List.copyOf(people), List.of(), List.of(), List.of());
    }

    /** The detailed mixture without its history, so the history's own share can be measured. */
    static Lists detailedWithoutHistory(int size) {
        Lists full = detailed(size, 0L);
        return new Lists(full.settlements(), full.people(), full.households(), full.buildings(),
                List.of());
    }

    /**
     * The age mixture of the target-scale demographic fixture, per hundred identities: the undated,
     * then one bucket per dated band.
     *
     * <p><b>A City States fixture parameter and nothing else</b> — it is not an observed age
     * distribution and no figure measured on it may be reported as one. A fifth of the population is
     * undated because this fixture already produces that share of them and because the unknown-age
     * fallback is a real code path a fixture of only dated people never executes; the dated buckets
     * carry a representative age <i>inside</i> their band so every band is exercised and a lookup
     * costs the same whichever band it lands in.
     *
     * <p>It is here rather than inside one harness because two of them need it — the mortality
     * window's and the decade's — and a second copy is how a fixture quietly stops being the fixture
     * the recorded numbers were taken on.
     */
    static final int[] AGE_MIX_BUCKETS = {20, 10, 20, 30, 10, 6, 4};

    /**
     * The fixtures' people re-aged into {@link #AGE_MIX_BUCKETS} and given a recorded biology, with
     * households, buildings and history rebuilt from them.
     *
     * <p>Only what a demographic rule reads changes. Households, kinship, workplaces, settlements
     * and the dead are the detailed mixture's own, because what a window costs depends on how many
     * people there are and what reading one costs — not on who they live with. The rebuild is
     * necessary rather than cosmetic: {@code Households.restore} and {@code SimulationData}'s
     * cross-check both refuse a fixture whose members and people disagree, so the aged people must
     * be the ones the households are built from.
     *
     * @param size identities
     * @param anchorTick the clock the ages are stated against; every age is measured back from it
     */
    static Lists demographic(int size, long anchorTick) {
        Lists base = detailed(size, 0L);
        List<Person> reaged = new ArrayList<>(base.people().size());
        for (Person person : base.people()) {
            reaged.add(agedByMixture(person, anchorTick));
        }
        List<Household> households = households(reaged);
        List<Building> buildings = buildings(base.settlements().size(), households);
        return new Lists(base.settlements(), reaged, households, buildings,
                history(base.settlements(), reaged));
    }

    /** One person with the birth time their bucket implies, or none at all when they are undated. */
    static Person agedByMixture(Person person, long anchorTick) {
        int bucket = ageBucketOf(person.id().value());
        Optional<SimulationTime> birthAt = bucket == 0
                ? Optional.empty()
                : Optional.of(SimulationTime.of(
                        anchorTick - representativeAgeYears(bucket) * HumanTime.TICKS_PER_YEAR));
        return new Person(person.id(), person.name(), person.settlementId(), person.alive(),
                person.projectionEpoch(), person.projectionActive(), person.parents(),
                person.canonicalSpouse(), birthAt, person.location(), person.occupation(),
                Optional.of(pairCompatibleSex(person.id().value())));
    }

    /**
     * The bucket an identity falls in, by id.
     *
     * <p>By id and not by a random draw, so the spread is exact at every size rather than exact on
     * average, and so a small world and a million-identity one contain the same mixture in the same
     * proportions — which is what makes a per-identity figure comparable across scales.
     */
    static int ageBucketOf(long id) {
        int offset = (int) ((id - 1L) % 100L);
        int running = 0;
        for (int bucket = 0; bucket < AGE_MIX_BUCKETS.length; bucket++) {
            running += AGE_MIX_BUCKETS[bucket];
            if (offset < running) {
                return bucket;
            }
        }
        throw new IllegalStateException("the age mixture does not cover a hundred identities");
    }

    /** A representative completed age inside one dated bucket; unused for the undated bucket. */
    static long representativeAgeYears(int bucket) {
        return switch (bucket) {
            case 0, 1 -> 0L;
            case 2 -> 7L;
            case 3 -> 30L;
            case 4 -> 50L;
            case 5 -> 65L;
            default -> 80L;
        };
    }

    /**
     * A biological classification that makes every canonical spouse link a pair the model can read.
     *
     * <p><b>Without a rule like this the combined boundary is a lie about fertility.</b> The
     * detailed mixture leaves the classification empty, and fertility V1 will not conceive for a
     * pair whose biology it does not know — so a boundary measured on it reports a scan and no
     * births, and a reader concludes the birth batch is free. The fixture's links run from an id that
     * is 2 modulo 5 to the id above it, so the two slots that meet in a pair are given opposite
     * classifications and every linked pair is one the rule can act on.
     */
    static BiologicalSex pairCompatibleSex(long id) {
        long slot = id % 10L;
        if (slot == 2L) {
            return BiologicalSex.FEMALE;
        }
        if (slot == 7L) {
            return BiologicalSex.MALE;
        }
        return id % 2L == 0L ? BiologicalSex.FEMALE : BiologicalSex.MALE;
    }

    /** The detailed mixture with nobody householded: what unrepresented identities would cost. */
    static Lists detailedWithoutHouseholds(int size) {
        List<Settlement> settlements = settlements(size, 0L);
        List<Person> unhouseholded = new ArrayList<>(size);
        for (Person person : detailedPeople(size)) {
            unhouseholded.add(person.location() instanceof PersonLocation.AtHome
                    ? new Person(person.id(), person.name(), person.settlementId(), person.alive(),
                            person.projectionEpoch(), person.projectionActive(), person.parents(),
                            person.canonicalSpouse(), person.birthAt(), PersonLocation.atSettlement(),
                            person.occupation(), person.biologicalSex())
                    : person);
        }
        List<Person> people = List.copyOf(unhouseholded);
        // The workplaces stay: an identity holding an occupation at a building is not a household
        // fact, and dropping them would make this variant a different population rather than the
        // same population with nobody householded.
        return new Lists(settlements, people, List.of(), workplaceBuildings(settlements.size()),
                history(settlements, people));
    }

    /**
     * One settlement per {@link #PEOPLE_PER_SETTLEMENT} identities, each with a population equal to
     * the living people it holds and, when asked, FOOD enough for every one of them.
     */
    static List<Settlement> settlements(int people, long foodPerLivingPerson) {
        int count = settlementCount(people);
        List<Settlement> settlements = new ArrayList<>(count);
        for (int index = 1; index <= count; index++) {
            long living = livingIn(index, people);
            settlements.add(new Settlement(SettlementId.of(index), "Settlement " + index,
                    SimulationTime.of(100L + index), WorldPosition.overworld(index * 512, index * 256),
                    living, Settlement.MAX_CAPACITY, foodPerLivingPerson == 0L
                            ? ResourceLedger.EMPTY
                            : ResourceLedger.of(ResourceKind.FOOD, living * foodPerLivingPerson)));
        }
        return List.copyOf(settlements);
    }

    static int settlementCount(int people) {
        return Math.max(1, (people + PEOPLE_PER_SETTLEMENT - 1) / PEOPLE_PER_SETTLEMENT);
    }

    /** How many of settlement {@code index}'s people are living, counted from the id pattern. */
    private static long livingIn(int index, int people) {
        long first = (long) (index - 1) * PEOPLE_PER_SETTLEMENT + 1L;
        long last = Math.min(people, (long) index * PEOPLE_PER_SETTLEMENT);
        if (last < first) {
            return 0L;
        }
        long living = 0L;
        for (long offset = first; offset <= last; offset++) {
            if (offset % 5L != 0L) {
                living++;
            }
        }
        return living;
    }

    static SettlementId settlementOf(long id) {
        return SettlementId.of(((id - 1L) / PEOPLE_PER_SETTLEMENT) + 1L);
    }

    /** The realistic person mixture, as plain records in creation order. */
    static List<Person> detailedPeople(int size) {
        List<Person> people = new ArrayList<>(size);
        long homeBuildings = (long) HOUSEHOLDS_PER_SETTLEMENT * settlementCount(size);
        for (long id = 1L; id <= size; id++) {
            SettlementId settlement = settlementOf(id);
            boolean alive = id % 5L != 0L;
            boolean householded = alive && id % 4L != 0L;
            boolean knownBirth = id % 3L != 0L;

            List<PersonId> parents = List.of();
            if (knownBirth && id > 3L && id % 8L == 0L) {
                parents = List.of(PersonId.of(id - 2L), PersonId.of(id - 3L));
            } else if (knownBirth && id > 3L && id % 4L == 0L) {
                parents = List.of(PersonId.of(id - 1L));
            }
            Optional<PersonId> spouse = alive && id % 5L == 2L && id + 1L <= size
                    ? Optional.of(PersonId.of(id + 1L))
                    : Optional.empty();

            BuildingId workplace = null;
            Occupation occupation = Occupation.UNASSIGNED;
            if (alive && id % 3L == 0L) {
                if (id % 15L == 3L) {
                    workplace = BuildingId.of(homeBuildings + settlement.value());
                    occupation = Occupation.laborer(workplace);
                } else {
                    occupation = id % 2L == 0L ? Occupation.laborer() : Occupation.craftsman();
                }
            }

            PersonLocation location = PersonLocation.atSettlement();
            if (householded && id % 8L == 1L) {
                location = PersonLocation.atHome(householdOf(id));
            } else if (workplace != null) {
                location = PersonLocation.atWork();
            }

            people.add(new Person(PersonId.of(id), name(id), settlement, alive, 0L, false, parents,
                    spouse, knownBirth ? Optional.of(SimulationTime.of(id)) : Optional.empty(),
                    location, occupation));
        }
        return List.copyOf(people);
    }

    private static String name(long id) {
        return GIVEN[(int) (id % GIVEN.length)]
                + " " + FAMILY[(int) ((id / GIVEN.length) % FAMILY.length)];
    }

    /**
     * The household a householded person belongs to, as a closed form over the id pattern.
     *
     * <p>Ids are grouped in 240-person settlements, and within one settlement the householded living
     * people are offsets 1 to 240 that are neither divisible by four nor by five. That pattern
     * repeats every 20 offsets with 12 householded people in it, so the count of them up to an
     * offset is arithmetic and the household is their position in fours. Household ids are numbered
     * settlement by settlement, so they are unique, contiguous and never straddle a settlement.
     */
    static HouseholdId householdOf(long id) {
        long settlement = settlementOf(id).value();
        int offset = (int) ((id - 1L) % PEOPLE_PER_SETTLEMENT) + 1;
        int householdedBefore = HOUSEHOLDED_BY_OFFSET[offset];
        long local = (householdedBefore - 1L) / PEOPLE_PER_HOUSEHOLD + 1L;
        return HouseholdId.of((settlement - 1L) * HOUSEHOLDS_PER_SETTLEMENT + local);
    }

    private static int[] householdedByOffset() {
        int[] counts = new int[PEOPLE_PER_SETTLEMENT + 1];
        for (int offset = 1; offset <= PEOPLE_PER_SETTLEMENT; offset++) {
            boolean householded = offset % 4 != 0 && offset % 5 != 0;
            counts[offset] = counts[offset - 1] + (householded ? 1 : 0);
        }
        return counts;
    }

    /**
     * Households of up to {@link #PEOPLE_PER_HOUSEHOLD} living members, each with a home building.
     *
     * <p>Membership is read from the same rule the people were built with, so the two cannot
     * disagree; {@code Households.restore} and the {@code SimulationData} cross-check both refuse a
     * fixture where they do, which is why nothing here checks it again.
     */
    static List<Household> households(List<Person> people) {
        // Household ids are monotonic in id, so members arrive grouped and the last one added is the
        // only household a member can belong to. Scanning for it instead would make the fixture
        // quadratic and the measurement depend on how it was built.
        List<HouseholdId> order = new ArrayList<>();
        List<List<PersonId>> members = new ArrayList<>();
        for (Person person : people) {
            if (!person.alive() || person.id().value() % 4L == 0L) {
                continue;
            }
            HouseholdId household = householdOf(person.id().value());
            if (order.isEmpty() || !order.get(order.size() - 1).equals(household)) {
                order.add(household);
                members.add(new ArrayList<>(PEOPLE_PER_HOUSEHOLD));
            }
            members.get(members.size() - 1).add(person.id());
        }
        List<Household> households = new ArrayList<>(order.size());
        for (int index = 0; index < order.size(); index++) {
            List<PersonId> householdMembers = List.copyOf(members.get(index));
            households.add(new Household(order.get(index),
                    settlementOf(householdMembers.get(0).value()), householdMembers,
                    Optional.of(BuildingId.of(order.get(index).value()))));
        }
        return List.copyOf(households);
    }

    /**
     * One home building per household, then one workplace per settlement, all fully built so the
     * construction pass has nothing to advance but everything to scan.
     */
    static List<Building> buildings(int settlements, List<Household> households) {
        List<Building> buildings = new ArrayList<>(households.size() + settlements);
        for (Household household : households) {
            buildings.add(hall(household.id().value(), household.settlementId()));
        }
        buildings.addAll(workplaceBuildings(settlements));
        return List.copyOf(buildings);
    }

    /**
     * One workplace per settlement, numbered above every home id.
     *
     * <p>Above the highest home id — the last settlement's last household — and not above the number
     * of households, because a partial final settlement has used id space that its household count
     * does not reach. The two numbers differ by less than a settlement, which is exactly the kind of
     * gap that lets one identity's workplace collide with another's home.
     */
    static List<Building> workplaceBuildings(int settlements) {
        long homeIds = (long) HOUSEHOLDS_PER_SETTLEMENT * settlements;
        List<Building> workplaces = new ArrayList<>(settlements);
        for (int index = 1; index <= settlements; index++) {
            workplaces.add(hall(homeIds + index, SettlementId.of(index)));
        }
        return List.copyOf(workplaces);
    }

    private static Building hall(long id, SettlementId settlement) {
        return new Building(BuildingId.of(id), BuildingType.HALL, settlement,
                WorldPosition.overworld((int) (id % 4_096L) * 10, (int) (id / 4_096L) * 10), 64,
                new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                BuildingProjection.notStarted());
    }

    /**
     * A founding fact per settlement and a birth fact per known birth, in time order.
     *
     * <p>Each birth fact carries its own person value rather than the instance in the people list,
     * because that is what a real file holds: the codec decodes the two lists separately. Equality
     * still holds — {@code SimulationData} checks the fact's time against the person's and
     * {@code WorldHistory.restore} checks the order — so a fixture that got either wrong fails at
     * construction rather than being measured.
     *
     * <p>Only living people get one, because a {@code PersonBorn} fact refuses a dead newborn: the
     * fact is the record of a birth, and a person who died afterwards keeps only that record, not a
     * second one.
     */
    static List<HistoricalFact> history(List<Settlement> settlements, List<Person> people) {
        List<HistoricalFact> facts = new ArrayList<>(settlements.size() + people.size());
        for (Settlement settlement : settlements) {
            facts.add(new SettlementFounded(settlement.foundedAt(), settlement));
        }
        for (Person person : people) {
            if (person.alive()) {
                person.birthAt()
                        .ifPresent(birth -> facts.add(new PersonBorn(birth, snapshotOf(person))));
            }
        }
        facts.sort(Comparator.comparingLong(fact -> fact.at().tick()));
        return List.copyOf(facts);
    }

    /** An equal but distinct person value, as a second decode of the same record would produce. */
    static Person snapshotOf(Person person) {
        return new Person(person.id(), person.name(), person.settlementId(), person.alive(),
                person.projectionEpoch(), person.projectionActive(), person.parents(),
                person.canonicalSpouse(), person.birthAt(), person.location(), person.occupation(), person.biologicalSex());
    }

    /** The persisted document for these lists, built and validated exactly as the save path builds it. */
    static SimulationData data(Lists lists) {
        return new SimulationData(SimulationData.CURRENT_VERSION, DOCUMENT_TICK, SEED,
                lists.settlements(), lists.people(), lists.buildings(), lists.households(),
                lists.history());
    }

    /** The real load path: every collection restored from the persisted lists, in the order used live. */
    static World world(Lists lists) {
        return new World(Settlements.restore(lists.settlements()), Persons.restore(lists.people()),
                Buildings.restore(lists.buildings()), Households.restore(lists.households()),
                WorldHistory.restore(lists.history()));
    }

    /**
     * Builds one size and prints its retained heap, for the heap-capacity figures.
     *
     * <p>Run by hand at a chosen {@code -Xmx}; the committed harness uses the performance task's
     * four-gigabyte heap, and this is how the same fixture answers "how much heap does N identities
     * need" on a smaller one. It reads the world afterwards so the measurement cannot be an artefact
     * of a fixture that was optimized away, and any {@code OutOfMemoryError} is left to propagate so
     * a shell loop can read the ceiling from the exit status.
     */
    public static void main(String[] arguments) {
        int size = Integer.parseInt(arguments[0]);
        long maxHeap = Runtime.getRuntime().maxMemory();
        long before = usedHeapAfterGc();
        Lists lists = detailed(size, 3L);
        World world = world(lists);
        long after = usedHeapAfterGc();
        System.out.printf("identity-heap maxHeap=%.0fMiB size=%d before=%.1fMiB after=%.1fMiB "
                        + "delta=%.1fMiB perIdentity=%.0fB people=%d households=%d buildings=%d "
                        + "facts=%d%n",
                maxHeap / (1024.0 * 1024.0), size, before / (1024.0 * 1024.0),
                after / (1024.0 * 1024.0), (after - before) / (1024.0 * 1024.0),
                (double) (after - before) / size, world.people(), lists.households().size(),
                lists.buildings().size(), lists.history().size());
    }

    /** Used heap after settling the heap, which is the only process-level footprint a test can read. */
    static long usedHeapAfterGc() {
        for (int attempt = 0; attempt < 3; attempt++) {
            System.gc();
            try {
                Thread.sleep(20L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }
}
