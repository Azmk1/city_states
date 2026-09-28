package com.citystates.neoforge.persistence;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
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
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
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
 * The world behind the save-pipeline measurements: a realistic identity mixture, built as persisted
 * lists, put through the real restore path, and handed to the real codec.
 *
 * <p><b>What "realistic" means, and why it is restated here.</b> The mixture rules are the core
 * fixture's — one in five identities dead, three quarters of the living householded four to a
 * household with a home building, two thirds with a known birth and a birth fact carrying its own
 * person snapshot for the living among them, a third of the living holding an occupation with a
 * fifth of those at a workplace, a fifth in a spouse pair and a quarter of the known-birth people
 * naming a parent. They are the rules that decide the <i>bytes</i>, which is what this harness is
 * about: a document of minimal records would measure a world nobody has. The core's own fixture is
 * package-private inside the core's performance source set, and a codec cannot be exercised from the
 * core at all, so the rules are restated rather than shared. The pipeline figures below are
 * cross-checked against the core's dirty-count figures in {@code docs/PERFORMANCE.md}; a drift
 * between the two fixtures would show up there as a disagreement between bytes and counts.
 *
 * <p>Settlements hold {@link #PEOPLE_PER_SETTLEMENT} identities, which is the model's own maximum
 * subsistence capacity and therefore the largest a real settlement could hold. It is a real ceiling
 * rather than a convenience: the alternative, one settlement holding everybody, would be a document
 * no world can produce, and the per-settlement records are part of what a snapshot costs.
 */
final class SavePipelineFixture {

    /** {@code Settlement.MAX_CAPACITY}: the largest population a settlement in this model can sustain. */
    static final int PEOPLE_PER_SETTLEMENT = 500;

    static final int PEOPLE_PER_HOUSEHOLD = 4;

    /** Three quarters of a full settlement's living people, four to a household. */
    static final int HOUSEHOLDS_PER_SETTLEMENT = 75;

    /** The clock every document is written at: past every founding and birth below. */
    static final long TICK = 20_000_000L;

    private static final String[] GIVEN = {"Aulus", "Berta", "Caius", "Drusilla", "Egnatius",
            "Fausta", "Gaius", "Hortensia", "Iulus", "Livia", "Marcus", "Numerius"};

    private static final String[] FAMILY = {"Verus", "Maximus", "Longinus", "Cato", "Varro",
            "Rufus", "Gallus", "Priscus", "Severus", "Nerva", "Tullus", "Vibius"};

    /** How many of the first {@code r} offsets in a settlement are householded living people. */
    private static final int[] HOUSEHOLDED_BY_OFFSET = householdedByOffset();

    private SavePipelineFixture() {
    }

    /**
     * The persisted lists, as one value, so a harness can measure building the document from them and
     * restoring from it separately. Nothing here is copied: the lists are immutable, which is what the
     * save path relies on.
     */
    record World(List<Settlement> settlements, List<Person> people, List<Building> buildings,
            List<Household> households, List<HistoricalFact> history) {

        /**
         * The document a save hands to the codec, built and cross-validated exactly as the save path
         * builds it. Constructing this is itself a measured stage: it is where every cross-reference
         * between people, households, buildings and history is checked.
         */
        SimulationData document() {
            return new SimulationData(SimulationData.CURRENT_VERSION, TICK, SimulationData.DEFAULT_SEED,
                    settlements, people, buildings, households, history);
        }

        int peopleCount() {
            return people.size();
        }

        int records() {
            return settlements.size() + people.size() + buildings.size() + households.size()
                    + history.size();
        }
    }

    /** The whole world for a number of identities. */
    static World world(int people) {
        List<Settlement> settlements = settlements(people);
        List<Person> residents = people(people);
        List<Household> households = households(residents);
        List<Building> buildings = buildings(settlements.size(), households);
        return new World(settlements, residents, buildings, households, history(settlements, residents));
    }

    static int settlementCount(int people) {
        return Math.max(1, (people + PEOPLE_PER_SETTLEMENT - 1) / PEOPLE_PER_SETTLEMENT);
    }

    static SettlementId settlementOf(long id) {
        return SettlementId.of(((id - 1L) / PEOPLE_PER_SETTLEMENT) + 1L);
    }

    /** One settlement per {@link #PEOPLE_PER_SETTLEMENT} identities, each holding FOOD for its people. */
    static List<Settlement> settlements(int people) {
        List<Settlement> settlements = new ArrayList<>(settlementCount(people));
        for (int index = 1; index <= settlementCount(people); index++) {
            long living = livingIn(index, people);
            settlements.add(new Settlement(SettlementId.of(index), "Settlement " + index,
                    SimulationTime.of(100L + index), WorldPosition.overworld(index * 512, index * 256),
                    living, PEOPLE_PER_SETTLEMENT,
                    ResourceLedger.of(ResourceKind.FOOD, living * 3L)));
        }
        return List.copyOf(settlements);
    }

    /** How many of one settlement's identities are living, counted from the id pattern. */
    private static long livingIn(int index, int people) {
        long first = (long) (index - 1) * PEOPLE_PER_SETTLEMENT + 1L;
        long last = Math.min(people, (long) index * PEOPLE_PER_SETTLEMENT);
        long living = 0L;
        for (long id = first; id <= last; id++) {
            if (id % 5L != 0L) {
                living++;
            }
        }
        return living;
    }

    /** The realistic person mixture, as plain records in creation order. */
    static List<Person> people(int size) {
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
     * <p>Within a settlement the householded living people are the offsets that are neither divisible
     * by four nor by five, and their position in fours is their household. Household ids are numbered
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
     * disagree; {@code Households.restore} and the document constructor both refuse a fixture where
     * they do, which is why nothing here checks it again.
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
     * One home building per household, then one workplace per settlement, all fully built so a
     * snapshot carries finished construction rather than a half-built world.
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
     * <p>Above the highest home id rather than above the number of households, because a partial
     * final settlement has used id space its household count does not reach. The two numbers differ
     * by less than a settlement, which is exactly the gap that would let one identity's workplace
     * collide with another's home.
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
     * A founding fact per settlement and a birth fact per living known birth, in time order.
     *
     * <p>Each birth fact carries its own person value rather than the instance in the people list,
     * because that is what a real file holds: the codec decodes the two lists separately, so a
     * snapshot's history is a second copy of every newborn. Only living people get one, because a
     * {@code PersonBorn} fact refuses a dead newborn.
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

    /** The real load path: every family restored from the persisted lists, in the order used live. */
    static void restore(World world) {
        Settlements settlements = Settlements.restore(world.settlements());
        Persons persons = Persons.restore(world.people());
        Buildings buildings = Buildings.restore(world.buildings());
        Households households = Households.restore(world.households());
        WorldHistory history = WorldHistory.restore(world.history());
        // Read so the restore cannot be optimised away by a just-in-time compiler that decides the
        // result is unused; the counts are the assertion that the world really was rebuilt.
        if (settlements.size() + persons.size() + buildings.size() + households.size() + history.size()
                <= 0) {
            throw new AssertionError("a restored world must hold something");
        }
    }
}
