package com.citystates.simulation.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.EndedPair;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SimulationDataMigrationsTest {

    @Test
    void currentVersionPassesThroughUnchanged() {
        SimulationData data = new SimulationData(
                SimulationData.CURRENT_VERSION, 4321L, 98765L, List.of(), List.of());

        assertEquals(data, SimulationDataMigrations.migrate(data));
    }

    @Test
    void migratesVersionOneAllTheWayToTheCurrentVersion() {
        SimulationData migrated = SimulationDataMigrations.migrate(new SimulationData(1, 5000L, SimulationData.DEFAULT_SEED, List.of(), List.of()));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(5000L, migrated.tick());
        assertTrue(migrated.settlements().isEmpty());
        assertTrue(migrated.history().isEmpty());
    }

    /**
     * A world that had settlements before history existed keeps them, and keeps <b>no</b> historical
     * facts. The founding time of each settlement is known and a fact could be reconstructed from
     * it; manufacturing one would be writing history that was never recorded.
     */
    @Test
    void migratesVersionTwoKeepingSettlementsAndInventingNoHistory() {
        List<Settlement> settlements = List.of(settlement(1L, "Aquileia", 1200L), settlement(2L, "Ravenna", 3600L));
        SimulationData migrated = SimulationDataMigrations.migrate(new SimulationData(2, 4800L, SimulationData.DEFAULT_SEED, settlements, List.of()));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(settlements, migrated.settlements());
        assertTrue(migrated.history().isEmpty());
    }

    /**
     * A v3 world becomes a v7 world with everything it already had. The 3→4, 4→5, 5→6 and 6→7
     * steps stamp the version and nothing else — the population and capacity baselines are applied
     * while the document is decoded, not manufactured here, and no history is back-filled.
     */
    @Test
    void migratesVersionThreeStampingTheVersionAndAddingNothing() {
        List<Settlement> settlements = List.of(settlement(1L, "Aquileia", 1200L));
        SimulationData versionThree = new SimulationData(3, 4800L, SimulationData.DEFAULT_SEED, settlements, List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionThree);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(settlements, migrated.settlements());
        assertTrue(migrated.history().isEmpty(), "migrating must not invent historical facts");
    }

    /**
     * A v4 world becomes a v7 world with its population and capacity intact. The later steps
     * stamp the version and nothing else — the capacity baseline is applied while the document is
     * decoded, not manufactured here, and no history is back-filled.
     */
    @Test
    void migratesVersionFourStampingTheVersionAndAddingNothing() {
        List<Settlement> settlements = List.of(settlementWithPopulation(1L, "Aquileia", 1200L, 137L));
        SimulationData versionFour = new SimulationData(4, 4800L, SimulationData.DEFAULT_SEED, settlements, List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionFour);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(settlements, migrated.settlements());
        assertEquals(137L, migrated.settlements().get(0).population());
        assertTrue(migrated.history().isEmpty(), "migrating must not invent historical facts");
    }

    @Test
    void migratesVersionSixAddingNoPeopleThatNeverExisted() {
        List<Settlement> settlements = List.of(settlementWithPopulation(1L, "Aquileia", 1200L, 137L));
        SimulationData versionSix = new SimulationData(
                6, 4800L, 4242L, settlements, List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionSix);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(4242L, migrated.seed());
        assertEquals(settlements, migrated.settlements());
        assertTrue(migrated.people().isEmpty(), "migration must not invent people");
    }

    @Test
    void migratesVersionSevenKeepingLivingPeopleAliveWithoutInventingDeath() {
        List<Settlement> settlements = List.of(settlementWithPopulation(1L, "Aquileia", 1200L, 137L));
        Person living = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), 3L, true);
        SimulationData versionSeven = new SimulationData(
                7, 4800L, 4242L, settlements, List.of(living), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionSeven);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(List.of(living), migrated.people());
        assertTrue(migrated.people().get(0).alive());
        assertTrue(migrated.history().isEmpty(), "migration must not invent a death fact");
    }

    /**
     * A v8 world becomes a current world with everything it had and no buildings at all.
     *
     * <p>A world written before logical buildings existed has nothing to migrate but its version
     * number. Stamping anything else here would fabricate a building, a settlement's built
     * structures, or projection progress nobody ever recorded — the same "never invent data" rule
     * that keeps a founding history from being reconstructed applies exactly as much to a city.
     */
    @Test
    void migratesVersionEightInventingNoBuildingsThatNeverExisted() {
        List<Settlement> settlements = List.of(settlementWithPopulation(1L, "Aquileia", 1200L, 137L));
        Person living = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), 3L, true);
        SimulationData versionEight = new SimulationData(
                8, 4800L, 4242L, settlements, List.of(living), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionEight);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(4242L, migrated.seed());
        assertEquals(settlements, migrated.settlements());
        assertEquals(List.of(living), migrated.people());
        assertTrue(migrated.buildings().isEmpty(), "migration must not invent buildings");
    }

    /**
     * A v10 world keeps everything it had and gains no households at all.
     *
     * <p>A household is something that was recorded, never something that can be deduced. Every
     * person in an upgraded world shares a settlement with every other person in it, and turning
     * that into a household — one household per settlement, or one per person, or any other rule —
     * would be inventing a domestic arrangement nobody ever recorded. So the list arrives empty, and
     * a world that has people, buildings and progress keeps all three exactly as they were.
     */
    @Test
    void migratesVersionTenInventingNoHouseholdsThatNeverExisted() {
        List<Settlement> settlements = List.of(settlementWithPopulation(1L, "Aquileia", 1200L, 137L));
        Person lucia = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), 2L, false);
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70, new Construction(1L, 3L),
                BuildingProjection.notStarted());
        SimulationData versionTen = new SimulationData(
                10, 4800L, 4242L, settlements, List.of(lucia), List.of(hall), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionTen);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(List.of(lucia), migrated.people(), "people are carried forward untouched");
        assertEquals(List.of(hall), migrated.buildings(), "buildings are carried forward untouched");
        assertTrue(migrated.households().isEmpty(), "migration must not invent households");
    }

    /**
     * The v5-to-v6 link: a v5 world keeps its settlements and capacities intact and takes the one
     * documented legacy seed; the following steps then carry those people-free worlds
     * forward without manufacturing people or buildings.
     *
     * <p>The seed policy is the interesting part. A v5 file predates randomness, so there is nothing
     * in it to recover a seed from, and inventing one per world from its clock or contents would be
     * exactly the wall-clock dependence the seed exists to prevent. So every seedless world — every
     * upgraded world and every brand new one — takes the same fixed constant, and the value is
     * asserted here so that changing the policy is a visible, deliberate edit.
     */
    @Test
    void migratesVersionElevenWithoutManufacturingKinshipAndCarriesAllOtherState() {
        Settlement settlement = settlementWithPopulation(1L, "Aquileia", 1200L, 137L);
        Person parent = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), 2L, false);
        Person child = new Person(PersonId.of(2L), "Marco", SettlementId.of(1L), 0L, false);
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70, new Construction(1L, 3L),
                BuildingProjection.notStarted());
        SimulationData versionEleven = new SimulationData(11, 4800L, 4242L,
                List.of(settlement), List.of(parent, child), List.of(hall), List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionEleven);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(versionEleven.tick(), migrated.tick());
        assertEquals(versionEleven.seed(), migrated.seed());
        assertEquals(versionEleven.settlements(), migrated.settlements());
        assertEquals(versionEleven.people(), migrated.people());
        assertEquals(versionEleven.buildings(), migrated.buildings());
        assertEquals(versionEleven.households(), migrated.households());
        assertEquals(versionEleven.history(), migrated.history());
        assertTrue(migrated.people().stream().allMatch(person -> person.parents().isEmpty()
                && person.canonicalSpouse().isEmpty() && person.birthAt().isEmpty()),
                "old saves acquire no fabricated kinship and no fabricated birth time");
    }

    /**
     * The v12-to-v13 link: a v12 world keeps every recorded kinship fact and gains no birth time.
     *
     * <p>A birth time is not recoverable from an older file. The world's start, a settlement's
     * founding and a person's creation tick are all knowable facts, and none of them is a birth:
     * using any of them would put a confidently wrong age on a person whose birth was never
     * recorded. So absence is carried forward as "unknown" rather than defaulted.
     */
    @Test
    void migratesVersionTwelveKeepingKinshipExactlyAndInventingNoBirthTime() {
        Settlement settlement = settlementWithPopulation(1L, "Aquileia", 1200L, 137L);
        Person parent = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), true, 2L, false,
                List.of(), Optional.of(PersonId.of(2L)));
        Person child = new Person(PersonId.of(2L), "Marco", SettlementId.of(1L), true, 0L, false,
                List.of(PersonId.of(1L)), Optional.empty());
        SimulationData versionTwelve = new SimulationData(12, 4800L, 4242L, List.of(settlement),
                List.of(parent, child), List.of(), List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionTwelve);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(versionTwelve.tick(), migrated.tick());
        assertEquals(versionTwelve.settlements(), migrated.settlements());
        assertEquals(List.of(parent, child), migrated.people(),
                "every persisted kinship fact is carried forward exactly");
        assertEquals(Optional.of(PersonId.of(2L)), migrated.people().get(0).canonicalSpouse());
        assertEquals(List.of(PersonId.of(1L)), migrated.people().get(1).parents());
        assertTrue(migrated.people().stream().allMatch(person -> person.birthAt().isEmpty()),
                "no birth time is manufactured for people who never had one");
    }

    /**
     * The v13-to-v14 link: a v13 world keeps every birth time it had and gains no birth facts.
     *
     * <p>A known birth time is a timestamp, not evidence that the system recorded a birth. The
     * temporal slice stored one, but nothing wrote a fact when it was set, so a pre-schema-14 world
     * must not suddenly claim to remember an event it never recorded — see
     * {@code docs/adr/0017-birth-transaction.md}.
     */
    @Test
    void migratesVersionThirteenKeepingBirthTimesAndInventingNoBirthFacts() {
        Settlement settlement = settlementWithPopulation(1L, "Aquileia", 1200L, 137L);
        Person born = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(400L)));
        Person mother = new Person(PersonId.of(2L), "Marco", SettlementId.of(1L), true, 0L, false);
        SimulationData versionThirteen = new SimulationData(13, 4800L, 4242L, List.of(settlement),
                List.of(born, mother), List.of(), List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionThirteen);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(Optional.of(SimulationTime.of(400L)), migrated.people().get(0).birthAt(),
                "a known birth time is carried forward, not discarded");
        assertEquals(List.of(born, mother), migrated.people());
        assertTrue(migrated.history().isEmpty(),
                "a timestamp predating the fact type is not a recorded birth");
    }

    /**
     * A v14 record has settlement affiliation but no semantic location. Its exact settlements,
     * household/building relations, kinship, known birth times and history are retained, while each
     * person is honestly located only at their existing settlement; household homes do not invent
     * historical residence.
     */
    @Test
    void migratesVersionFourteenWithSettlementLocationsAndAllOtherStateUnchanged() {
        Settlement settlement = settlementWithPopulation(1L, "Aquileia", 1200L, 137L);
        Person first = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), true, 2L, false,
                List.of(), Optional.of(PersonId.of(2L)), Optional.of(SimulationTime.of(400L)));
        Person second = new Person(PersonId.of(2L), "Marco", SettlementId.of(1L), true, 0L, false,
                List.of(PersonId.of(1L)), Optional.empty(), Optional.empty());
        Building home = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70,
                new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                BuildingProjection.notStarted());
        Household household = new Household(HouseholdId.of(1L),
                SettlementId.of(1L), List.of(first.id(), second.id()), Optional.of(home.id()));
        SimulationData versionFourteen = new SimulationData(14, 4800L, 4242L,
                List.of(settlement), List.of(first, second), List.of(home), List.of(household), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionFourteen);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(versionFourteen.tick(), migrated.tick());
        assertEquals(versionFourteen.seed(), migrated.seed());
        assertEquals(versionFourteen.settlements(), migrated.settlements());
        assertEquals(versionFourteen.buildings(), migrated.buildings());
        assertEquals(versionFourteen.households(), migrated.households());
        assertEquals(versionFourteen.history(), migrated.history());
        assertEquals(List.of(first.id(), second.id()), migrated.people().stream().map(Person::id).toList());
        assertTrue(migrated.people().stream().allMatch(person ->
                person.location().equals(PersonLocation.atSettlement())));
        assertTrue(migrated.people().stream().noneMatch(person ->
                person.location() instanceof PersonLocation.AtHome));
        assertEquals(first.parents(), migrated.people().get(0).parents());
        assertEquals(first.canonicalSpouse(), migrated.people().get(0).canonicalSpouse());
        assertEquals(first.birthAt(), migrated.people().get(0).birthAt());
        // Schema 16 adds occupation, and a v14 file cannot say who worked where. This household has
        // a home, which is exactly the kind of evidence that must not be read as employment.
        assertTrue(migrated.people().stream().allMatch(person ->
                person.occupation().equals(Occupation.unassigned())), "nobody is given a job by a migration");
        assertTrue(migrated.people().stream().allMatch(person ->
                person.occupation().workplace().isEmpty()), "no workplace is invented");
    }

    /**
     * Schema 15 to 16: the step exists, it stamps, and it changes nothing else.
     *
     * <p>Separate from the v14 case above because that one is about two defaultings at once. Here the
     * person already carries a semantic location, and the only question is what an occupation column
     * that did not exist can honestly become: the answer is unassigned, with no workplace and no
     * history.
     */
    @Test
    void migratesVersionFifteenLeavingEveryOccupationUnassigned() {
        Person person = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), true, 1L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(400L)));
        SimulationData versionFifteen = new SimulationData(15, 4800L, 4242L,
                List.of(settlementWithPopulation(1L, "Aquileia", 1200L, 137L)),
                List.of(person), List.of(), List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionFifteen);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(Occupation.unassigned(), migrated.people().get(0).occupation());
        assertEquals(PersonLocation.atSettlement(), migrated.people().get(0).location());
        assertEquals(4800L, migrated.tick());
        assertEquals(4242L, migrated.seed());
        assertTrue(migrated.history().isEmpty(), "migrating must not invent employment history");
    }

    /**
     * Schema 16 to 17: a person who already had a job and a home is still exactly where they were.
     *
     * <p>This is the migration that could most easily have invented something. A v16 world knows who
     * is employed, and a daily routine that exists in the new build would put its workers at work on
     * the next boundary — but the file records what somebody was, not when, so the only honest step
     * stamps the version. In particular a person whose location was already AT_HOME stays at home
     * rather than being moved to the workplace their occupation happens to name, which would be a
     * commute that never happened.
     */
    @Test
    void migratesVersionSixteenLeavingEveryLocationWhereItWas() {
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70, new Construction(1L, 3L),
                BuildingProjection.notStarted());
        Person resident = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), true, 1L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(400L)),
                PersonLocation.atHome(HouseholdId.of(1L)), Occupation.laborer(BuildingId.of(1L)));
        Household household = new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(PersonId.of(1L)), Optional.of(BuildingId.of(1L)));
        SimulationData versionSixteen = new SimulationData(16, 4800L, 4242L,
                List.of(settlementWithPopulation(1L, "Aquileia", 1200L, 137L)),
                List.of(resident), List.of(hall), List.of(household), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionSixteen);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(PersonLocation.atHome(HouseholdId.of(1L)), migrated.people().get(0).location(),
                "a schema 16 person's location is kept, not advanced to the workplace");
        assertEquals(Occupation.laborer(BuildingId.of(1L)), migrated.people().get(0).occupation(),
                "and the occupation that makes a work location possible is carried forward unchanged");
        assertEquals(List.of(household), migrated.households());
        assertEquals(List.of(hall), migrated.buildings());
        assertTrue(migrated.history().isEmpty(), "migrating must not invent a commute or a shift");
    }

    @Test
    void migratesVersionSeventeenGivingEverySettlementAnEmptyLedger() {
        // The invariant: a settlement that predates resource accounting is given no resources, and
        // is given them for the one reason a stockpile cannot be reconstructed — nobody counted one.
        // Everything else the file knows about the settlement is carried forward untouched, and the
        // full fixture below is chosen so that each tempting inference has something to infer from.
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70, new Construction(1L, 3L),
                BuildingProjection.notStarted());
        Person worker = new Person(PersonId.of(1L), "Aulus", SettlementId.of(1L), true, 1L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(400L)),
                PersonLocation.atWork(), Occupation.laborer(BuildingId.of(1L)));
        Household household = new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(PersonId.of(1L)), Optional.of(BuildingId.of(1L)));
        Settlement thriving = settlementWithPopulation(1L, "Aquileia", 1200L, 137L);
        SimulationData versionSeventeen = new SimulationData(17, 48_000L, 4242L, List.of(thriving),
                List.of(worker), List.of(hall), List.of(household),
                List.of(new SettlementFounded(SimulationTime.of(1200L), thriving)));

        SimulationData migrated = SimulationDataMigrations.migrate(versionSeventeen);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion(),
                "migrating from 17 runs the empty-ledger step, the food-security step, the"
                        + " shortage-episode step, the biological-classification step, the"
                        + " optional-human-name step, the optional-settlement-name step and the"
                        + " pair-archiving step, so the file lands on the current schema rather than on"
                        + " the one this test names");
        Settlement carried = migrated.settlements().get(0);
        assertTrue(carried.resources().isEmpty(),
                "137 people, capacity 200, a hall, a labourer with a workplace, a household and 48000"
                        + " ticks of history are still not a count of anything anybody held");
        assertEquals(137L, carried.population(), "and nothing else about the settlement is lost");
        assertEquals(List.of(worker), migrated.people());
        assertEquals(List.of(hall), migrated.buildings());
        assertEquals(List.of(household), migrated.households());
        assertEquals(1, migrated.history().size(),
                "migrating adds no resource fact, and loses the founding fact it was given");
    }

    @Test
    void migratesVersionEighteenLeavingEveryHouseholdUnobserved() {
        // The invariant: a household that predates food-security memory has none, and the migration
        // invents nothing to fill the gap. Yesterday's demand and yesterday's allocation are not
        // derivable from the current ledger, from the settlement's food, or from anything else a
        // file can say — and a streak of zero is a true statement rather than a convenient one.
        //
        // The fixture is chosen so that inferring would be easy: a stocked settlement whose food
        // would "explain" a partial day, and a household with enough members to have had a demand.
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70, new Construction(1L, 3L),
                BuildingProjection.notStarted());
        Person adult = new Person(PersonId.of(1L), "Aulus", SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.unassigned());
        Person child = new Person(PersonId.of(2L), "Vibia", SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.unassigned());
        Household household = new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(PersonId.of(1L), PersonId.of(2L)), Optional.of(BuildingId.of(1L)));
        Settlement stocked = new Settlement(SettlementId.of(1L), "Aquileia",
                SimulationTime.of(1200L), WorldPosition.overworld(0, 0), 2L, 200L,
                ResourceLedger.of(ResourceKind.FOOD, 900L));
        SimulationData versionEighteen = new SimulationData(18, 48_000L, 4242L, List.of(stocked),
                List.of(adult, child), List.of(hall), List.of(household),
                List.of(new SettlementFounded(SimulationTime.of(1200L), stocked)));

        SimulationData migrated = SimulationDataMigrations.migrate(versionEighteen);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion(),
                "the chain runs to this build's schema, named so the step is findable");
        assertEquals(household, migrated.households().get(0),
                "a schema 18 household is a schema 19 household that has never had a daily"
                        + " allocation, and nothing is written on its behalf");
        assertFalse(migrated.households().get(0).foodSecurity().observed(),
                "in particular no demand and no allocation are manufactured for yesterday");
        assertEquals(0L, migrated.households().get(0).foodSecurity().consecutiveShortageDays(),
                "and a household that has never been short has a streak of zero, which is true");
        assertEquals(900L, migrated.settlements().get(0).resources().quantity(ResourceKind.FOOD),
                "a stocked settlement stays stocked; its food does not backfill a past demand");
        assertEquals(List.of(adult, child), migrated.people());
    }

    @Test
    void anInactiveSchemaNineteenHouseholdBecomesAKnownEmptyEpisode() {
        // The invariant: a household with no shortage running migrates to the same "no episode"
        // shape, and "no episode" is unambiguous there because nothing is happening. There is
        // nothing to reconstruct, so nothing has to be guessed.
        Household household = fedHousehold();
        SimulationData migrated = SimulationDataMigrations.migrate(schemaNineteen(household));

        FoodSecurity security = migrated.households().get(0).foodSecurity();
        assertFalse(security.inShortageEpisode());
        assertFalse(security.episodeSeverityKnown());
        assertEquals(Optional.empty(), security.shortageEpisode());
        assertEquals(0L, security.episodeDemand());
        assertEquals(0L, security.episodeAllocated());
        assertEquals(0L, security.episodeShortfall());
        assertEquals(household, migrated.households().get(0),
                "and the household is the very same record: a migration that stamped a version and"
                        + " carried the payload forward rewrote nothing about it");
    }

    @Test
    void anActiveSchemaNineteenShortageKeepsItsStreakAndGetsNoInventedEpisode() {
        // The whole reason this schema step is not a multiplication. A schema 19 household could
        // have a streak of five and a last day of 4/2, and the totals of the five days are simply
        // not in the file: demand changes as people are born and die, so 4*5/2*5 is a number
        // nothing ever observed. Writing it would be a migration asserting a deprivation the file
        // never recorded — and a zero would be worse, because it says the household was fed
        // nothing at all. The known half is kept exactly, and the unknown half stays unknown.
        Household household = new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(PersonId.of(1L), PersonId.of(2L)), Optional.of(BuildingId.of(1L)),
                new FoodSecurity(Optional.of(new FoodSecurity.DailyAllocation(4L, 2L)), 5L,
                        Optional.empty()));
        SimulationData migrated = SimulationDataMigrations.migrate(schemaNineteen(household));

        FoodSecurity security = migrated.households().get(0).foodSecurity();
        assertTrue(security.inShortageEpisode(), "the shortage itself is known and must survive");
        assertEquals(5L, security.consecutiveShortageDays(), "five days is five days");
        assertEquals(Optional.of(new FoodSecurity.DailyAllocation(4L, 2L)), security.lastDay(),
                "and the last day is still exactly what the file recorded");
        assertFalse(security.episodeSeverityKnown());
        assertEquals(0L, security.episodeDemand(), "not 20: a five-day episode of 4/2 is a guess");
        assertEquals(0L, security.episodeAllocated(), "and not 10 for the same reason");
    }

    @Test
    void aMigratedUnknownEpisodeIsKnownFromTheFirstDayOfTheNextOne() {
        // What the honest representation buys and what it costs, in one test. The cost is that this
        // household's current episode can never be described; the recovery is that the episode
        // after the next full day is exact from its first day, because there is no earlier portion
        // left to be missing. Multiplying the last day by the streak would have "recovered" the
        // current episode too, at the cost of asserting five days nobody measured.
        Household household = new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(PersonId.of(1L), PersonId.of(2L)), Optional.of(BuildingId.of(1L)),
                new FoodSecurity(Optional.of(new FoodSecurity.DailyAllocation(4L, 2L)), 5L,
                        Optional.empty()));
        FoodSecurity migrated = SimulationDataMigrations.migrate(schemaNineteen(household))
                .households().get(0).foodSecurity();

        FoodSecurity afterReset = migrated.afterDay(4L, 4L);
        assertFalse(afterReset.inShortageEpisode());

        FoodSecurity nextEpisode = afterReset.afterDay(6L, 3L);
        assertTrue(nextEpisode.episodeSeverityKnown());
        assertEquals(1L, nextEpisode.consecutiveShortageDays());
        assertEquals(6L, nextEpisode.episodeDemand());
        assertEquals(3L, nextEpisode.episodeAllocated());
    }

    @Test
    void anUnobservedSchemaNineteenHouseholdIsNotGivenAnEpisode() {
        // The third schema 19 shape: a household that had never completed a daily allocation. It
        // had no shortage, so it has no episode, and it must not acquire a fabricated observation
        // on the way to schema 20.
        Household household = new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(PersonId.of(1L)), Optional.of(BuildingId.of(1L)), FoodSecurity.UNOBSERVED);
        SimulationData migrated = SimulationDataMigrations.migrate(schemaNineteen(household));

        FoodSecurity security = migrated.households().get(0).foodSecurity();
        assertEquals(FoodSecurity.UNOBSERVED, security);
        assertFalse(security.observed());
        assertFalse(security.episodeSeverityKnown());
    }

    /** A schema 19 household whose last day was fully supplied, so no shortage is running. */
    private static Household fedHousehold() {
        return new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(PersonId.of(1L), PersonId.of(2L)), Optional.of(BuildingId.of(1L)),
                new FoodSecurity(Optional.of(new FoodSecurity.DailyAllocation(4L, 4L)), 0L,
                        Optional.empty()));
    }

    /**
     * One schema 19 file holding one household.
     *
     * <p>The surrounding settlements, people and buildings are carried from the schema 18 fixture
     * above, because what is under test is the household and nothing a step should touch beside it.
     */
    private static SimulationData schemaNineteen(Household household) {
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70, new Construction(1L, 3L),
                BuildingProjection.notStarted());
        Person adult = new Person(PersonId.of(1L), "Aulus", SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.unassigned());
        Person child = new Person(PersonId.of(2L), "Vibia", SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.unassigned());
        Settlement stocked = new Settlement(SettlementId.of(1L), "Aquileia",
                SimulationTime.of(1200L), WorldPosition.overworld(0, 0), 2L, 200L,
                ResourceLedger.of(ResourceKind.FOOD, 900L));
        return new SimulationData(19, 48_000L, 4242L, List.of(stocked), List.of(adult, child),
                List.of(hall), List.of(household),
                List.of(new SettlementFounded(SimulationTime.of(1200L), stocked)));
    }

    @Test
    void aMigratedLedgerIsTheEmptyLedgerAndNotJustSomethingThatLooksEmpty() {
        // An empty ledger written as no rows and an empty ledger written as a row of zeros are the
        // same value; this pins that they are, so a later build that distinguishes them finds out
        // here rather than in somebody's save file.
        Settlement migrated = SimulationDataMigrations.migrate(
                new SimulationData(17, 0L, SimulationData.DEFAULT_SEED,
                        List.of(settlement(1L, "Aquileia", 0L)), List.of())).settlements().get(0);

        assertEquals(ResourceLedger.EMPTY, migrated.resources());
        assertSame(ResourceLedger.EMPTY, migrated.resources());
        assertEquals(0L, migrated.resources().quantity(ResourceKind.FOOD));
        assertEquals(0L, migrated.resources().quantity(ResourceKind.TIMBER));
    }

    @Test
    void aLedgerSurvivesMigrationOfALaterSchema() {
        // A step never discards a field it did not create, so a world that already has a ledger
        // keeps every quantity it had. This is the half of the migration policy that protects a
        // player rather than a historical file.
        Settlement stocked = new Settlement(SettlementId.of(1L), "Aquileia", SimulationTime.of(0L),
                WorldPosition.overworld(0, 0), 137L, 200L,
                ResourceLedger.of(ResourceKind.FOOD, 900L).credited(ResourceKind.TIMBER, 5L));
        SimulationData current = new SimulationData(SimulationData.CURRENT_VERSION, 10L, 7L,
                List.of(stocked), List.of(), List.of(), List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(current);

        assertEquals(stocked.resources(), migrated.settlements().get(0).resources());
        assertEquals(900L, migrated.settlements().get(0).resources().quantity(ResourceKind.FOOD));
    }

    @Test
    void migratesVersionFiveTakingTheDocumentedLegacySeed() {
        List<Settlement> settlements = List.of(settlementWithPopulation(1L, "Aquileia", 1200L, 137L));
        SimulationData versionFive = new SimulationData(
                5, 4800L, SimulationData.DEFAULT_SEED, settlements, List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionFive);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(settlements, migrated.settlements());
        assertEquals(SimulationData.DEFAULT_SEED, migrated.seed());
        assertTrue(migrated.history().isEmpty(), "migrating must not invent historical facts");
    }

    /**
     * The legacy policy in its strongest form: a v5 world and a brand new one end on the same seed,
     * and that seed is a constant rather than something derived from the world. Pinned because a
     * policy that quietly started deriving seeds per world would be a wall-clock dependency wearing
     * a migration's clothes.
     */
    @Test
    void aSeedlessWorldAndAFreshOneShareTheSameDocumentedSeed() {
        SimulationData upgraded = SimulationDataMigrations.migrate(
                new SimulationData(5, 4800L, SimulationData.DEFAULT_SEED, List.of(), List.of()));
        SimulationData fresh = SimulationData.fresh();

        assertEquals(SimulationData.DEFAULT_SEED, upgraded.seed());
        assertEquals(SimulationData.DEFAULT_SEED, fresh.seed());
        // And the constant is a fixed value, not a function of anything in the data.
        assertEquals(0x4369747953746565L, SimulationData.DEFAULT_SEED,
                "the legacy seed policy changed; that is a decision, not a refactor");
    }

    /** An existing seed is carried forward by the step rather than overwritten by the default. */
    @Test
    void aStepNeverOverwritesASeedThatIsAlreadyPresent() {
        SimulationData withOwnSeed = new SimulationData(
                SimulationData.CURRENT_VERSION, 4800L, 4242L, List.of(), List.of());

        assertEquals(4242L, SimulationDataMigrations.migrate(withOwnSeed).seed());
        assertEquals(4242L, withOwnSeed.withTick(9999L).seed(),
                "withTick must not disturb the seed either");
    }

    /** A step owns its literal version: the v1 step must still produce v2 once v4 exists. */
    @Test
    void aStepProducesItsOwnLiteralVersionNotTheCurrentOne() {
        Map<Integer, SimulationDataMigrations.Step> steps = Map.of(
                1, data -> new SimulationData(2, data.tick(), data.seed(), data.settlements(), data.history()),
                2, data -> new SimulationData(3, data.tick(), data.seed(), data.settlements(), data.history()));

        SimulationData onlyOneStep = SimulationDataMigrations.migrate(new SimulationData(1, 7L, SimulationData.DEFAULT_SEED, List.of(), List.of()), steps, 2);

        assertEquals(2, onlyOneStep.dataVersion());
    }

    @Test
    void rejectsDataWrittenByANewerBuild() {
        SimulationData fromTheFuture =
                new SimulationData(SimulationData.CURRENT_VERSION + 1, 0L, SimulationData.DEFAULT_SEED, List.of(), List.of());

        UnsupportedDataVersionException thrown = assertThrows(UnsupportedDataVersionException.class,
                () -> SimulationDataMigrations.migrate(fromTheFuture));

        assertEquals(SimulationData.CURRENT_VERSION + 1, thrown.foundVersion());
        assertEquals(SimulationData.CURRENT_VERSION, thrown.supportedVersion());
        assertTrue(thrown.getMessage().contains("newer build"));
    }

    @Test
    void rejectsUnversionedOrCorruptData() {
        UnsupportedDataVersionException thrown = assertThrows(UnsupportedDataVersionException.class,
                () -> SimulationDataMigrations.migrate(new SimulationData(0, 10L, SimulationData.DEFAULT_SEED, List.of(), List.of())));

        assertEquals(0, thrown.foundVersion());
        assertTrue(thrown.getMessage().contains("not versioned"));
    }

    @Test
    void rejectsAnOlderVersionWithNoRegisteredStep() {
        UnsupportedDataVersionException thrown = assertThrows(UnsupportedDataVersionException.class,
                () -> SimulationDataMigrations.migrate(new SimulationData(1, 0L, SimulationData.DEFAULT_SEED, List.of(), List.of()), Map.of(), 2));

        assertTrue(thrown.getMessage().contains("no migration step"));
    }

    @Test
    void appliesStepsInOrderUntilTheTargetVersion() {
        Map<Integer, SimulationDataMigrations.Step> steps = Map.of(
                1, data -> new SimulationData(2, data.tick() + 100L, data.seed(), data.settlements(), data.history()),
                2, data -> new SimulationData(3, data.tick() * 2L, data.seed(), data.settlements(), data.history()));

        SimulationData migrated = SimulationDataMigrations.migrate(new SimulationData(1, 5L, SimulationData.DEFAULT_SEED, List.of(), List.of()), steps, 3);

        assertEquals(new SimulationData(3, (5L + 100L) * 2L, SimulationData.DEFAULT_SEED, List.of(), List.of()), migrated);
    }

    @Test
    void rejectsAStepThatDoesNotAdvanceTheVersion() {
        Map<Integer, SimulationDataMigrations.Step> broken = Map.of(1, data -> data);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> SimulationDataMigrations.migrate(new SimulationData(1, 0L, SimulationData.DEFAULT_SEED, List.of(), List.of()), broken, 2));

        assertTrue(thrown.getMessage().contains("must produce v2"));
    }

    @Test
    void rejectsANegativeTick() {
        assertThrows(IllegalArgumentException.class, () -> new SimulationData(1, -1L, SimulationData.DEFAULT_SEED, List.of(), List.of()));
    }

    @Test
    void rejectsMissingLists() {
        assertThrows(NullPointerException.class, () -> new SimulationData(3, 0L, SimulationData.DEFAULT_SEED, null, null));
        assertThrows(NullPointerException.class, () -> new SimulationData(3, 0L, SimulationData.DEFAULT_SEED, List.of(), null));
        assertThrows(NullPointerException.class,
                () -> new SimulationData(3, 0L, SimulationData.DEFAULT_SEED, Arrays.asList(null, null), List.of()));
        assertThrows(NullPointerException.class,
                () -> new SimulationData(3, 0L, SimulationData.DEFAULT_SEED, List.of(), Arrays.asList(null, null)));
    }

    @Test
    void freshDataIsCurrentAndEmpty() {
        SimulationData fresh = SimulationData.fresh();

        assertTrue(fresh.isCurrent());
        assertEquals(0L, fresh.tick());
        assertTrue(fresh.settlements().isEmpty());
        assertTrue(fresh.people().isEmpty());
        assertTrue(fresh.history().isEmpty());
    }

    /**
     * The 21-to-22 step: every name is already there, and the step is a stamp and nothing else.
     *
     * <p>Making a name optional is the one migration in this table that could plausibly have done
     * work — inventing a name for somebody who looks like they are missing one, or rewriting a name
     * that looks technical into a human one. Both are fabrication, and the assertion is that neither
     * happened: the people come back as the very same values, and a schema 21 world arrives at
     * schema 22 with nobody unnamed. See
     * {@code docs/adr/0041-name-and-identity-label-semantics.md}.
     */
    @Test
    void migratesVersionTwentyOneLeavingEveryNameKnownAndExactlyAsWritten() {
        Person named = new Person(PersonId.of(1L), Optional.of("Aulus"), SettlementId.of(1L), true, 1L,
                false, List.of(), Optional.of(PersonId.of(2L)),
                Optional.of(SimulationTime.of(400L)), PersonLocation.atSettlement(),
                Occupation.UNASSIGNED, Optional.of(BiologicalSex.MALE));
        Person alsoNamed = new Person(PersonId.of(2L), Optional.of("Livia"), SettlementId.of(1L), true,
                1L, false, List.of(), Optional.empty(), Optional.of(SimulationTime.of(420L)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
        Person sameName = new Person(PersonId.of(5L), Optional.of("Aulus"), SettlementId.of(1L), true, 1L,
                false, List.of(), Optional.empty(), Optional.of(SimulationTime.of(900L)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
        Settlement town = settlementWithPopulation(1L, "Aquileia", 1200L, 137L);
        SimulationData versionTwentyOne = new SimulationData(21, 48_000L, 4242L, List.of(town),
                List.of(named, alsoNamed, sameName), List.of(), List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionTwentyOne);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(List.of(named, alsoNamed, sameName), migrated.people(),
                "not one person was rebuilt, renamed, completed or reordered, and the step did not"
                        + " depend on the order it visited them in to achieve that");
        assertTrue(migrated.people().stream().allMatch(person -> person.name().isPresent()),
                "a schema 21 person was named, because that schema made the name mandatory, so the"
                        + " migration is not allowed to make anybody unknown either");
        assertEquals(List.of("Aulus", "Livia", "Aulus"),
                migrated.people().stream().map(person -> person.name().orElseThrow()).toList(),
                "including the two people who share one, which nothing about an optional name"
                        + " obliges the model to distinguish or to refuse");
        assertEquals(137L, migrated.settlements().get(0).population(),
                "and the projection is untouched, because a name is not a person");
    }

    /**
     * The 22-to-23 step: every settlement name is already there, and the step is a stamp and nothing
     * else.
     *
     * <p>The same shape, and the same deliberate inaction, as the 21-to-22 step above and for the same
     * reason: making a settlement's name optional opens the possibility of an unnamed settlement, and
     * the tempting thing to do with it is to normalise the existing world — give a place a plausible
     * label, or rewrite one that looks technical. The assertion is that neither happened: the
     * settlements come back as the very same values and a schema 22 world arrives with every name
     * known. See {@code docs/adr/0004-settlements.md},
     * {@code docs/adr/0041-name-and-identity-label-semantics.md} and
     * {@code docs/adr/0048-fresh-world-bootstrap.md}.
     */
    @Test
    void migratesVersionTwentyTwoLeavingEverySettlementNameKnownAndExactlyAsWritten() {
        Settlement town = settlement(1L, "Aquileia", 1200L);
        Settlement otherTown = settlement(2L, "Ravenna", 1300L);
        Settlement sameName = settlement(3L, "Aquileia", 1400L);
        SimulationData versionTwentyTwo = new SimulationData(22, 48_000L, 4242L,
                List.of(town, otherTown, sameName), List.of(), List.of(), List.of(),
                List.of(new SettlementFounded(SimulationTime.of(1200L), town)));

        SimulationData migrated = SimulationDataMigrations.migrate(versionTwentyTwo);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(List.of(town, otherTown, sameName), migrated.settlements(),
                "not one settlement was rebuilt, renamed or reordered, and the step did not depend on"
                        + " the order it visited them in to achieve that");
        assertTrue(migrated.settlements().stream().allMatch(s -> s.name().isPresent()),
                "a schema 22 settlement was named, because that schema made the name mandatory, so"
                        + " the migration is not allowed to make one unnamed either");
        assertEquals(List.of("Aquileia", "Ravenna", "Aquileia"),
                migrated.settlements().stream().map(s -> s.name().orElseThrow()).toList(),
                "including the two places that share one, which nothing about an optional name"
                        + " obliges the model to distinguish or to refuse");
        assertEquals(1, migrated.history().size(),
                "and the founding fact still carries the settlement as it was founded");
    }

    /**
     * A schema 20 world gains an <b>unknown</b> biological classification for every person, and
     * nothing else.
     *
     * <p>The step is a pure stamp: the decoder has already read every absent {@code sex} field as an
     * absent value, and there is nothing in a schema 20 file that could honestly supply one. The
     * fixture is built so every tempting inference has something to infer from — a husband, a wife,
     * a parent slot, a household, an occupation, a workplace, a birth time, a household home — and
     * asserts that none of it produced a value. A step that filled one in would pass every other
     * test in this file and fail here.
     */
    @Test
    void migratesVersionTwentyGivingEveryPersonAnUnknownBiologicalClassification() {
        Person knownBirth = new Person(PersonId.of(1L), "Aulus", SettlementId.of(1L), true, 1L, false,
                List.of(PersonId.of(5L)), Optional.of(PersonId.of(2L)),
                Optional.of(SimulationTime.of(400L)), PersonLocation.atWork(),
                Occupation.laborer(BuildingId.of(1L)));
        Person spouse = new Person(PersonId.of(2L), "Livia", SettlementId.of(1L), true, 1L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(420L)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED);
        Person born = new Person(PersonId.of(5L), "Lucia", SettlementId.of(1L), true, 1L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(900L)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED);
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70, new Construction(1L, 3L),
                BuildingProjection.notStarted());
        Household household = new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(PersonId.of(1L), PersonId.of(2L), PersonId.of(5L)),
                Optional.of(BuildingId.of(1L)));
        Settlement town = settlementWithPopulation(1L, "Aquileia", 1200L, 137L);
        SimulationData versionTwenty = new SimulationData(20, 48_000L, 4242L, List.of(town),
                List.of(knownBirth, spouse, born), List.of(hall), List.of(household),
                List.of(new SettlementFounded(SimulationTime.of(1200L), town)));

        SimulationData migrated = SimulationDataMigrations.migrate(versionTwenty);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        for (Person person : migrated.people()) {
            assertTrue(person.biologicalSex().isEmpty(),
                    "person " + person.id().value() + " was given a biological classification it"
                            + " never had: a spouse, a parent slot, a household, a home, an"
                            + " occupation, a workplace and a birth time are all evidence of who"
                            + " somebody is and of nothing about their body");
        }
        assertEquals(List.of(knownBirth, spouse, born), migrated.people(),
                "and nothing else about any of them changed");
        assertEquals(137L, migrated.settlements().get(0).population());
        assertEquals(1, migrated.history().size());
    }

    /**
     * The 23-to-24 step: a pair whose members are both alive is still current, and a pair with a dead
     * endpoint becomes one <b>undated</b> ended record with its link cleared.
     *
     * <p><b>Four shapes in one fixture, because the rule is one rule with four outcomes and only the
     * live-live one is invisible.</b> A live-live pair is untouched; a live-dead pair is archived and
     * the <i>survivor</i> is left unpaired; a dead-live pair is archived even though the endpoint that
     * carries the link is the dead one — which endpoint holds the link is a storage detail and reading
     * lifecycle from it would be reading storage as fact; and a dead-dead pair is archived because
     * neither endpoint is alive. The unpaired person is in the fixture so that "every schema 23 link
     * was rewritten" cannot pass by accident.
     *
     * <p><b>No end tick, on any record, and no history.</b> {@code Person} carries no death tick, so an
     * undated archive is the truth rather than a gap; the migration writes no fact, allocates no
     * identity and does not touch the settlement's projection, because changing the representation of
     * truth that was already recorded is not the same as recording events nobody observed
     * ({@code docs/adr/0054-relationship-lifecycle.md}).
     */
    @Test
    void migratesVersionTwentyThreeKeepingLivePairsAndArchivingEveryPairWithADeadEndpoint() {
        Person livePair = schemaTwentyThreePerson(1L, true, Optional.of(PersonId.of(2L)));
        Person livePartner = schemaTwentyThreePerson(2L, true, Optional.empty());
        Person survivor = schemaTwentyThreePerson(3L, true, Optional.of(PersonId.of(4L)));
        Person deadPartner = schemaTwentyThreePerson(4L, false, Optional.empty());
        Person deadCarrier = schemaTwentyThreePerson(5L, false, Optional.of(PersonId.of(6L)));
        Person liveWidow = schemaTwentyThreePerson(6L, true, Optional.empty());
        Person deadCarrierOfDead = schemaTwentyThreePerson(7L, false, Optional.of(PersonId.of(8L)));
        Person deadPartnerOfDead = schemaTwentyThreePerson(8L, false, Optional.empty());
        Person unpaired = schemaTwentyThreePerson(9L, true, Optional.empty());
        List<Person> people = List.of(livePair, livePartner, survivor, deadPartner, deadCarrier,
                liveWidow, deadCarrierOfDead, deadPartnerOfDead, unpaired);
        Settlement town = settlementWithPopulation(1L, "Aquileia", 1200L, 4L);
        SimulationData versionTwentyThree = new SimulationData(23, 48_000L, 4242L, List.of(town),
                people, List.of(), List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionTwentyThree);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(24, migrated.dataVersion());
        assertEquals(List.of(
                        new EndedPair(PersonId.of(3L), PersonId.of(4L), Optional.empty()),
                        new EndedPair(PersonId.of(5L), PersonId.of(6L), Optional.empty()),
                        new EndedPair(PersonId.of(7L), PersonId.of(8L), Optional.empty())),
                migrated.endedPairs(),
                "one record per pair a death has already ended, in creation order, canonically"
                        + " oriented, and none of them dated");
        assertEquals(Optional.of(PersonId.of(2L)), migrated.people().get(0).canonicalSpouse(),
                "a pair whose two members are alive is not a pair that has ended, and the step leaves"
                        + " it exactly as it was");
        assertEquals(Optional.empty(), migrated.people().get(2).canonicalSpouse(),
                "the survivor of a live-dead pair is structurally unpaired from the moment the world"
                        + " loads, which is the behavioural consequence this slice states rather than"
                        + " discovers later");
        assertEquals(Optional.empty(), migrated.people().get(4).canonicalSpouse(),
                "and so is the widow whose dead partner held the link: orientation decides nothing");
        assertEquals(Optional.empty(), migrated.people().get(6).canonicalSpouse());
        assertEquals(List.of(PersonId.of(1L), PersonId.of(2L), PersonId.of(3L), PersonId.of(4L),
                        PersonId.of(5L), PersonId.of(6L), PersonId.of(7L), PersonId.of(8L),
                        PersonId.of(9L)),
                migrated.people().stream().map(Person::id).toList(),
                "every identity is kept, in the creation order it was written in, and none is"
                        + " allocated or destroyed by re-representing a relationship");
        assertEquals(5L, migrated.people().stream().filter(Person::alive).count());
        assertEquals(List.of(town), migrated.settlements(),
                "the settlement list is carried through byte for byte, and the fixture's own count is"
                        + " deliberately one short of the living identities so that the rule that a"
                        + " migration re-represents truth and recomputes nothing is proven rather than"
                        + " asserted: reconciling a projection belongs to the load path");
        assertTrue(migrated.history().isEmpty());
        assertTrue(migrated.people().get(8).canonicalSpouse().isEmpty());
    }

    /**
     * The same step viewed from the other side: the death tick exists in this world and the archive
     * still does not use it.
     *
     * <p>This is the migration's hardest honesty requirement. A schema 23 file whose paired person died
     * at tick 4000 carries that tick in a {@code PersonDied} fact, and the tempting move is to walk the
     * history and date the ended record with it. The model does not: the tick belongs to the history
     * owner, canonical relationship state is not reconstructed by replaying a log, and the file comes
     * out with an undated record and a history list that is exactly what it was. Unknown is the truth,
     * and inventing a tick here would be the one thing a migration may never do.
     */
    @Test
    void theArchiveNeverDatesAnEndFromTheHistoryAndNeverWritesOne() {
        Person alive = schemaTwentyThreePerson(1L, true, Optional.of(PersonId.of(2L)));
        Person dead = schemaTwentyThreePerson(2L, false, Optional.empty());
        Settlement town = settlementWithPopulation(1L, "Aquileia", 1200L, 1L);
        List<com.citystates.simulation.history.HistoricalFact> history = List.of(
                new com.citystates.simulation.history.SettlementFounded(SimulationTime.of(1200L), town),
                new com.citystates.simulation.history.PersonDied(SimulationTime.of(4_000L), dead));
        SimulationData versionTwentyThree = new SimulationData(23, 48_000L, 4242L, List.of(town),
                List.of(alive, dead), List.of(), List.of(), history);

        SimulationData migrated = SimulationDataMigrations.migrate(versionTwentyThree);

        assertEquals(List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.empty())),
                migrated.endedPairs(),
                "the death fact names the tick and the record does not borrow it: an end this world"
                        + " never witnessed as an end is an end whose time nobody recorded");
        assertEquals(history, migrated.history(),
                "and the history is exactly the history: no formed fact, no ended fact, no stamp, and"
                        + " nothing rewritten to describe the new representation");
    }

    /**
     * A document already written in this schema is not migrated again into a different world.
     *
     * <p>The chain's last step is the only one that rewrites a record, so "running it twice" is a real
     * question rather than a hypothetical one: a store that already holds an ended pair and a person
     * whose link has already been cleared must come out of {@code migrate} untouched. This is what
     * makes a save/load cycle stable rather than progressively destructive.
     */
    @Test
    void aDocumentAlreadyInThisSchemaIsUnchangedByTheChain() {
        SimulationData current = new SimulationData(SimulationData.CURRENT_VERSION, 48_000L, 4242L,
                List.of(settlementWithPopulation(1L, "Aquileia", 1200L, 1L)),
                List.of(schemaTwentyThreePerson(1L, true, Optional.empty()),
                        schemaTwentyThreePerson(2L, false, Optional.empty())),
                List.of(), List.of(), List.of(),
                List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.of(SimulationTime.of(40L)))));

        assertEquals(current, SimulationDataMigrations.migrate(current),
                "the step at 23 is not applied to a document that is already at 24, so a restart"
                        + " cannot archive a pair twice or invent an end for one that is still current");
    }

    /** A schema 23 person, in that schema's own vocabulary: no recorded biological classification. */
    private static Person schemaTwentyThreePerson(long id, boolean alive, Optional<PersonId> spouse) {
        return new Person(PersonId.of(id), "P" + id, SettlementId.of(1L), alive, 0L, false, List.of(),
                spouse, Optional.empty(), PersonLocation.atSettlement(), Occupation.unassigned());
    }

    private static Settlement settlement(long id, String name, long foundedAt) {
        SimulationTime at = SimulationTime.of(foundedAt);
        return new Settlement(SettlementId.of(id), name, at, WorldPosition.overworld(0, 0));
    }

    private static Settlement settlementWithPopulation(long id, String name, long foundedAt, long population) {
        SimulationTime at = SimulationTime.of(foundedAt);
        return new Settlement(SettlementId.of(id), name, at, WorldPosition.overworld(0, 0), population,
                Settlement.INITIAL_CAPACITY);
    }
}
