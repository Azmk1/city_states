package com.citystates.neoforge.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.BlockKind;
import com.citystates.simulation.building.BlueprintCell;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingBlueprint;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.CellObservation;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.data.PersistedFields;
import com.citystates.simulation.founding.FoundingPolicy;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.demography.MortalityV1Policy;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.FoodSecurity.DailyAllocation;
import com.citystates.simulation.household.FoodSecurity.ShortageEpisode;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.EndedPair;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.OccupationKind;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

/**
 * Headless integration test for the persistence boundary: the real codec, real NBT operations and
 * the real migration chain, with no game running.
 *
 * <p>This is where the glue stops being untested. The core's unit tests prove the model round-trips
 * through {@link SimulationData}; this proves the bytes do, and that a file written by any previous
 * schema still loads.
 */
class SimulationDataCodecTest {

    /**
     * The seed these fixtures carry. Deliberately not {@link SimulationData#DEFAULT_SEED}, so a test
     * can tell "the seed was written and read back" from "the default was applied on read".
     */
    private static final long SEED = 0xA5A5_1234_5678L;

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            return 0L;
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            return false;
        }
    };

    @Test
    void roundTripsSettlementStateThroughNbt() {
        SimulationData data = dataWithTwoSettlements();

        assertEquals(data, decode(encode(data)));
    }

    @Test
    void roundTripsLogicalPeopleAndProjectionFencingThroughNbt() {
        SimulationData data = dataWithPeople();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertEquals(1, decoded.people().size());
        Person person = decoded.people().get(0);
        assertEquals(PersonId.of(1L), person.id());
        assertEquals(Optional.of("Lucia"), person.name());
        assertEquals(SettlementId.of(1L), person.settlementId());
        assertEquals(4L, person.projectionEpoch());
        assertTrue(person.alive());
        assertTrue(person.projectionActive());
    }

    @Test
    void roundTripsSemanticLocationReferencesThroughNbt() {
        SimulationData data = dataWithHouseholds();
        Person resident = data.people().get(0);
        Person atHome = new Person(resident.id(), resident.name(), resident.settlementId(), resident.alive(),
                resident.projectionEpoch(), resident.projectionActive(), resident.parents(),
                resident.canonicalSpouse(), resident.birthAt(), PersonLocation.atHome(HouseholdId.of(1L)), Occupation.UNASSIGNED, resident.biologicalSex());
        List<Person> people = List.of(atHome, data.people().get(1));
        SimulationData located = new SimulationData(SimulationData.CURRENT_VERSION, data.tick(), data.seed(),
                data.settlements(), people, data.buildings(), data.households(), data.history());

        CompoundTag encoded = encode(located);
        CompoundTag person = person(encoded, 0);
        assertEquals(PersonLocation.AT_HOME,
                person.getString(PersistedFields.PERSON_LOCATION).orElseThrow());
        assertEquals(1L, person.getLong(PersistedFields.PERSON_LOCATION_HOUSEHOLD).orElseThrow());
        CompoundTag atSettlement = person(encoded, 1);
        assertEquals(PersonLocation.AT_SETTLEMENT,
                atSettlement.getString(PersistedFields.PERSON_LOCATION).orElseThrow());
        assertFalse(atSettlement.contains(PersistedFields.PERSON_LOCATION_HOUSEHOLD));

        SimulationData decoded = decode(encoded);
        assertEquals(located, decoded);
        assertEquals(PersonLocation.atHome(HouseholdId.of(1L)), decoded.people().get(0).location());
        assertEquals(PersonLocation.atSettlement(), decoded.people().get(1).location());
    }

    /**
     * A work location is one discriminator word and no companion id, and it needs the occupation to
     * mean anything.
     *
     * <p>The encoding is the smallest one the design can produce: {@code at_work} with no household
     * field, because the workplace is the one on the occupation. The document boundary is what
     * refuses an {@code at_work} person with nothing to resolve, which is checked here as
     * unreadable rather than repaired.
     */
    @Test
    void roundTripsAWorkLocationAndRejectsOneWithNothingToResolve() {
        SimulationData data = dataWithHouseholds();
        Person lucia = data.people().get(0);
        Person atWork = new Person(lucia.id(), lucia.name(), lucia.settlementId(), lucia.alive(),
                lucia.projectionEpoch(), lucia.projectionActive(), lucia.parents(), lucia.canonicalSpouse(),
                lucia.birthAt(), PersonLocation.atWork(), Occupation.laborer(BuildingId.of(1L)), lucia.biologicalSex());
        List<Person> people = List.of(atWork, data.people().get(1));
        SimulationData working = new SimulationData(SimulationData.CURRENT_VERSION, data.tick(), data.seed(),
                data.settlements(), people, data.buildings(), data.households(), data.history());

        CompoundTag encoded = encode(working);
        CompoundTag person = person(encoded, 0);
        assertEquals(PersonLocation.AT_WORK,
                person.getString(PersistedFields.PERSON_LOCATION).orElseThrow());
        assertFalse(person.contains(PersistedFields.PERSON_LOCATION_HOUSEHOLD),
                "an at-work location stores no reference of its own, only the discriminator");
        assertEquals(1L, person.getLong(PersistedFields.PERSON_OCCUPATION_WORKPLACE).orElseThrow(),
                "the workplace stays on the occupation, where the rest of the design expects it");

        assertEquals(working, decode(encoded), "and the document round-trips exactly");

        CompoundTag noWorkplace = encode(working);
        person(noWorkplace, 0).remove(PersistedFields.PERSON_OCCUPATION_WORKPLACE);
        assertUndecodable(noWorkplace, "a person at work whose occupation names no workplace");
    }

    @Test
    void schemaFourteenPeopleDefaultToTheirSettlementWithoutInferringHouseholdHome() {
        CompoundTag writtenByVersionFourteen = encode(dataWithHouseholds());
        writtenByVersionFourteen.putInt(PersistedFields.DATA_VERSION, 14);
        for (Tag tag : writtenByVersionFourteen.getList(PersistedFields.PEOPLE).orElseThrow()) {
            ((CompoundTag) tag).remove(PersistedFields.PERSON_LOCATION);
            ((CompoundTag) tag).remove(PersistedFields.PERSON_LOCATION_HOUSEHOLD);
        }

        SimulationData migrated = SimulationDataMigrations.migrate(decode(writtenByVersionFourteen));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertTrue(migrated.people().stream().allMatch(person ->
                person.location().equals(PersonLocation.atSettlement())));
        assertEquals(2, migrated.households().get(0).members().size());
        assertTrue(migrated.people().stream().noneMatch(person -> person.location() instanceof PersonLocation.AtHome),
                "legacy household membership/home does not prove the person's whereabouts");
        CompoundTag rewritten = person(encode(migrated), 0);
        assertEquals(PersonLocation.AT_SETTLEMENT,
                rewritten.getString(PersistedFields.PERSON_LOCATION).orElseThrow());
    }

    /**
     * Occupations and their workplaces round trip, and the fields are written exactly when they mean
     * something: a kind always, a workplace only for a role that has one.
     */
    @Test
    void roundTripsOccupationsAndWorkplacesThroughNbt() {
        SimulationData data = dataWithHouseholds();
        Person lucia = data.people().get(0);
        Person marco = data.people().get(1);
        List<Person> people = List.of(
                withOccupation(lucia, Occupation.laborer(BuildingId.of(1L))),
                withOccupation(marco, Occupation.craftsman()));
        SimulationData employed = new SimulationData(SimulationData.CURRENT_VERSION, data.tick(),
                data.seed(), data.settlements(), people, data.buildings(), data.households(), data.history());

        CompoundTag encoded = encode(employed);
        CompoundTag atBuilding = person(encoded, 0);
        assertEquals(OccupationKind.LABORER.persistedId(),
                atBuilding.getString(PersistedFields.PERSON_OCCUPATION).orElseThrow());
        assertEquals(1L, atBuilding.getLong(PersistedFields.PERSON_OCCUPATION_WORKPLACE).orElseThrow());
        CompoundTag noBuilding = person(encoded, 1);
        assertEquals(OccupationKind.CRAFTSMAN.persistedId(),
                noBuilding.getString(PersistedFields.PERSON_OCCUPATION).orElseThrow());
        assertFalse(noBuilding.contains(PersistedFields.PERSON_OCCUPATION_WORKPLACE),
                "a role without a workplace must not write an empty one");

        SimulationData decoded = decode(encoded);
        assertEquals(employed, decoded);
        assertEquals(Occupation.laborer(BuildingId.of(1L)), decoded.people().get(0).occupation());
        assertEquals(Occupation.craftsman(), decoded.people().get(1).occupation());
    }

    /**
     * A schema 15 file has no occupation at all, and the only honest reading is that nobody works:
     * not the person in a household with a home, not the person in a settlement with a finished
     * building. Nothing is fabricated, including no workplace and no history.
     */
    @Test
    void schemaFifteenPeopleDefaultToUnassignedWithoutInferringAWorkplace() {
        CompoundTag writtenByVersionFifteen = encode(dataWithHouseholds());
        writtenByVersionFifteen.putInt(PersistedFields.DATA_VERSION, 15);
        for (Tag tag : writtenByVersionFifteen.getList(PersistedFields.PEOPLE).orElseThrow()) {
            CompoundTag person = (CompoundTag) tag;
            person.remove(PersistedFields.PERSON_OCCUPATION);
            person.remove(PersistedFields.PERSON_OCCUPATION_WORKPLACE);
        }

        SimulationData migrated = SimulationDataMigrations.migrate(decode(writtenByVersionFifteen));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertTrue(migrated.people().stream().allMatch(person ->
                person.occupation().equals(Occupation.unassigned())));
        assertTrue(migrated.people().stream().allMatch(person -> person.occupation().workplace().isEmpty()),
                "a household home is not evidence of employment");
        assertEquals(2, migrated.households().get(0).members().size(), "households are preserved");
        assertEquals(1, migrated.households().get(0).home().orElseThrow().value());
        CompoundTag rewritten = person(encode(migrated), 0);
        assertEquals(OccupationKind.UNASSIGNED.persistedId(),
                rewritten.getString(PersistedFields.PERSON_OCCUPATION).orElseThrow());
    }

    /** The codec is a translation table, so an impossible occupation is refused rather than fixed. */
    @Test
    void rejectsUnknownOrStructurallyContradictoryOccupationEncoding() {
        CompoundTag unknown = encode(dataWithHouseholds());
        person(unknown, 0).putString(PersistedFields.PERSON_OCCUPATION, "serf");
        assertUndecodable(unknown, "an unsupported future occupation kind");

        CompoundTag unassignedWithWorkplace = encode(dataWithHouseholds());
        person(unassignedWithWorkplace, 0)
                .putString(PersistedFields.PERSON_OCCUPATION, OccupationKind.UNASSIGNED.persistedId());
        person(unassignedWithWorkplace, 0).putLong(PersistedFields.PERSON_OCCUPATION_WORKPLACE, 1L);
        assertUndecodable(unassignedWithWorkplace, "an unassigned person cannot hold a workplace");
    }

    /** A workplace is a reference like any other, so the document refuses one it cannot resolve. */
    @Test
    void rejectsMissingAndCrossSettlementWorkplaceReferences() {
        CompoundTag missing = encode(dataWithHouseholds());
        person(missing, 0).putString(PersistedFields.PERSON_OCCUPATION,
                OccupationKind.LABORER.persistedId());
        person(missing, 0).putLong(PersistedFields.PERSON_OCCUPATION_WORKPLACE, 99L);
        assertUndecodable(missing, "a workplace that does not exist");

        CompoundTag foreign = encode(dataWithHouseholds());
        person(foreign, 0).putString(PersistedFields.PERSON_OCCUPATION,
                OccupationKind.LABORER.persistedId());
        person(foreign, 0).putLong(PersistedFields.PERSON_OCCUPATION_WORKPLACE, 2L);
        assertUndecodable(foreign, "a workplace in another settlement");
    }

    private static Person withOccupation(Person person, Occupation occupation) {
        return new Person(person.id(), person.name(), person.settlementId(), person.alive(),
                person.projectionEpoch(), person.projectionActive(), person.parents(),
                person.canonicalSpouse(), person.birthAt(), person.location(), occupation, person.biologicalSex());
    }

    @Test
    void rejectsUnknownOrStructurallyContradictorySemanticLocationEncoding() {
        CompoundTag unknown = encode(dataWithPeople());
        person(unknown, 0).putString(PersistedFields.PERSON_LOCATION, "traveling");
        assertUndecodable(unknown, "an unsupported future location variant");

        CompoundTag homeWithoutReference = encode(dataWithPeople());
        person(homeWithoutReference, 0).putString(PersistedFields.PERSON_LOCATION, PersonLocation.AT_HOME);
        assertUndecodable(homeWithoutReference, "AT_HOME without a household reference");

        CompoundTag settlementWithReference = encode(dataWithPeople());
        person(settlementWithReference, 0).putLong(PersistedFields.PERSON_LOCATION_HOUSEHOLD, 1L);
        assertUndecodable(settlementWithReference, "AT_SETTLEMENT with a duplicate household reference");
    }

    @Test
    void rejectsMissingNoHomeNonMemberAndCrossSettlementLocationReferences() {
        CompoundTag missingHousehold = encode(dataWithHouseholds());
        person(missingHousehold, 0).putString(PersistedFields.PERSON_LOCATION, PersonLocation.AT_HOME);
        person(missingHousehold, 0).putLong(PersistedFields.PERSON_LOCATION_HOUSEHOLD, 99L);
        assertUndecodable(missingHousehold, "an AT_HOME reference to a missing household");

        CompoundTag homeless = encode(dataWithHouseholds());
        household(homeless, 0).getList(PersistedFields.HOUSEHOLD_MEMBERS).orElseThrow().remove(1);
        household(homeless, 1).getList(PersistedFields.HOUSEHOLD_MEMBERS).orElseThrow()
                .add(net.minecraft.nbt.LongTag.valueOf(1L));
        person(homeless, 0).putString(PersistedFields.PERSON_LOCATION, PersonLocation.AT_HOME);
        person(homeless, 0).putLong(PersistedFields.PERSON_LOCATION_HOUSEHOLD, 2L);
        assertUndecodable(homeless, "AT_HOME for a household without a home");

        CompoundTag nonMember = encode(dataWithHouseholds());
        household(nonMember, 0).getList(PersistedFields.HOUSEHOLD_MEMBERS).orElseThrow().remove(0);
        person(nonMember, 1).putString(PersistedFields.PERSON_LOCATION, PersonLocation.AT_HOME);
        person(nonMember, 1).putLong(PersistedFields.PERSON_LOCATION_HOUSEHOLD, 1L);
        assertUndecodable(nonMember, "a person not in the referenced household");

        CompoundTag crossSettlement = encode(dataWithHouseholds());
        household(crossSettlement, 0).getList(PersistedFields.HOUSEHOLD_MEMBERS).orElseThrow().remove(1);
        household(crossSettlement, 1).putLong(PersistedFields.HOUSEHOLD_SETTLEMENT, 2L);
        household(crossSettlement, 1).putLong(PersistedFields.HOUSEHOLD_HOME, 2L);
        household(crossSettlement, 1).getList(PersistedFields.HOUSEHOLD_MEMBERS).orElseThrow()
                .add(net.minecraft.nbt.LongTag.valueOf(1L));
        person(crossSettlement, 0).putString(PersistedFields.PERSON_LOCATION, PersonLocation.AT_HOME);
        person(crossSettlement, 0).putLong(PersistedFields.PERSON_LOCATION_HOUSEHOLD, 2L);
        assertUndecodable(crossSettlement, "an AT_HOME reference through a cross-settlement household");
    }

    @Test
    void roundTripsKinshipThroughNbtWithCanonicalSymmetricSpouseAndOrderedParents() {
        SimulationData data = dataWithKinship();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertEquals(List.of(PersonId.of(2L), PersonId.of(1L)), decoded.people().get(2).parents());
        assertEquals(Optional.of(PersonId.of(2L)), decoded.people().get(0).canonicalSpouse());
        assertTrue(decoded.people().get(1).canonicalSpouse().isEmpty(),
                "the upper-id endpoint does not persist a duplicate spouse link");
        Persons restored = Persons.restore(decoded.people());
        assertEquals(Optional.of(PersonId.of(2L)), restored.spouseOf(PersonId.of(1L)));
        assertEquals(Optional.of(PersonId.of(1L)), restored.spouseOf(PersonId.of(2L)),
                "restore derives the other direction from the one canonical link");
    }

    @Test
    void writesOrderedParentsAndOnlyTheCanonicalSpouseField() {
        CompoundTag encoded = encode(dataWithKinship());
        CompoundTag lowerIdSpouse = person(encoded, 0);
        CompoundTag higherIdSpouse = person(encoded, 1);
        CompoundTag child = person(encoded, 2);

        assertTrue(lowerIdSpouse.contains(PersistedFields.PERSON_PARENTS),
                "the empty parent list is written explicitly");
        assertTrue(lowerIdSpouse.contains(PersistedFields.PERSON_SPOUSE));
        assertFalse(higherIdSpouse.contains(PersistedFields.PERSON_SPOUSE),
                "the spouse pair has one on-disk source of truth");
        assertEquals(List.of(2L, 1L), child.getList(PersistedFields.PERSON_PARENTS).orElseThrow().stream()
                .map(tag -> ((net.minecraft.nbt.LongTag) tag).longValue()).toList());
        assertFalse(child.contains(PersistedFields.PERSON_SPOUSE));
    }

    // ----------------------------------------------------------------------------------------
    // Pairs that have ended: schema 24
    // ----------------------------------------------------------------------------------------

    /**
     * A current pair and two ended ones round-trip through NBT exactly, dated and undated alike.
     *
     * <p>The undated record is the one worth the test: writing a tick for it would make a pair whose
     * end nobody recorded indistinguishable from one this simulation watched end at tick zero, and the
     * whole point of {@code endedAt} being optional is that the two are different facts. The fixture
     * also holds a relationship that ended beside one that is still current, because those are the two
     * states of one concept and a codec that could hold only one of them would be a codec for a
     * different model.
     */
    @Test
    void roundTripsEndedPairsDatedAndUndatedBesideACurrentOne() {
        SimulationData data = dataWithEndedPairs();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded,
                "the document is the document again, record for record, ends included");
        assertEquals(Optional.empty(), decoded.endedPairs().get(0).endedAt(),
                "the undated record stays undated: unknown is a value here, not a missing one");
        assertEquals(Optional.of(SimulationTime.of(4_000L)), decoded.endedPairs().get(1).endedAt());
        assertEquals(Optional.of(PersonId.of(6L)), decoded.people().get(4).canonicalSpouse(),
                "and the current pair is still the current pair, on the one endpoint that stores it");
        assertEquals(Optional.empty(), decoded.people().get(0).canonicalSpouse(),
                "while a person whose pair has ended carries no link at all");
    }

    /** The on-disk vocabulary of an ended pair, pinned to what the core declares. */
    @Test
    void writesTheEndedPairFieldsTheCoreDeclares() {
        CompoundTag encoded = encode(dataWithEndedPairs());

        ListTag ended = encoded.getList(PersistedFields.ENDED_PAIRS).orElseThrow();
        assertEquals(2, ended.size());
        CompoundTag undated = (CompoundTag) ended.get(0);
        CompoundTag dated = (CompoundTag) ended.get(1);
        assertEquals(1L, undated.getLong(PersistedFields.ENDED_PAIR_FIRST).orElseThrow());
        assertEquals(2L, undated.getLong(PersistedFields.ENDED_PAIR_SECOND).orElseThrow());
        assertFalse(undated.contains(PersistedFields.ENDED_PAIR_ENDED_AT),
                "an absent end tick is written as an absent field rather than as a zero");
        assertEquals(4_000L, dated.getLong(PersistedFields.ENDED_PAIR_ENDED_AT).orElseThrow());
    }

    /**
     * A file written before a pair could end loads with no ended relationships at all.
     *
     * <p>Schemas 1 to 23 could not record an ended pair, so an absent list can only ever have meant
     * that none had ended <i>as far as the file could say</i>. The decoder reads it as empty and
     * manufactures nothing, and the settlement, people, buildings, households and history come through
     * untouched — which is what makes loading an old world a change of representation and nothing
     * else.
     */
    @Test
    void anOlderFileWithoutTheEndedPairListLoadsWithNoEndedRelationships() {
        CompoundTag writtenBeforePairsCouldEnd = encode(dataWithEndedPairs());
        writtenBeforePairsCouldEnd.remove(PersistedFields.ENDED_PAIRS);

        SimulationData decoded = decode(writtenBeforePairsCouldEnd);

        assertTrue(decoded.endedPairs().isEmpty(),
                "the model invents no relationship history for a file that could not record any");
        assertEquals(dataWithEndedPairs().settlements(), decoded.settlements());
        assertEquals(dataWithEndedPairs().people(), decoded.people());
        assertEquals(dataWithEndedPairs().buildings(), decoded.buildings());
        assertEquals(dataWithEndedPairs().households(), decoded.households());
        assertEquals(dataWithEndedPairs().history(), decoded.history());
    }

    @Test
    void schemaElevenPeopleLoadWithoutManufacturedKinship() {
        CompoundTag writtenByVersionEleven = encode(dataWithKinship());
        writtenByVersionEleven.putInt(PersistedFields.DATA_VERSION, 11);
        ListTag people = writtenByVersionEleven.getList(PersistedFields.PEOPLE).orElseThrow();
        for (Tag tag : people) {
            CompoundTag person = (CompoundTag) tag;
            person.remove(PersistedFields.PERSON_PARENTS);
            person.remove(PersistedFields.PERSON_SPOUSE);
        }

        SimulationData decoded = decode(writtenByVersionEleven);
        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertTrue(migrated.people().stream().allMatch(person -> person.parents().isEmpty()
                && person.canonicalSpouse().isEmpty() && person.birthAt().isEmpty()));
        assertEquals(dataWithKinship().settlements(), migrated.settlements());
        assertEquals(dataWithKinship().buildings(), migrated.buildings());
        assertEquals(dataWithKinship().households(), migrated.households());
        assertEquals(dataWithKinship().history(), migrated.history());
        assertEquals(dataWithKinship().people().stream().map(Person::id).toList(),
                migrated.people().stream().map(Person::id).toList());
    }

    @Test
    void rejectsCorruptKinshipReferencesDuplicatesCyclesAndAmbiguousSpouseClaims() {
        CompoundTag missingParent = encode(dataWithKinship());
        person(missingParent, 2).getList(PersistedFields.PERSON_PARENTS).orElseThrow()
                .add(net.minecraft.nbt.LongTag.valueOf(99L));
        assertUndecodable(missingParent, "a missing parent id");

        CompoundTag duplicateParent = encode(dataWithKinship());
        person(duplicateParent, 2).getList(PersistedFields.PERSON_PARENTS).orElseThrow()
                .add(net.minecraft.nbt.LongTag.valueOf(2L));
        assertUndecodable(duplicateParent, "a duplicate parent id");

        CompoundTag ancestryCycle = encode(dataWithKinship());
        person(ancestryCycle, 0).getList(PersistedFields.PERSON_PARENTS).orElseThrow()
                .add(net.minecraft.nbt.LongTag.valueOf(3L));
        assertUndecodable(ancestryCycle, "a parent cycle in persisted data");

        CompoundTag missingSpouse = encode(dataWithKinship());
        person(missingSpouse, 0).putLong(PersistedFields.PERSON_SPOUSE, 99L);
        assertUndecodable(missingSpouse, "a missing spouse id");

        CompoundTag ambiguousSpouse = encode(dataWithKinship());
        person(ambiguousSpouse, 0).putLong(PersistedFields.PERSON_SPOUSE, 3L);
        person(ambiguousSpouse, 1).putLong(PersistedFields.PERSON_SPOUSE, 3L);
        assertUndecodable(ambiguousSpouse, "one person claimed by two canonical spouse pairs");
    }

    @Test
    void roundTripsKnownBirthTimesThroughNbtAndWritesUnknownOnesAsAbsence() {
        SimulationData data = dataWithBirthTime();

        CompoundTag encoded = encode(data);

        assertEquals(2_400L, person(encoded, 0).getLong(PersistedFields.PERSON_BIRTH_TICK).orElseThrow(),
                "a known birth is written as an explicit tick");
        assertFalse(person(encoded, 1).contains(PersistedFields.PERSON_BIRTH_TICK),
                "an unknown birth is structural absence, not a default written out");

        SimulationData decoded = decode(encoded);

        assertEquals(data, decoded);
        assertEquals(Optional.of(SimulationTime.of(2_400L)), decoded.people().get(0).birthAt());
        assertTrue(decoded.people().get(1).birthAt().isEmpty());
    }

    /**
     * The v12-to-v13 link through real NBT: people load with unknown birth times, and every fact
     * they did have — kinship included — comes back exactly.
     */
    @Test
    void schemaTwelvePeopleLoadWithUnknownBirthTimesAndAllTheirKinship() {
        CompoundTag writtenByVersionTwelve = encode(dataWithKinship());
        writtenByVersionTwelve.putInt(PersistedFields.DATA_VERSION, 12);
        ListTag people = writtenByVersionTwelve.getList(PersistedFields.PEOPLE).orElseThrow();
        for (Tag tag : people) {
            ((CompoundTag) tag).remove(PersistedFields.PERSON_BIRTH_TICK);
        }

        SimulationData migrated = SimulationDataMigrations.migrate(decode(writtenByVersionTwelve));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertTrue(migrated.people().stream().allMatch(person -> person.birthAt().isEmpty()),
                "a pre-schema-13 person has no historically valid birth time");
        assertEquals(dataWithKinship().people(), migrated.people(),
                "the migration changes no person, including every kinship fact");
    }

    @Test
    void rejectsAKnownBirthTimeAfterTheClockTheDocumentWasWrittenAt() {
        CompoundTag futureBirth = encode(dataWithBirthTime());
        person(futureBirth, 1).putLong(PersistedFields.PERSON_BIRTH_TICK, 1_000_000L);

        assertUndecodable(futureBirth, "a birth later than the document's clock");
    }

    @Test
    void roundTripsDeadPersonAndDeathHistoryThroughNbt() {
        SimulationData data = dataWithDeath();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertEquals(1, decoded.people().size());
        Person dead = decoded.people().get(0);
        assertEquals(PersonId.of(1L), dead.id());
        assertFalse(dead.alive());
        assertFalse(dead.projectionActive());
        assertEquals(2, decoded.history().size());
        PersonDied death = (PersonDied) decoded.history().get(1);
        assertEquals(SimulationTime.of(40L), death.at());
        assertEquals(dead, death.person());
    }

    // ------------------------------------------------------------------------------------------
    // Births
    // ------------------------------------------------------------------------------------------

    /**
     * The whole birth transaction survives the bytes: the person, both parent ids, the household
     * membership and the one fact, whose type is written explicitly rather than inferred.
     */
    @Test
    void roundTripsABirthAndItsPersonBornFactThroughNbt() {
        SimulationData data = dataWithBirth();

        CompoundTag encoded = encode(data);

        ListTag history = encoded.getList(PersistedFields.HISTORY).orElseThrow();
        assertEquals(2, history.size(), "one founding and one birth");
        CompoundTag birthFact = (CompoundTag) history.get(1);
        assertEquals("person_born", birthFact.getString(PersistedFields.HISTORY_TYPE).orElseThrow());
        assertEquals(2_400L, birthFact.getLong(PersistedFields.HISTORY_AT).orElseThrow());
        CompoundTag newborn = birthFact.getCompound(PersistedFields.HISTORY_PERSON).orElseThrow();
        assertEquals(3L, newborn.getLong(PersistedFields.PERSON_ID).orElseThrow());
        assertEquals(2_400L, newborn.getLong(PersistedFields.PERSON_BIRTH_TICK).orElseThrow(),
                "the snapshot carries the exact birth tick as the fact's own time");
        assertEquals(List.of(1L, 2L),
                newborn.getList(PersistedFields.PERSON_PARENTS).orElseThrow().stream()
                        .map(tag -> ((net.minecraft.nbt.LongTag) tag).longValue()).toList());

        SimulationData decoded = decode(encoded);

        assertEquals(data, decoded);
        assertEquals(3, decoded.people().size());
        PersonBorn birth = (PersonBorn) decoded.history().get(1);
        assertEquals(SimulationTime.of(2_400L), birth.at());
        assertEquals(decoded.people().get(2), birth.newborn());
        assertEquals(List.of(PersonId.of(1L), PersonId.of(2L)), birth.newborn().parents(),
                "the fact carries the parent ids the birth recorded");
    }

    /**
     * The v13-to-v14 link through real NBT: a world that recorded a known birth time but predates
     * the fact type keeps the timestamp and gains no fact, because a birth time is evidence of a
     * recorded state, not of a recorded event.
     */
    @Test
    void schemaThirteenDocumentsGainNoBirthFactsButKeepKnownBirthTimes() {
        CompoundTag writtenByVersionThirteen = encode(dataWithBirth());
        writtenByVersionThirteen.putInt(PersistedFields.DATA_VERSION, 13);
        ListTag history = writtenByVersionThirteen.getList(PersistedFields.HISTORY).orElseThrow();
        for (int i = history.size() - 1; i >= 0; i--) {
            if ("person_born".equals(((CompoundTag) history.get(i))
                    .getString(PersistedFields.HISTORY_TYPE).orElse(null))) {
                history.remove(i);
            }
        }

        SimulationData migrated = SimulationDataMigrations.migrate(decode(writtenByVersionThirteen));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(Optional.of(SimulationTime.of(2_400L)), migrated.people().get(2).birthAt(),
                "the known birth time is carried forward untouched");
        assertEquals(1, migrated.history().size(), "no birth fact is invented for a pre-schema-14 world");
        assertTrue(migrated.history().stream().noneMatch(PersonBorn.class::isInstance));
    }

    /** Every birth fact that cannot describe its world is an unreadable document, not a repair job. */
    @Test
    void rejectsBirthFactsThatCannotDescribeTheirWorld() {
        CompoundTag missingPerson = encode(dataWithBirth());
        history(missingPerson, 1).getCompound(PersistedFields.HISTORY_PERSON).orElseThrow()
                .putLong(PersistedFields.PERSON_ID, 99L);
        assertUndecodable(missingPerson, "a birth fact naming a person the world does not have");

        CompoundTag contradictoryTime = encode(dataWithBirth());
        history(contradictoryTime, 1).putLong(PersistedFields.HISTORY_AT, 2_401L);
        assertUndecodable(contradictoryTime,
                "a birth fact whose time disagrees with the person it carries");

        CompoundTag twoBirths = encode(dataWithBirth());
        twoBirths.getList(PersistedFields.HISTORY).orElseThrow().add(history(twoBirths, 1).copy());
        assertUndecodable(twoBirths, "a person with two birth facts");

        CompoundTag deadNewborn = encode(dataWithBirth());
        history(deadNewborn, 1).getCompound(PersistedFields.HISTORY_PERSON).orElseThrow()
                .putBoolean(PersistedFields.PERSON_LIFE_STATE, false);
        assertUndecodable(deadNewborn, "a birth fact carrying a dead person");

        CompoundTag unknownType = encode(dataWithBirth());
        history(unknownType, 1).putString(PersistedFields.HISTORY_TYPE, "person_resurrected");
        assertUndecodable(unknownType, "an unknown historical fact type");
    }

    @Test
    void roundTripsFoundingHistoryThroughNbt() {
        SimulationData data = dataWithHistory();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertEquals(2, decoded.history().size());
        SettlementFounded first = (SettlementFounded) decoded.history().get(0);
        assertEquals(Optional.of("Aquileia"), first.settlement().name());
        assertEquals(WorldDimension.OVERWORLD, first.settlement().location().dimension());
        SettlementFounded second = (SettlementFounded) decoded.history().get(1);
        assertEquals("minecraft:the_nether", second.settlement().location().dimension().id());
    }

    @Test
    void writesLifeStateAndHistoryTypeFieldsExplicitly() {
        CompoundTag encoded = encode(dataWithDeath());
        CompoundTag person = (CompoundTag) encoded.getList(PersistedFields.PEOPLE).orElseThrow().get(0);
        ListTag history = encoded.getList(PersistedFields.HISTORY).orElseThrow();

        assertEquals(false, person.getBoolean(PersistedFields.PERSON_LIFE_STATE).orElseThrow());
        assertEquals("settlement_founded",
                ((CompoundTag) history.get(0)).getString(PersistedFields.HISTORY_TYPE).orElseThrow());
        assertEquals("person_died",
                ((CompoundTag) history.get(1)).getString(PersistedFields.HISTORY_TYPE).orElseThrow());
    }

    /** The on-disk vocabulary is owned by the core, so this pins the glue to {@link PersistedFields}. */
    @Test
    void writesTheFieldNamesTheCoreDeclares() {
        CompoundTag encoded = encode(dataWithHistory());

        assertTrue(encoded.contains(PersistedFields.DATA_VERSION));
        assertTrue(encoded.contains(PersistedFields.TICK));
        assertTrue(encoded.contains(PersistedFields.PEOPLE));
        assertTrue(encoded.contains(PersistedFields.HISTORY));

        ListTag settlements = encoded.getList(PersistedFields.SETTLEMENTS).orElseThrow();
        assertEquals(2, settlements.size());
        for (Tag settlement : settlements) {
            CompoundTag asCompound = (CompoundTag) settlement;
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_ID));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_NAME));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_FOUNDED_AT));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_POPULATION));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_DIMENSION));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_X));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_Z));
        }
        // Written explicitly even when it is the overworld, so a future change of default cannot
        // reinterpret data written today.
        assertEquals(List.of("minecraft:overworld", "minecraft:the_nether"), settlements.stream()
                .map(settlement -> ((CompoundTag) settlement)
                        .getString(PersistedFields.SETTLEMENT_DIMENSION).orElseThrow())
                .toList());

        CompoundTag firstFact = (CompoundTag) encoded.getList(PersistedFields.HISTORY).orElseThrow().get(0);
        assertTrue(firstFact.contains(PersistedFields.HISTORY_TYPE));
        assertTrue(firstFact.contains(PersistedFields.HISTORY_AT));
        assertTrue(firstFact.contains(PersistedFields.HISTORY_SETTLEMENT));
        assertTrue(((CompoundTag) firstFact.get(PersistedFields.HISTORY_SETTLEMENT)).contains(PersistedFields.SETTLEMENT_NAME));
    }

    @Test
    void roundTripsAWorldWithNoSettlementsOrHistoryYet() {
        SimulationData empty = SimulationData.fresh();

        assertEquals(empty, decode(encode(empty)));
    }

    /**
     * A world with nothing in it still has a shape. This is a regression test for a real defect:
     * {@code optionalFieldOf(name, List.of())} omits the field whenever the value equals the default,
     * so the empty history silently vanished from every file this build wrote, leaving a document
     * whose shape depended on a default and which only the version number distinguished from a
     * schema-1 file. Found by loading a real world, not by a test — hence this test.
     */
    @Test
    void alwaysWritesTheListFieldsEvenWhenTheyAreEmpty() {
        CompoundTag encoded = encode(SimulationData.fresh());

        assertTrue(encoded.contains(PersistedFields.SETTLEMENTS));
        assertTrue(encoded.contains(PersistedFields.PEOPLE));
        assertTrue(encoded.contains(PersistedFields.BUILDINGS));
        assertTrue(encoded.contains(PersistedFields.HOUSEHOLDS));
        assertTrue(encoded.contains(PersistedFields.HISTORY));
        assertTrue(encoded.getList(PersistedFields.SETTLEMENTS).orElseThrow().isEmpty());
        assertTrue(encoded.getList(PersistedFields.PEOPLE).orElseThrow().isEmpty());
        assertTrue(encoded.getList(PersistedFields.BUILDINGS).orElseThrow().isEmpty());
        assertTrue(encoded.getList(PersistedFields.HOUSEHOLDS).orElseThrow().isEmpty());
        assertTrue(encoded.getList(PersistedFields.HISTORY).orElseThrow().isEmpty());
        assertEquals(SimulationData.fresh(), decode(encoded));
    }

    /**
     * The compatibility guarantee, at the byte level: a version 1 file has no {@code settlements}
     * field at all, because the build that wrote it had never heard of settlements.
     */
    @Test
    void decodesAversionOneDocumentThatHasNoSettlementsField() {
        CompoundTag writtenByVersionOne = new CompoundTag();
        writtenByVersionOne.putInt(PersistedFields.DATA_VERSION, 1);
        writtenByVersionOne.putLong(PersistedFields.TICK, 12_000L);

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionOne)
                .getOrThrow();
        assertTrue(decoded.settlements().isEmpty());
        assertTrue(decoded.history().isEmpty());

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertTrue(migrated.isCurrent());
        assertEquals(12_000L, migrated.tick());
        assertTrue(migrated.settlements().isEmpty());
        assertTrue(migrated.history().isEmpty());
    }

    /**
     * The upgrade path for the build that shipped settlements but did not yet know about dimensions
     * or history: locations without a dimension meant the overworld, and history stays empty rather
     * than being back-filled from founding times we happen to know.
     */
    @Test
    void decodesAVersionTwoDocumentWithoutDimensionsOrHistory() {
        CompoundTag writtenByVersionTwo = encode(dataWithTwoSettlements());
        writtenByVersionTwo.putInt(PersistedFields.DATA_VERSION, 2);
        writtenByVersionTwo.remove(PersistedFields.HISTORY);
        for (Tag settlement : writtenByVersionTwo.getList(PersistedFields.SETTLEMENTS).orElseThrow()) {
            ((CompoundTag) settlement).remove(PersistedFields.SETTLEMENT_DIMENSION);
        }

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionTwo)
                .getOrThrow();

        for (Settlement settlement : decoded.settlements()) {
            assertEquals(WorldDimension.OVERWORLD, settlement.location().dimension());
        }
        assertTrue(decoded.history().isEmpty());

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertTrue(migrated.isCurrent());
        assertEquals(2, migrated.settlements().size());
        assertTrue(migrated.history().isEmpty(), "migrating must not invent historical facts");
    }

    /**
     * The documented cost of tolerating a missing dimension: a document that lost the field is read
     * as the overworld rather than rejected. Accepted, because the alternative is one decoder per
     * schema version; see {@code docs/adr/0005-dimension-aware-locations.md}.
     */
    @Test
    void readsADocumentWithoutADimensionAsTheOverworld() {
        CompoundTag stripped = encode(dataWithTwoSettlements());
        for (Tag settlement : stripped.getList(PersistedFields.SETTLEMENTS).orElseThrow()) {
            ((CompoundTag) settlement).remove(PersistedFields.SETTLEMENT_DIMENSION);
        }

        SimulationData decoded = SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, stripped).getOrThrow();

        assertEquals(SimulationData.CURRENT_VERSION, decoded.dataVersion());
        for (Settlement settlement : decoded.settlements()) {
            assertEquals(WorldDimension.OVERWORLD, settlement.location().dimension());
        }
    }

    /**
     * The upgrade path for the build that shipped history: a version 3 document has neither a
     * population nor a subsistence capacity field anywhere, and every settlement it does have — and
     * every settlement its founding facts carry — takes the founding baselines. The baselines are
     * written back on the next save, and no time is credited for however long the world has been
     * running.
     */
    @Test
    void decodesAVersionThreeDocumentWithoutPopulationOrCapacityUsingTheFoundingBaselines() {
        CompoundTag writtenByVersionThree = encode(dataWithHistory());
        writtenByVersionThree.putInt(PersistedFields.DATA_VERSION, 3);
        stripDemographicFields(writtenByVersionThree.getList(PersistedFields.SETTLEMENTS).orElseThrow());
        for (Tag fact : writtenByVersionThree.getList(PersistedFields.HISTORY).orElseThrow()) {
            stripDemographicFields(
                    ((CompoundTag) fact).getCompound(PersistedFields.HISTORY_SETTLEMENT).orElseThrow());
        }

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionThree)
                .getOrThrow();

        assertEquals(3, decoded.dataVersion());
        for (Settlement settlement : decoded.settlements()) {
            assertEquals(Settlement.INITIAL_POPULATION, settlement.population());
            assertEquals(Settlement.INITIAL_CAPACITY, settlement.subsistenceCapacity());
        }
        for (HistoricalFact fact : decoded.history()) {
            Settlement founded = ((SettlementFounded) fact).settlement();
            assertEquals(Settlement.INITIAL_POPULATION, founded.population());
            assertEquals(Settlement.INITIAL_CAPACITY, founded.subsistenceCapacity());
        }

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertTrue(migrated.isCurrent());
        assertEquals(2, migrated.settlements().size());
        assertEquals(2, migrated.history().size());
        for (Settlement settlement : migrated.settlements()) {
            assertEquals(Settlement.INITIAL_POPULATION, settlement.population());
            assertEquals(Settlement.INITIAL_CAPACITY, settlement.subsistenceCapacity());
        }
    }

    /**
     * The seed is written explicitly, even when it is the default, so a file this build writes
     * describes its own reproducibility rather than leaving a reader to infer it from a constant.
     */
    @Test
    void alwaysWritesTheSeedEvenWhenItIsTheDefault() {
        CompoundTag encoded = encode(SimulationData.fresh());

        assertTrue(encoded.contains(PersistedFields.SEED),
                "the seed must be written, or a reader has to guess how this world was generated");
        assertEquals(SimulationData.DEFAULT_SEED,
                encoded.getLong(PersistedFields.SEED).orElseThrow());
    }

    /** A chosen seed survives the NBT round trip exactly, rather than being defaulted on read. */
    @Test
    void roundTripsAChosenSeedUnchanged() {
        SimulationData data = new SimulationData(
                SimulationData.CURRENT_VERSION, 4800L, SEED, List.of(), List.of());

        SimulationData decoded = decode(encode(data));

        assertEquals(SEED, decoded.seed());
        assertEquals(SEED, decode(encode(decoded)).seed());
    }

    @Test
    void decodesAVersionSevenWithoutLifeStateOrFactTypesAsLivingWithFoundingHistory() {
        CompoundTag writtenByVersionSeven = encode(dataWithLivingPersonAndFoundingHistory());
        writtenByVersionSeven.putInt(PersistedFields.DATA_VERSION, 7);
        for (Tag person : writtenByVersionSeven.getList(PersistedFields.PEOPLE).orElseThrow()) {
            ((CompoundTag) person).remove(PersistedFields.PERSON_LIFE_STATE);
        }
        for (Tag fact : writtenByVersionSeven.getList(PersistedFields.HISTORY).orElseThrow()) {
            ((CompoundTag) fact).remove(PersistedFields.HISTORY_TYPE);
        }

        SimulationData decoded = decode(writtenByVersionSeven);
        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(1, migrated.people().size());
        assertTrue(migrated.people().get(0).alive());
        assertEquals(1, migrated.history().size());
        assertEquals(SettlementFounded.class, migrated.history().get(0).getClass());
    }

    @Test
    void decodesAVersionSixDocumentWithoutPeopleUsingAnEmptyList() {
        CompoundTag writtenByVersionSix = encode(dataWithTwoSettlements());
        writtenByVersionSix.putInt(PersistedFields.DATA_VERSION, 6);
        writtenByVersionSix.remove(PersistedFields.PEOPLE);

        SimulationData decoded = decode(writtenByVersionSix);
        assertEquals(6, decoded.dataVersion());
        assertTrue(decoded.people().isEmpty());

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);
        assertTrue(migrated.isCurrent());
        assertTrue(migrated.people().isEmpty());
        assertEquals(2, migrated.settlements().size());
    }

    /**
     * The upgrade path for the build that shipped subsistence capacity but no seed: a version 5
     * document has no seed anywhere, and the world takes the one documented legacy seed.
     *
     * <p>The point of the test is the absence. There is nothing in a v5 file to recover a seed from,
     * so a decoder that invented one — from the tick, the settlements, anything — would pass a
     * round-trip test and fail here. Every seedless world gets the same constant, which is what
     * makes an upgraded world's evolution reproducible across installs.
     */
    @Test
    void decodesAVersionFiveDocumentWithoutASeedUsingTheLegacyDefault() {
        CompoundTag writtenByVersionFive = encode(dataWithTwoSettlements());
        writtenByVersionFive.putInt(PersistedFields.DATA_VERSION, 5);
        writtenByVersionFive.remove(PersistedFields.SEED);

        assertFalse(writtenByVersionFive.contains(PersistedFields.SEED),
                "the fixture must actually lack a seed, or this proves nothing");

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionFive)
                .getOrThrow();

        assertEquals(5, decoded.dataVersion());
        assertEquals(SimulationData.DEFAULT_SEED, decoded.seed());
        assertEquals(2, decoded.settlements().size());

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertTrue(migrated.isCurrent());
        assertEquals(SimulationData.DEFAULT_SEED, migrated.seed(),
                "a seedless world must keep the documented default after migration");
    }

    /** Re-saving a migrated seedless document writes the legacy seed explicitly. */
    @Test
    void reSavingAVersionFiveDocumentWritesTheLegacySeedExplicitly() {
        CompoundTag writtenByVersionFive = encode(dataWithTwoSettlements());
        writtenByVersionFive.putInt(PersistedFields.DATA_VERSION, 5);
        writtenByVersionFive.remove(PersistedFields.SEED);

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionFive)
                .getOrThrow();
        CompoundTag reSaved = encode(SimulationDataMigrations.migrate(decoded));

        assertEquals(SimulationData.CURRENT_VERSION, reSaved.getInt(PersistedFields.DATA_VERSION).orElseThrow());
        assertEquals(SimulationData.DEFAULT_SEED, reSaved.getLong(PersistedFields.SEED).orElseThrow(),
                "the legacy seed must be written out, so the next build reads a value rather than a default");
    }

    /** A v1 file has no seed either, and takes the same default: every seedless world agrees. */
    @Test
    void aVersionOneDocumentAlsoTakesTheLegacySeed() {
        CompoundTag writtenByVersionOne = new CompoundTag();
        writtenByVersionOne.putInt(PersistedFields.DATA_VERSION, 1);
        writtenByVersionOne.putLong(PersistedFields.TICK, 12_000L);

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionOne)
                .getOrThrow();

        assertEquals(SimulationData.DEFAULT_SEED, decoded.seed());
        assertEquals(SimulationData.DEFAULT_SEED, SimulationDataMigrations.migrate(decoded).seed());
    }

    /** A negative seed is legal: the whole long range is usable and nothing sorts or compares it. */
    @Test
    void acceptsANegativeSeed() {
        SimulationData data = new SimulationData(
                SimulationData.CURRENT_VERSION, 0L, Long.MIN_VALUE, List.of(), List.of());

        assertEquals(Long.MIN_VALUE, decode(encode(data)).seed());
    }

    /**
     * Two worlds that differ only in their seed encode to different documents, so the seed is
     * genuinely part of the saved state rather than a field that happens to be written.
     */
    @Test
    void twoSeedsEncodeToDifferentDocuments() {
        CompoundTag first = encode(new SimulationData(
                SimulationData.CURRENT_VERSION, 0L, 1L, List.of(), List.of()));
        CompoundTag second = encode(new SimulationData(
                SimulationData.CURRENT_VERSION, 0L, 2L, List.of(), List.of()));

        assertNotEquals(first, second);
    }

    /**
     * The upgrade path for the build that shipped population but not subsistence capacity: a version
     * 4 document has a population on every settlement and no capacity, and the capacity takes the
     * founding baseline rather than being rejected or invented per settlement. The saved population
     * is kept exactly, so a world at its old equilibrium resumes where it was.
     */
    @Test
    void decodesAVersionFourDocumentWithoutCapacityUsingTheFoundingBaseline() {
        CompoundTag writtenByVersionFour = encode(dataWithTwoSettlements());
        writtenByVersionFour.putInt(PersistedFields.DATA_VERSION, 4);
        stripCapacity(writtenByVersionFour.getList(PersistedFields.SETTLEMENTS).orElseThrow());
        for (Tag settlement : writtenByVersionFour.getList(PersistedFields.SETTLEMENTS).orElseThrow()) {
            ((CompoundTag) settlement).putLong(PersistedFields.SETTLEMENT_POPULATION, 137L);
        }

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionFour)
                .getOrThrow();

        assertEquals(4, decoded.dataVersion());
        for (Settlement settlement : decoded.settlements()) {
            assertEquals(137L, settlement.population());
            assertEquals(Settlement.INITIAL_CAPACITY, settlement.subsistenceCapacity());
        }

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertTrue(migrated.isCurrent());
        assertEquals(2, migrated.settlements().size());
        for (Settlement settlement : migrated.settlements()) {
            assertEquals(137L, settlement.population());
            assertEquals(Settlement.INITIAL_CAPACITY, settlement.subsistenceCapacity());
        }
    }

    /** A v4 file is rewritten as v5 with the capacity actually present, not merely defaulted. */
    @Test
    void reSavingAVersionFourDocumentWritesTheFoundingCapacityExplicitly() {
        CompoundTag writtenByVersionFour = encode(dataWithTwoSettlements());
        writtenByVersionFour.putInt(PersistedFields.DATA_VERSION, 4);
        stripCapacity(writtenByVersionFour.getList(PersistedFields.SETTLEMENTS).orElseThrow());

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionFour)
                .getOrThrow();
        CompoundTag reSaved = encode(SimulationDataMigrations.migrate(decoded));

        assertEquals(SimulationData.CURRENT_VERSION, reSaved.getInt(PersistedFields.DATA_VERSION).orElseThrow());
        for (Tag settlement : reSaved.getList(PersistedFields.SETTLEMENTS).orElseThrow()) {
            CompoundTag asCompound = (CompoundTag) settlement;
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY),
                    "the baseline must be written explicitly so the next build does not have to guess");
            assertEquals(Settlement.INITIAL_CAPACITY,
                    asCompound.getLong(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY).orElseThrow());
        }
    }

    /**
     * A negative capacity is a corrupt file, not a settlement that needs clamping. Repairing it
     * would silently invent a number of people the file never claimed the settlement could feed.
     */
    @Test
    void rejectsANegativeCapacityInsteadOfClampingIt() {
        CompoundTag corrupted = encode(dataWithTwoSettlements());
        ((CompoundTag) corrupted.getList(PersistedFields.SETTLEMENTS).orElseThrow().get(0))
                .putLong(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY, -1L);

        assertThrows(RuntimeException.class, () -> SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, corrupted));
    }

    /** Zero capacity is a legal, meaningful value: a settlement whose conditions support nobody. */
    @Test
    void acceptsAZeroCapacityAsWritten() {
        CompoundTag tagged = encode(dataWithTwoSettlements());
        ((CompoundTag) tagged.getList(PersistedFields.SETTLEMENTS).orElseThrow().get(0))
                .putLong(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY, 0L);

        SimulationData decoded = decode(tagged);

        assertEquals(0L, decoded.settlements().get(0).subsistenceCapacity());
    }

    /**
     * A negative population is a corrupt file, not a settlement that needs clamping. Repairing it
     * would let a world silently grow from a value the player never had.
     */
    @Test
    void rejectsANegativePopulationInsteadOfClampingIt() {
        CompoundTag corrupted = encode(dataWithTwoSettlements());
        ((CompoundTag) corrupted.getList(PersistedFields.SETTLEMENTS).orElseThrow().get(0))
                .putLong(PersistedFields.SETTLEMENT_POPULATION, -1L);

        assertThrows(RuntimeException.class, () -> SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, corrupted));
    }

    /**
     * Determinism, at the byte level: two independently built and independently simulated worlds
     * encode to the same document. This is the property the whole "no random numbers, no per-tick
     * scanning, creation-ordered snapshots" discipline exists to protect, and it is cheap to assert
     * at this layer because the encoder is right here.
     */
    @Test
    void twoIdenticalSimulationRunsEncodeToIdenticalBytes() {
        CompoundTag first = encode(runOneSimulatedYear());
        CompoundTag second = encode(runOneSimulatedYear());

        assertEquals(first, second);
    }

    private static void stripDemographicFields(ListTag settlements) {
        for (Tag settlement : settlements) {
            stripDemographicFields((CompoundTag) settlement);
        }
    }

    private static void stripDemographicFields(CompoundTag settlement) {
        settlement.remove(PersistedFields.SETTLEMENT_POPULATION);
        settlement.remove(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY);
    }

    private static void stripCapacity(ListTag settlements) {
        for (Tag settlement : settlements) {
            ((CompoundTag) settlement).remove(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY);
        }
    }

    /** Built by simulation and advanced a simulated year, with no hand-written state. */
    private static SimulationData runOneSimulatedYear() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history),
                List.of());
        simulation.restoreTick(1200L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        for (int day = 0; day < 365; day++) {
            long ticks = SimulationTime.TICKS_PER_DAY;
            for (long i = 0L; i < ticks; i++) {
                simulation.tick();
            }
        }
        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED, settlements.all(), history.all());
    }

    /**
     * Bad data must fail loudly rather than be repaired into something plausible. Whether the
     * core's constructor throws or the codec converts it into a decode error, the loader sees an
     * exception and treats the file as unreadable — which is the point.
     */
    @Test
    void rejectsInvalidValuesInsteadOfRepairingThem() {
        CompoundTag corrupted = encode(dataWithTwoSettlements());
        corrupted.putLong(PersistedFields.TICK, -1L);

        assertThrows(RuntimeException.class, () -> SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, corrupted));
    }

    /** A fact whose settlement disagrees about the founding time is not a fact we can load. */
    @Test
    void rejectsAFoundingFactThatContradictsItsSettlement() {
        CompoundTag corrupted = encode(dataWithHistory());
        ListTag history = corrupted.getList(PersistedFields.HISTORY).orElseThrow();
        ((CompoundTag) history.get(0)).putLong(PersistedFields.HISTORY_AT, 99_999L);

        assertThrows(RuntimeException.class, () -> SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, corrupted));
    }

    private static SimulationData dataWithKinship() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        settlements.create("Ravenna", SimulationTime.of(3600L),
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));
        Person lowerSpouse = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), true, 4L, false,
                List.of(), Optional.of(PersonId.of(2L)));
        Person higherSpouse = new Person(PersonId.of(2L), "Marco", SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty());
        Person child = new Person(PersonId.of(3L), "Child", SettlementId.of(2L), true, 0L, false,
                List.of(PersonId.of(2L), PersonId.of(1L)), Optional.empty());
        Person grandchild = new Person(PersonId.of(4L), "Grandchild", SettlementId.of(2L), false, 0L, false,
                List.of(PersonId.of(3L)), Optional.empty());
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, settlements.all(),
                List.of(lowerSpouse, higherSpouse, child, grandchild), List.of(), List.of(), List.of());
    }

    /**
     * One settlement, six people and three relationships: two that ended, one of them dated and one
     * whose end nobody recorded, and one that is still current.
     *
     * <p>Built as a document rather than simulated, because what is under test here is the vocabulary
     * and not the transition that writes it: the death path is exercised in
     * {@code RelationshipLifecycleTest}, and this fixture exists so the codec meets an undated record
     * as well as a dated one.
     */
    private static SimulationData dataWithEndedPairs() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        Person widow = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(2_400L)));
        Person dead = new Person(PersonId.of(2L), "Marco", SettlementId.of(1L), false, 0L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(2_500L)));
        Person widower = new Person(PersonId.of(3L), "Tullia", SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(2_600L)));
        Person alsoDead = new Person(PersonId.of(4L), "Publia", SettlementId.of(1L), false, 0L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(2_700L)));
        Person spouse = new Person(PersonId.of(5L), "Vero", SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.of(PersonId.of(6L)), Optional.of(SimulationTime.of(2_800L)));
        Person partner = new Person(PersonId.of(6L), "Claudia", SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(2_900L)));
        return new SimulationData(SimulationData.CURRENT_VERSION, 4_800L, SEED, settlements.all(),
                List.of(widow, dead, widower, alsoDead, spouse, partner), List.of(), List.of(),
                List.of(),
                List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.empty()),
                        new EndedPair(PersonId.of(3L), PersonId.of(4L),
                                Optional.of(SimulationTime.of(4_000L)))));
    }

    /** Two people: one with a known birth, one whose birth time is structurally unknown. */
    private static SimulationData dataWithBirthTime() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        Person born = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), true, 4L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(2_400L)));
        Person unknown = new Person(PersonId.of(2L), "Marco", SettlementId.of(1L), true, 0L, false);
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, settlements.all(),
                List.of(born, unknown), List.of(), List.of(), List.of());
    }

    // ----------------------------------------------------------------------------------------
    // Reproductive classification: schema 21
    // ----------------------------------------------------------------------------------------

    @Test
    void roundTripsEveryRecordedBiologicalClassificationAndWritesUnknownOnesAsAbsence() {
        SimulationData data = dataWithBiologicalClassifications();

        CompoundTag encoded = encode(data);

        assertEquals("male", person(encoded, 0).getString(PersistedFields.PERSON_SEX).orElseThrow());
        assertEquals("intersex", person(encoded, 1).getString(PersistedFields.PERSON_SEX).orElseThrow());
        assertFalse(person(encoded, 2).contains(PersistedFields.PERSON_SEX),
                "an unknown classification is structural absence, not a default written out");

        SimulationData decoded = decode(encoded);

        assertEquals(data, decoded);
        assertEquals(Optional.of(BiologicalSex.MALE), decoded.people().get(0).biologicalSex());
        assertEquals(Optional.of(BiologicalSex.INTERSEX), decoded.people().get(1).biologicalSex());
        assertTrue(decoded.people().get(2).biologicalSex().isEmpty(),
                "and the unknown-versus-known distinction survives a save and a load");
    }

    /**
     * The v20-to-v21 link through real NBT: every legacy person loads with an unknown
     * classification, and everything else about them comes back exactly.
     *
     * <p>The fixture is chosen so every tempting inference has something to infer from — a name, a
     * spouse, a parent, a known birth time — and the assertion is that none of it produced a value.
     * The unknown survives as unknown rather than being normalised away, which is the whole claim.
     */
    @Test
    void schemaTwentyPeopleLoadWithUnknownBiologicalClassifications() {
        CompoundTag writtenByVersionTwenty = encode(dataWithBiologicalClassifications());
        writtenByVersionTwenty.putInt(PersistedFields.DATA_VERSION, 20);
        ListTag people = writtenByVersionTwenty.getList(PersistedFields.PEOPLE).orElseThrow();
        for (Tag tag : people) {
            ((CompoundTag) tag).remove(PersistedFields.PERSON_SEX);
        }

        SimulationData migrated = SimulationDataMigrations.migrate(decode(writtenByVersionTwenty));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertTrue(migrated.people().stream().allMatch(person -> person.biologicalSex().isEmpty()),
                "a pre-schema-21 person has no recorded biology and is not given one");
        assertEquals(3, migrated.people().size(), "and no person was created, removed or reordered");
    }

    @Test
    void aClassificationThisBuildDoesNotKnowMakesTheFileUnreadable() {
        for (String written : List.of("unknown", "other", "MALE", "")) {
            CompoundTag corrupt = encode(dataWithBiologicalClassifications());
            person(corrupt, 0).putString(PersistedFields.PERSON_SEX, written);

            assertUndecodable(corrupt,
                    "a person recorded as \"" + written + "\" must not decode as some other"
                            + " classification, and must not be silently read as unknown");
        }
    }

    private static SimulationData dataWithBiologicalClassifications() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        Person father = new Person(PersonId.of(1L), Optional.of("Aulus"), SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(2_400L)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.of(BiologicalSex.MALE));
        Person mother = new Person(PersonId.of(2L), Optional.of("Lucia"), SettlementId.of(1L), true, 0L, false,
                List.of(PersonId.of(1L)), Optional.empty(), Optional.of(SimulationTime.of(2_500L)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.of(BiologicalSex.INTERSEX));
        Person unknown = new Person(PersonId.of(3L), Optional.of("Rhea"), SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.UNASSIGNED, Optional.empty());
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, settlements.all(),
                List.of(father, mother, unknown), List.of(), List.of(), List.of());
    }

    // Human name: schema 22
    // ----------------------------------------------------------------------------------------

    @Test
    void roundTripsKnownNamesAndWritesAnAbsentOneAsNoFieldAtAll() {
        SimulationData data = dataWithNames();

        CompoundTag encoded = encode(data);

        assertEquals("Aulus", person(encoded, 0).getString(PersistedFields.PERSON_NAME).orElseThrow());
        assertEquals("Berta", person(encoded, 1).getString(PersistedFields.PERSON_NAME).orElseThrow());
        assertFalse(person(encoded, 2).contains(PersistedFields.PERSON_NAME),
                "an unknown name is the absence of the field: a file that wrote \"\" or a derived"
                        + " \"Person #3\" here would be asserting a name nobody has");

        SimulationData decoded = decode(encoded);

        assertEquals(data, decoded);
        assertEquals(Optional.of("Aulus"), decoded.people().get(0).name());
        assertEquals(Optional.of("Berta"), decoded.people().get(1).name(),
                "and two people with the same name are two records, not a duplicate to resolve");
        assertTrue(decoded.people().get(2).name().isEmpty(),
                "the known-versus-absent distinction survives a save and a load");
    }

    /**
     * The v21-to-v22 link through real NBT: every legacy person keeps the name it had.
     *
     * <p>The step could have done real work and deliberately does none. A schema 21 world is one in
     * which no person was ever unnamed, and the temptation this schema creates is to normalise it —
     * to invent an absent name for anyone who looks incomplete, or to rewrite a name that looks
     * technical into a human one. Both directions are fabrication, so the assertion is that every
     * name arrived byte for byte as it left.
     */
    @Test
    void schemaTwentyOnePeopleLoadWithEveryNameExactlyAsItWas() {
        CompoundTag writtenByVersionTwentyOne = encode(dataWithNames());
        writtenByVersionTwentyOne.putInt(PersistedFields.DATA_VERSION, 21);
        // A schema 21 file cannot contain an unnamed person, so give the third one a name here: this
        // is the person the migration would have had to "complete" if it were the kind of step that
        // normalises, and the assertion below is that it simply did not.
        List<PersonId> ids = List.of(PersonId.of(1L), PersonId.of(2L), PersonId.of(3L));
        for (int index = 0; index < ids.size(); index++) {
            person(writtenByVersionTwentyOne, index).putString(PersistedFields.PERSON_NAME,
                    index == 2 ? "Cyril" : person(writtenByVersionTwentyOne, index)
                            .getString(PersistedFields.PERSON_NAME).orElseThrow());
        }

        SimulationData migrated = SimulationDataMigrations.migrate(
                decode(writtenByVersionTwentyOne));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(List.of("Aulus", "Berta", "Cyril"),
                migrated.people().stream().map(person -> person.name().orElseThrow()).toList(),
                "a pre-schema-22 person was named, because the schema made it mandatory, and the"
                        + " migration neither changed nor completed any of them");
        assertTrue(migrated.people().stream().noneMatch(person -> person.name().isEmpty()),
                "and nobody was quietly left unknown: the absence this schema can express is one a"
                        + " caller has to state, not one a file is retrofitted with");
    }

    @Test
    void aNameThisBuildCannotAcceptMakesTheFileUnreadable() {
        for (String written : List.of("", " ", "A".repeat(65), "Ada Lovelace")) {
            CompoundTag corrupt = encode(dataWithNames());
            person(corrupt, 0).putString(PersistedFields.PERSON_NAME, written);

            assertUndecodable(corrupt,
                    "a person recorded as \"" + written + "\" must fail rather than decode as"
                            + " unknown: a malformed name is a file this build cannot trust, not a"
                            + " gap in the record to be papered over");
        }
    }

    private static SimulationData dataWithNames() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        Person first = new Person(PersonId.of(1L), Optional.of("Aulus"), SettlementId.of(1L), true, 0L,
                false, List.of(), Optional.empty(), Optional.of(SimulationTime.of(2_400L)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
        Person second = new Person(PersonId.of(2L), Optional.of("Berta"), SettlementId.of(1L), true, 0L,
                false, List.of(), Optional.empty(), Optional.of(SimulationTime.of(2_500L)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
        Person unnamed = new Person(PersonId.of(3L), Optional.empty(), SettlementId.of(1L), true, 0L,
                false, List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.UNASSIGNED, Optional.empty());
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, settlements.all(),
                List.of(first, second, unnamed), List.of(), List.of(), List.of());
    }

    // ----------------------------------------------------------------------------------------
    // Resources: schema 18
    // ----------------------------------------------------------------------------------------

    @Test
    void roundTripsResourceQuantitiesThroughNbt() {
        SimulationData data = dataWithResources();

        CompoundTag encoded = encode(data);
        ListTag written = resources(encoded, 0);
        assertEquals(2, written.size(), "both recorded kinds are written, in vocabulary order");
        assertEquals("food", kindOf(written, 0));
        assertEquals(900L, quantityOf(written, 0));
        assertEquals("timber", kindOf(written, 1));
        assertEquals(5L, quantityOf(written, 1));

        SimulationData decoded = decode(encoded);
        assertEquals(data, decoded, "and the document round trips exactly");
        assertEquals(900L, decoded.settlements().get(0).resources().quantity(ResourceKind.FOOD));
        assertEquals(5L, decoded.settlements().get(0).resources().quantity(ResourceKind.TIMBER));
    }

    @Test
    void aZeroQuantityIsWrittenRatherThanDropped() {
        // "Has run out" and "never had any" are different states, and the second is already the
        // empty ledger. If zeros were not written, a settlement that was credited and spent
        // everything would come back indistinguishable from one nobody ever credited.
        CompoundTag encoded = encode(dataWithResources());
        ListTag written = resources(encoded, 1);

        assertEquals(1, written.size(), "the zero is a row, not an absence");
        assertEquals(0L, quantityOf(written, 0));
        assertEquals(0L, decode(encoded).settlements().get(1).resources().quantity(ResourceKind.FOOD));
    }

    @Test
    void anEmptyLedgerIsWrittenAsAnEmptyListRatherThanOmitted() {
        CompoundTag encoded = encode(dataWithTwoSettlements());

        assertTrue(encoded.getList(PersistedFields.SETTLEMENTS).orElseThrow().size() == 2,
                "the fixture really does hold two settlements");
        assertEquals(0, resources(encoded, 0).size(),
                "an empty ledger is written explicitly, so a file never depends on a reader's default");
    }

    @Test
    void aSchemaSeventeenSettlementLoadsWithNoResources() {
        // The migration path, end to end through the real bytes: a file written before the field
        // existed decodes as a settlement holding nothing, and nothing is inferred for it.
        CompoundTag writtenByVersionSeventeen = encode(dataWithTwoSettlements());
        ((CompoundTag) writtenByVersionSeventeen.getList(PersistedFields.SETTLEMENTS).orElseThrow().get(0))
                .remove(PersistedFields.SETTLEMENT_RESOURCES);
        writtenByVersionSeventeen.putInt(PersistedFields.DATA_VERSION, 17);

        SimulationData original = dataWithTwoSettlements();
        SimulationData migrated = SimulationDataMigrations.migrate(decode(writtenByVersionSeventeen));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        Settlement legacy = migrated.settlements().get(0);
        assertTrue(legacy.resources().isEmpty());
        assertEquals(0L, legacy.resources().quantity(ResourceKind.FOOD));
        assertEquals(original.settlements().get(0), legacy,
                "and nothing else about the record is disturbed by the upgrade");
        assertEquals(Settlement.INITIAL_CAPACITY, legacy.subsistenceCapacity());
    }

    @Test
    void rejectsAnUnknownResourceKind() {
        CompoundTag corrupt = encode(dataWithResources());
        ((CompoundTag) resources(corrupt, 0).get(0))
                .putString(PersistedFields.RESOURCE_KIND, "grain");

        // The file becomes unreadable, which is the state the loader already knows how to handle: it
        // keeps the file and starts read-only. Substituting food for grain would be the worst
        // possible reading of a corrupt file — a world quietly lying about its own stocks.
        assertThrows(RuntimeException.class, () -> decode(corrupt),
                "an unknown resource name is not a resource this build can read");
    }

    @Test
    void rejectsANegativeQuantity() {
        CompoundTag corrupt = encode(dataWithResources());
        ((CompoundTag) resources(corrupt, 0).get(0))
                .putLong(PersistedFields.RESOURCE_QUANTITY, -5L);

        assertThrows(IllegalArgumentException.class, () -> decode(corrupt),
                "a negative quantity is not a state the ledger can hold, so the file is unreadable");
    }

    @Test
    void rejectsTheSameResourceStatedTwice() {
        CompoundTag corrupt = encode(dataWithResources());
        ListTag list = resources(corrupt, 0);
        CompoundTag second = (CompoundTag) list.get(0).copy();
        second.putLong(PersistedFields.RESOURCE_QUANTITY, 7L);
        list.add(second);

        // Ten food and then five food is not a file with an ordering problem; it is a file whose
        // meaning is not knowable. Resolving it either way would be inventing data.
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> decode(corrupt));
        assertTrue(thrown.getMessage().contains("food"), thrown.getMessage());
    }

    @Test
    void anOversizedQuantityIsRefusedRatherThanTruncated() {
        CompoundTag corrupt = encode(dataWithResources());
        ((CompoundTag) resources(corrupt, 0).get(0))
                .putLong(PersistedFields.RESOURCE_QUANTITY, Long.MAX_VALUE);

        // A quantity of Long.MAX_VALUE is legal, so this is the boundary rather than a rejection; the
        // round trip is what proves the extreme value is not clipped on the way through the file.
        assertEquals(Long.MAX_VALUE,
                decode(corrupt).settlements().get(0).resources().quantity(ResourceKind.FOOD));
    }

    /** One settlement's stored quantities, as the file holds them. */
    private static ListTag resources(CompoundTag document, int settlementIndex) {
        CompoundTag settlement = (CompoundTag) document.getList(PersistedFields.SETTLEMENTS)
                .orElseThrow().get(settlementIndex);
        return settlement.getList(PersistedFields.SETTLEMENT_RESOURCES).orElseThrow();
    }

    /** The resource name one stored quantity was written under. */
    private static String kindOf(ListTag stored, int index) {
        return ((CompoundTag) stored.get(index)).getString(PersistedFields.RESOURCE_KIND).orElseThrow();
    }

    /** The whole number one stored quantity was written with. */
    private static long quantityOf(ListTag stored, int index) {
        return ((CompoundTag) stored.get(index)).getLong(PersistedFields.RESOURCE_QUANTITY).orElseThrow();
    }

    /** True when the codec reported an error rather than raising, whichever path it took. */
    private static boolean threwWhileDecoding(CompoundTag corrupt) {
        try {
            decode(corrupt);
            return false;
        } catch (RuntimeException expected) {
            return true;
        }
    }

    /**
     * Three settlements' worth of ledger states: credited, spent to zero, and never credited.
     *
     * <p>Timber is credited before food deliberately, so the file's own order is the reverse of the
     * declaration order and a reader that trusted the file's order would be caught.
     */
    private static SimulationData dataWithResources() {
        List<Settlement> settlements = List.of(
                new Settlement(SettlementId.of(1L), "Aquileia", SimulationTime.of(1200L),
                        WorldPosition.overworld(64, -32), 137L, 200L,
                        ResourceLedger.EMPTY.credited(ResourceKind.TIMBER, 5L)
                                .credited(ResourceKind.FOOD, 900L)),
                new Settlement(SettlementId.of(2L), "Roma", SimulationTime.of(2400L),
                        WorldPosition.overworld(-40, 200), 40L, 60L,
                        ResourceLedger.of(ResourceKind.FOOD, 4L).debited(ResourceKind.FOOD, 4L)),
                new Settlement(SettlementId.of(3L), "Antium", SimulationTime.of(3600L),
                        WorldPosition.overworld(8, 8), 12L, 30L, ResourceLedger.EMPTY));
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, settlements,
                List.of(), List.of(), List.of(), List.of());
    }

    private static SimulationData dataWithTwoSettlements() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        settlements.create("Ravenna", SimulationTime.of(3600L),
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, settlements.all(), List.of());
    }

    /** Built through the simulation, so the history under test is history the model actually produced. */
    private static SimulationData dataWithPeople() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        Person person = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), 4L, true);
        return new SimulationData(
                SimulationData.CURRENT_VERSION, 4800L, SEED, settlements.all(), List.of(person), List.of());
    }

    /** Built through the typed death operation, including its single historical fact. */
    private static SimulationData dataWithDeath() {
        Persons people = Persons.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(), history,
                        new SimulationRandom(SEED), people),
                List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        Person materialized = simulation.materializePerson(
                simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty()).id());
        simulation.restoreTick(40L);
        if (!simulation.recordPersonDeath(materialized.id(), materialized.projectionEpoch())) {
            throw new AssertionError("the current projection death must be recorded");
        }
        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED,
                simulation.settlements().all(), people.all(), history.all());
    }

    private static SimulationData dataWithLivingPersonAndFoundingHistory() {
        Persons people = Persons.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(), history,
                        new SimulationRandom(SEED), people),
                List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED,
                simulation.settlements().all(), people.all(), history.all());
    }

    /** Built through the typed birth transaction, including the one fact it records. */
    private static SimulationData dataWithBirth() {
        Persons people = Persons.empty();
        Households households = Households.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(), history,
                        new SimulationRandom(SEED), people, Buildings.empty(), households),
                List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        Person lucia = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        Person marco = simulation.createPerson("Marco", SettlementId.of(1L), Optional.empty());
        Household household = simulation.createHousehold(SettlementId.of(1L));
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.restoreTick(2_400L);
        simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());
        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED,
                simulation.settlements().all(), people.all(), simulation.buildings().all(),
                households.all(), history.all());
    }

    private static SimulationData dataWithHistory() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history), List.of());

        simulation.restoreTick(1200L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        for (int i = 0; i < 2400; i++) {
            simulation.tick();
        }
        simulation.foundSettlement("Ravenna",
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));

        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED, settlements.all(), history.all());
    }

    // ------------------------------------------------------------------------------------------
    // Buildings
    // ------------------------------------------------------------------------------------------

    /**
     * A building and its projection progress survive the round trip unchanged.
     *
     * <p>Progress is the only thing a projection changes about a building, so if this round trips,
     * a half-built world reloads as a half-built world rather than restarting its projection.
     */
    @Test
    void roundTripsABuildingWithItsProjectionProgress() {
        SimulationData data = dataWithConflictedBuilding();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertEquals(1, decoded.buildings().size());
        Building building = decoded.buildings().get(0);
        assertEquals(BuildingId.of(1L), building.id());
        assertEquals(BuildingType.HALL, building.type());
        assertEquals(SettlementId.of(1L), building.settlementId());
        assertEquals(WorldPosition.overworld(100, 200), building.anchor());
        assertEquals(70, building.baseY());
        assertEquals(BuildingProjection.Status.CONFLICTED, building.projection().status());
        assertEquals(1, building.projection().confirmedCount());
        assertEquals(new BuildingProjection.Conflict(1, 0, 0, BlockKind.UNMANAGED),
                building.projection().conflict().orElseThrow());
    }

    /** A building saved with no blocks near it still records its whole logical identity. */
    @Test
    void roundTripsABuildingThatWasNeverProjected() {
        SimulationData decoded = decode(encode(dataWithBuilding()));

        Building building = decoded.buildings().get(0);
        assertEquals(BuildingProjection.Status.NOT_STARTED, building.projection().status());
        assertEquals(0L, building.projection().claimedMask());
        assertEquals(0L, building.construction().work());
        assertTrue(building.projection().conflict().isEmpty());
    }

    /**
     * Construction progress survives the round trip at every point in its life, because a building
     * that was half built when the server stopped must be half built when it starts again.
     */
    @Test
    void roundTripsConstructionProgressAtEveryStage() {
        for (long work = 0L; work <= Construction.DEFAULT_REQUIRED_WORK; work++) {
            SimulationData data = dataWithBuildingAtConstructionWork(work);

            Building building = decode(encode(data)).buildings().get(0);

            assertEquals(work, building.construction().work());
            assertEquals(Construction.DEFAULT_REQUIRED_WORK, building.construction().required());
            assertEquals(work == Construction.DEFAULT_REQUIRED_WORK,
                    building.construction().isComplete());
        }
    }

    /**
     * A schema 9 document has no construction fields at all, and decodes as a finished building.
     *
     * <p>This is the compatibility case a real world depends on. Under schema 9 a declared building
     * was already the finished thing, and a world whose projection progress is complete would be
     * unreadable if its buildings came back half built — the core refuses a projection that has
     * outrun its construction. So absence means finished, and the two fields are both written back
     * out explicitly afterwards.
     */
    @Test
    void decodesAVersionNineBuildingAsFinishedConstructing() {
        CompoundTag writtenByVersionNine = encode(dataWithBuilding());
        writtenByVersionNine.putInt(PersistedFields.DATA_VERSION, 9);
        CompoundTag building =
                (CompoundTag) writtenByVersionNine.getList(PersistedFields.BUILDINGS).orElseThrow().get(0);
        building.remove(PersistedFields.BUILDING_CONSTRUCTION_WORK);
        building.remove(PersistedFields.BUILDING_CONSTRUCTION_REQUIRED);

        SimulationData migrated = SimulationDataMigrations.migrate(decode(writtenByVersionNine));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        Building loaded = migrated.buildings().get(0);
        assertEquals(Construction.DEFAULT_REQUIRED_WORK, loaded.construction().work());
        assertEquals(Construction.DEFAULT_REQUIRED_WORK, loaded.construction().required());
        assertTrue(loaded.construction().isComplete(), "a schema 9 building is already finished");

        CompoundTag reSaved = encode(migrated);
        CompoundTag rewritten = (CompoundTag) reSaved.getList(PersistedFields.BUILDINGS)
                .orElseThrow().get(0);
        assertEquals(Construction.DEFAULT_REQUIRED_WORK,
                rewritten.getLong(PersistedFields.BUILDING_CONSTRUCTION_WORK).orElseThrow());
        assertEquals(Construction.DEFAULT_REQUIRED_WORK,
                rewritten.getLong(PersistedFields.BUILDING_CONSTRUCTION_REQUIRED).orElseThrow());
    }

    /**
     * The counters are validated on the way in, exactly as they are in the model: more work than
     * the building needs, and a building that needs nothing, are both unreadable rather than
     * quietly repaired.
     */
    @Test
    void rejectsImpossibleConstructionProgress() {
        CompoundTag tooMuchWork = encode(dataWithBuildingAtConstructionWork(0L));
        ((CompoundTag) tooMuchWork.getList(PersistedFields.BUILDINGS).orElseThrow().get(0))
                .putLong(PersistedFields.BUILDING_CONSTRUCTION_WORK, 99L);
        assertUndecodable(tooMuchWork, "work beyond the required amount");

        CompoundTag noWorkNeeded = encode(dataWithBuildingAtConstructionWork(0L));
        ((CompoundTag) noWorkNeeded.getList(PersistedFields.BUILDINGS).orElseThrow().get(0))
                .putLong(PersistedFields.BUILDING_CONSTRUCTION_REQUIRED, 0L);
        assertUndecodable(noWorkNeeded, "a building that needs no work at all");
    }

    /**
     * A complete projection on a building that is still being built is the one combination the two
     * halves must never be saved in, and the file is refused rather than believed.
     */
    @Test
    void rejectsACompleteProjectionOnAnUnfinishedBuilding() {
        CompoundTag document = encode(dataWithBuildingAtConstructionWork(0L));
        CompoundTag building = (CompoundTag) document.getList(PersistedFields.BUILDINGS)
                .orElseThrow().get(0);
        building.putLong(PersistedFields.BUILDING_CLAIMED_MASK,
                (1L << BuildingBlueprint.cellCount(BuildingType.HALL)) - 1L);
        building.putString(PersistedFields.BUILDING_STATUS, "complete");

        assertUndecodable(document, "a projected building whose construction is unfinished");
    }

    /**
     * The blueprint is code, not data: nothing about a building's shape reaches the save file.
     *
     * <p>This is the property that makes a logical building independent of blocks, checked at the
     * byte level rather than argued in prose.
     */
    @Test
    void writesNoBlueprintOrBlockDataForABuilding() {
        CompoundTag encoded = encode(dataWithBuilding());
        CompoundTag building =
                (CompoundTag) encoded.getList(PersistedFields.BUILDINGS).orElseThrow().get(0);
        String text = building.toString();

        assertTrue(building.contains(PersistedFields.BUILDING_ID));
        assertTrue(building.contains(PersistedFields.BUILDING_TYPE));
        assertTrue(building.contains(PersistedFields.BUILDING_SETTLEMENT));
        assertTrue(building.contains(PersistedFields.BUILDING_BASE_Y));
        assertTrue(building.contains(PersistedFields.BUILDING_CLAIMED_MASK));
        assertTrue(building.contains(PersistedFields.BUILDING_STATUS));
        assertTrue(building.contains(PersistedFields.BUILDING_CONSTRUCTION_WORK));
        assertTrue(building.contains(PersistedFields.BUILDING_CONSTRUCTION_REQUIRED));
        assertFalse(text.contains("blueprint"), text);
        assertFalse(text.contains("stone"), text);
        assertFalse(text.contains("bricks"), text);
    }

    /** The conflict is absent when there is none, and present with all four fields when there is. */
    @Test
    void writesTheConflictOnlyWhenThereIsOne() {
        CompoundTag without = (CompoundTag) encode(dataWithBuilding())
                .getList(PersistedFields.BUILDINGS).orElseThrow().get(0);
        assertFalse(without.contains(PersistedFields.BUILDING_CONFLICT),
                "a projecting building has no conflict to record");

        CompoundTag with = (CompoundTag) encode(dataWithConflictedBuilding())
                .getList(PersistedFields.BUILDINGS).orElseThrow().get(0);
        CompoundTag conflict = with.getCompound(PersistedFields.BUILDING_CONFLICT).orElseThrow();
        assertEquals(1, conflict.getInt(PersistedFields.BUILDING_CONFLICT_X).orElseThrow());
        assertEquals(0, conflict.getInt(PersistedFields.BUILDING_CONFLICT_Y).orElseThrow());
        assertEquals(0, conflict.getInt(PersistedFields.BUILDING_CONFLICT_Z).orElseThrow());
        assertEquals("unmanaged", conflict.getString(PersistedFields.BUILDING_CONFLICT_KIND).orElseThrow());
    }

    /**
     * A v8 document with no buildings decodes as an empty list, and migrating it invents nothing.
     *
     * <p>The compatibility guarantee a world from the previous build depends on.
     */
    @Test
    void decodesAVersionEightWithoutBuildingsAsAnEmptyList() {
        CompoundTag writtenByVersionEight = encode(dataWithPeople());
        writtenByVersionEight.putInt(PersistedFields.DATA_VERSION, 8);
        writtenByVersionEight.remove(PersistedFields.BUILDINGS);

        SimulationData decoded = decode(writtenByVersionEight);
        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertTrue(migrated.buildings().isEmpty(), "loading an old world must not invent a building");
        assertEquals(1, migrated.people().size());
    }

    /**
     * An unknown name in a building field makes the document undecodable, without crashing.
     *
     * <p>Asserted on the result rather than on a thrown exception, because the two are different
     * outcomes and only one of them is wanted here: a name this build does not know means the file
     * came from a build whose schema it cannot read, and the loader's policy for that is to keep
     * the file and start read-only. An exception escaping the codec would be a crash instead.
     */
    @Test
    void rejectsUnknownBuildingNamesWithoutCrashing() {
        assertRejectsBuildingField(PersistedFields.BUILDING_TYPE, "no_such_type");
        assertRejectsBuildingField(PersistedFields.BUILDING_STATUS, "no_such_status");

        CompoundTag conflicted = encode(dataWithConflictedBuilding());
        ((CompoundTag) conflicted.getList(PersistedFields.BUILDINGS).orElseThrow().get(0))
                .getCompound(PersistedFields.BUILDING_CONFLICT).orElseThrow()
                .putString(PersistedFields.BUILDING_CONFLICT_KIND, "diamond");
        assertUndecodable(conflicted, "an unknown block kind in a conflict");
    }

    /** Corrupts one building field in a freshly encoded document and requires a rejected load. */
    private static void assertRejectsBuildingField(String field, String value) {
        CompoundTag document = encode(dataWithBuilding());
        ((CompoundTag) document.getList(PersistedFields.BUILDINGS).orElseThrow().get(0))
                .putString(field, value);

        assertUndecodable(document, field + "=" + value);
    }

    /**
     * Requires that a document does not decode, and accepts either way of refusing.
     *
     * <p>An unrecognised name fails as a codec error, while an inconsistent record — a projection
     * claiming to be conflicted with no conflict recorded — is refused by the core's own validation,
     * which throws by design. Both outcomes leave the loader with an unreadable file, which is the
     * single property that matters: the file is kept and the session starts read-only rather than
     * being repaired into something plausible.
     */
    private static void assertUndecodable(CompoundTag document, String what) {
        boolean rejected;
        try {
            rejected = SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, document).isError();
        } catch (RuntimeException refusedByValidation) {
            rejected = true;
        }
        assertTrue(rejected, what + " must not decode successfully");
    }

    // ------------------------------------------------------------------------------------------
    // Households
    // ------------------------------------------------------------------------------------------

    @Test
    void roundTripsHouseholdsThroughNbt() {
        SimulationData data = dataWithHouseholds();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertEquals(2, decoded.households().size());
        Household housed = decoded.households().get(0);
        assertEquals(HouseholdId.of(1L), housed.id());
        assertEquals(SettlementId.of(1L), housed.settlementId());
        assertEquals(List.of(PersonId.of(2L), PersonId.of(1L)), housed.members(),
                "membership order is written and read back exactly as it was: not sorted, not hashed");
        assertEquals(Optional.of(BuildingId.of(1L)), housed.home());
        assertTrue(decoded.households().get(1).home().isEmpty(),
                "a household with no home comes back with no home, not with a different one");
        assertTrue(decoded.households().get(1).members().isEmpty());
    }

    /** Household fields use the stable vocabulary declared by the core. */
    @Test
    void writesTheHouseholdFieldNamesTheCoreDeclares() {
        CompoundTag document = encode(dataWithHouseholds());
        CompoundTag housed = household(document, 0);
        CompoundTag homeless = household(document, 1);

        assertTrue(document.contains(PersistedFields.HOUSEHOLDS));
        assertTrue(housed.contains(PersistedFields.HOUSEHOLD_ID));
        assertTrue(housed.contains(PersistedFields.HOUSEHOLD_SETTLEMENT));
        assertTrue(housed.contains(PersistedFields.HOUSEHOLD_MEMBERS));
        assertTrue(housed.contains(PersistedFields.HOUSEHOLD_HOME));
        assertTrue(homeless.contains(PersistedFields.HOUSEHOLD_ID));
        assertTrue(homeless.contains(PersistedFields.HOUSEHOLD_SETTLEMENT));
        assertTrue(homeless.contains(PersistedFields.HOUSEHOLD_MEMBERS));
    }

    /**
     * A household with no home omits the field rather than writing an empty one.
     *
     * <p>The same shape as a building's conflict: genuine absent-or-present data, where "no home" is
     * a complete ordinary state and saying so by leaving the field out is the honest encoding. It is
     * deliberately not one of the defaultable fields, whose absence has to mean something specific
     * for every schema — see {@link #dataWithHouseholds()} for the pair this asserts on.
     */
    @Test
    void writesAHouseholdWithNoHomeWithoutAHomeField() {
        CompoundTag document = encode(dataWithHouseholds());

        assertTrue(household(document, 0).contains(PersistedFields.HOUSEHOLD_HOME));
        assertFalse(household(document, 1).contains(PersistedFields.HOUSEHOLD_HOME),
                "a homeless household must not write a home field at all");
    }

    /** The member list is always written, including when it is empty, so the shape never varies. */
    @Test
    void writesTheMemberListEvenWhenThereAreNoMembers() {
        CompoundTag document = encode(dataWithHouseholds());

        assertTrue(household(document, 0).getList(PersistedFields.HOUSEHOLD_MEMBERS).orElseThrow()
                .size() == 2);
        assertTrue(household(document, 1).getList(PersistedFields.HOUSEHOLD_MEMBERS).orElseThrow()
                .isEmpty(), "an empty member list is still a member list");
    }

    /**
     * A world written before households existed loads with no households.
     *
     * <p>The compatibility guarantee an older world depends on: nothing is invented. A v10 file has
     * people and buildings and no notion of who lives with whom or where, and the only honest
     * reading of that absence is that nobody's domestic arrangement was ever recorded.
     */
    @Test
    void decodesAVersionTenWithoutHouseholdsAsAnEmptyList() {
        CompoundTag writtenByVersionTen = encode(dataWithHouseholds());
        writtenByVersionTen.putInt(PersistedFields.DATA_VERSION, 10);
        writtenByVersionTen.remove(PersistedFields.HOUSEHOLDS);

        SimulationData decoded = decode(writtenByVersionTen);
        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertTrue(migrated.households().isEmpty(), "loading an old world must not invent a household");
        assertEquals(2, migrated.people().size(), "and must not disturb the people it does have");
        assertEquals(2, migrated.buildings().size());

        CompoundTag reSaved = encode(migrated);
        assertTrue(reSaved.contains(PersistedFields.HOUSEHOLDS),
                "a migrated world now records its empty household list explicitly");
        assertTrue(reSaved.getList(PersistedFields.HOUSEHOLDS).orElseThrow().isEmpty());
    }

    /**
     * A household that names somebody the world does not have is an unreadable document.
     *
     * <p>Asserted on the result rather than on an exception, because a corrupt reference is refused
     * by the core's validation while a malformed field would be a codec error: both leave the loader
     * with a file it must keep and start read-only, which is the single property that matters.
     */
    @Test
    void rejectsAHouseholdNamingAnUnknownPerson() {
        CompoundTag document = encode(dataWithHouseholds());
        document.remove(PersistedFields.PEOPLE);

        assertUndecodable(document, "a household naming a person the world does not have");
    }

    @Test
    void rejectsAHouseholdInAMissingSettlement() {
        CompoundTag document = encode(dataWithHouseholds());
        household(document, 0).putLong(PersistedFields.HOUSEHOLD_SETTLEMENT, 99L);

        assertUndecodable(document, "a household in a settlement the world does not have");
    }

    @Test
    void rejectsACrossSettlementMemberAndAHomeInAnotherSettlement() {
        CompoundTag crossSettlementMember = encode(dataWithHouseholds());
        household(crossSettlementMember, 0).putLong(PersistedFields.HOUSEHOLD_SETTLEMENT, 2L);
        assertUndecodable(crossSettlementMember,
                "a household whose member belongs to another settlement");

        CompoundTag missingHome = encode(dataWithHouseholds());
        household(missingHome, 0).putLong(PersistedFields.HOUSEHOLD_HOME, 99L);
        assertUndecodable(missingHome, "a household whose home does not exist");

        // The other settlement and its building exist, so this checks a real cross-settlement home
        // rather than a dangling reference.
        CompoundTag crossSettlementHome = encode(dataWithHouseholds());
        household(crossSettlementHome, 0).putLong(PersistedFields.HOUSEHOLD_HOME, 2L);
        assertUndecodable(crossSettlementHome, "a household whose home belongs to another settlement");
    }

    @Test
    void rejectsDuplicateHouseholdIdsMembersAndHomesFromNbt() {
        CompoundTag duplicateId = encode(dataWithHouseholds());
        household(duplicateId, 1).putLong(PersistedFields.HOUSEHOLD_ID, 1L);
        assertUndecodable(duplicateId, "duplicate household ids");

        CompoundTag duplicateMember = encode(dataWithHouseholds());
        household(duplicateMember, 1).getList(PersistedFields.HOUSEHOLD_MEMBERS).orElseThrow()
                .add(net.minecraft.nbt.LongTag.valueOf(2L));
        assertUndecodable(duplicateMember, "a person in two households");

        CompoundTag duplicateHome = encode(dataWithHouseholds());
        household(duplicateHome, 1).putLong(PersistedFields.HOUSEHOLD_HOME, 1L);
        assertUndecodable(duplicateHome, "one building assigned as two households' home");

        CompoundTag duplicateMemberInRecord = encode(dataWithHouseholds());
        household(duplicateMemberInRecord, 0).getList(PersistedFields.HOUSEHOLD_MEMBERS).orElseThrow()
                .add(net.minecraft.nbt.LongTag.valueOf(2L));
        assertUndecodable(duplicateMemberInRecord, "a household listing the same person twice");
    }

    /** The household list in a freshly encoded document, so a test can corrupt one field. */
    // ------------------------------------------------------------------------------------------
    // Household food security
    //
    // The rules below are the ones a hand-edited save file would break, and the reason a corrupt
    // food-security record is refused rather than repaired: a file claiming a household was short
    // for four days when it was fully supplied yesterday is a hunger history nobody recorded, and
    // loading it would put an invented number in front of a subsystem that will one day act on it.
    // ------------------------------------------------------------------------------------------

    @Test
    void roundTripsAFoodSecurityRecordExactly() {
        SimulationData data = dataWithHouseholdFoodSecurity(
                new FoodSecurity(Optional.of(new DailyAllocation(6L, 4L)), 3L,
                        Optional.of(new ShortageEpisode(18L, 12L))));

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        FoodSecurity security = decoded.households().get(0).foodSecurity();
        assertTrue(security.observed());
        assertEquals(6L, security.lastDay().orElseThrow().demand());
        assertEquals(4L, security.lastDay().orElseThrow().allocated());
        assertEquals(2L, security.shortfall());
        assertEquals(3L, security.consecutiveShortageDays());
    }

    @Test
    void roundTripsAFoodSecurityRecordOfAWhollySuppliedDay() {
        // The streak of zero is the case a naive encoding would drop, and dropping it would make a
        // fed household load as one that had never been observed.
        SimulationData data = dataWithHouseholdFoodSecurity(
                new FoodSecurity(Optional.of(new DailyAllocation(4L, 4L)), 0L, Optional.empty()));

        SimulationData decoded = decode(encode(data));

        FoodSecurity security = decoded.households().get(0).foodSecurity();
        assertEquals(FoodSecurity.Fulfillment.FULL, security.fulfillment().orElseThrow());
        assertEquals(0L, security.consecutiveShortageDays());
    }

    @Test
    void writesNoFoodFieldsForAHouseholdThatHasNeverHadADailyAllocation() {
        CompoundTag document = encode(dataWithHouseholds());

        // Genuinely absent data. A household that has never been allocated food has no demand, no
        // allocation and no history, and writing zeros for any of them would say it wanted nothing
        // and was given nothing, which is a real observation and not the same fact.
        assertFalse(household(document, 0).contains(PersistedFields.HOUSEHOLD_FOOD_DEMAND));
        assertFalse(household(document, 0).contains(PersistedFields.HOUSEHOLD_FOOD_ALLOCATED));
        assertFalse(household(document, 1).contains(PersistedFields.HOUSEHOLD_FOOD_DEMAND));
        assertFalse(household(document, 1).contains(PersistedFields.HOUSEHOLD_FOOD_ALLOCATED));
    }

    @Test
    void aHouseholdWithNoObservationRoundTripsAsHavingNoObservation() {
        SimulationData data = dataWithHouseholds();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertFalse(decoded.households().get(0).foodSecurity().observed());
        assertEquals(0L, decoded.households().get(0).foodSecurity().consecutiveShortageDays());
    }

    @Test
    void decodesASchemaEighteenHouseholdAsUnobservedRatherThanAsAFedDay() {
        // The legacy policy stated as a test: a file with no food fields is a household with no
        // history, not one that was fully supplied yesterday. Inferring a zero-demand day would be
        // indistinguishable from a real one and would reset a streak that never happened.
        CompoundTag document = encode(dataWithHouseholds());
        household(document, 0).remove(PersistedFields.HOUSEHOLD_FOOD_DEMAND);
        household(document, 0).remove(PersistedFields.HOUSEHOLD_FOOD_ALLOCATED);
        household(document, 0).remove(PersistedFields.HOUSEHOLD_FOOD_SHORTAGE_DAYS);

        SimulationData decoded = decode(document);

        assertFalse(decoded.households().get(0).foodSecurity().observed());
        assertEquals(Optional.empty(), decoded.households().get(0).foodSecurity().fulfillment());
    }

    @Test
    void rejectsAHouseholdStoringHalfOfADailyAllocation() {
        // Demand and allocation are a pair. One without the other is a corrupt document rather than
        // a smaller truth, so it is refused instead of being resolved one way or the other.
        CompoundTag half = encode(dataWithHouseholdFoodSecurity(
                new FoodSecurity(Optional.of(new DailyAllocation(6L, 4L)), 3L,
                        Optional.of(new ShortageEpisode(18L, 12L)))));
        household(half, 0).remove(PersistedFields.HOUSEHOLD_FOOD_ALLOCATED);

        assertUndecodable(half, "food_demand without food_allocated");
    }

    @Test
    void rejectsAnAllocationAboveTheStoredDemand() {
        CompoundTag greedy = encode(dataWithHouseholdFoodSecurity(
                new FoodSecurity(Optional.of(new DailyAllocation(6L, 4L)), 3L,
                        Optional.of(new ShortageEpisode(18L, 12L)))));
        household(greedy, 0).putLong(PersistedFields.HOUSEHOLD_FOOD_ALLOCATED, 9L);

        assertUndecodable(greedy, "a household allocated 9 against a demand of 6");
    }

    @Test
    void rejectsANegativeStoredDemand() {
        CompoundTag negative = encode(dataWithHouseholdFoodSecurity(
                new FoodSecurity(Optional.of(new DailyAllocation(6L, 4L)), 3L,
                        Optional.of(new ShortageEpisode(18L, 12L)))));
        household(negative, 0).putLong(PersistedFields.HOUSEHOLD_FOOD_DEMAND, -1L);

        assertUndecodable(negative, "a household with a demand of -1");
    }

    @Test
    void rejectsANegativeShortageStreak() {
        CompoundTag negative = encode(dataWithHouseholdFoodSecurity(
                new FoodSecurity(Optional.of(new DailyAllocation(6L, 4L)), 3L,
                        Optional.of(new ShortageEpisode(18L, 12L)))));
        household(negative, 0).putLong(PersistedFields.HOUSEHOLD_FOOD_SHORTAGE_DAYS, -1L);

        assertUndecodable(negative, "a household with a shortage streak of -1");
    }

    @Test
    void rejectsAStreakEndingOnAFullySuppliedDay() {
        // The contradiction worth naming: a streak counts *consecutive* shortage days, so a streak
        // of three cannot end on a day the household was given everything it asked for.
        CompoundTag contradictory = encode(dataWithHouseholdFoodSecurity(
                new FoodSecurity(Optional.of(new DailyAllocation(6L, 4L)), 3L,
                        Optional.of(new ShortageEpisode(18L, 12L)))));
        household(contradictory, 0).putLong(PersistedFields.HOUSEHOLD_FOOD_ALLOCATED, 6L);

        assertUndecodable(contradictory, "a streak of 3 ending on a fully supplied day");
    }

    @Test
    void rejectsAStreakWithNoDayToEndItOn() {
        CompoundTag orphaned = encode(dataWithHouseholds());
        household(orphaned, 0).putLong(PersistedFields.HOUSEHOLD_FOOD_SHORTAGE_DAYS, 5L);

        assertUndecodable(orphaned, "a streak of 5 with no daily observation");
    }

    @Test
    void roundTripsAKnownShortageEpisodeExactly() {
        // Five days, thirty demanded, twenty-one delivered. Both totals are stored, so both come
        // back: the shortfall of nine is derived from them on the way in and again on the way out,
        // and the percentage an operator reads is formatted from them rather than persisted.
        SimulationData data = dataWithHouseholdFoodSecurity(new FoodSecurity(
                Optional.of(new DailyAllocation(6L, 4L)), 5L, Optional.of(new ShortageEpisode(30L, 21L))));

        FoodSecurity security = decode(encode(data)).households().get(0).foodSecurity();

        assertEquals(data, decode(encode(data)));
        assertTrue(security.episodeSeverityKnown());
        assertEquals(30L, security.episodeDemand());
        assertEquals(21L, security.episodeAllocated());
        assertEquals(9L, security.episodeShortfall());
        assertEquals(0.7d, security.episodeFulfillmentRatio(), 1.0e-9d);
    }

    @Test
    void writesNoEpisodeFieldsForAHouseholdWithNoShortage() {
        // An empty episode is absent data, not a stored zero. A household with no shortage running
        // has no episode to describe, and writing 0/0 would make a household that was never short
        // look exactly like one whose episode ended today.
        CompoundTag document = encode(dataWithHouseholdFoodSecurity(
                new FoodSecurity(Optional.of(new DailyAllocation(4L, 4L)), 0L, Optional.empty())));

        assertFalse(household(document, 0).contains(PersistedFields.HOUSEHOLD_FOOD_EPISODE_DEMAND));
        assertFalse(household(document, 0).contains(PersistedFields.HOUSEHOLD_FOOD_EPISODE_ALLOCATED));
    }

    @Test
    void decodesASchemaNineteenHouseholdAsAShortageOfUnknownDepth() {
        // The legacy policy stated as a test, and the reason the two fields are optional. A file
        // with a streak and a last day but no episode is a household in a live shortage whose
        // cumulative depth was never written. The known half is kept; the unknown half is not
        // filled with the tempting lastDay * streak, which would be a number nobody ever measured.
        CompoundTag document = encode(dataWithHouseholdFoodSecurity(
                new FoodSecurity(Optional.of(new DailyAllocation(6L, 4L)), 3L,
                        Optional.of(new ShortageEpisode(18L, 12L)))));
        household(document, 0).remove(PersistedFields.HOUSEHOLD_FOOD_EPISODE_DEMAND);
        household(document, 0).remove(PersistedFields.HOUSEHOLD_FOOD_EPISODE_ALLOCATED);

        FoodSecurity security = decode(document).households().get(0).foodSecurity();

        assertTrue(security.inShortageEpisode(), "the shortage itself is not in doubt");
        assertEquals(3L, security.consecutiveShortageDays(), "and neither is how long it has run");
        assertEquals(4L, security.lastDay().orElseThrow().allocated());
        assertFalse(security.episodeSeverityKnown());
        assertEquals(0L, security.episodeDemand(), "not 18, and not 12: neither was ever stored");
        assertEquals(0L, security.episodeAllocated());
    }

    @Test
    void rejectsAHouseholdStoringHalfOfAShortageEpisode() {
        // The same rule as a daily allocation, for the same reason: one half of a pair is a corrupt
        // document rather than a smaller truth, and resolving it either way would assert something.
        CompoundTag half = encode(dataWithHouseholdFoodSecurity(new FoodSecurity(
                Optional.of(new DailyAllocation(6L, 4L)), 3L, Optional.of(new ShortageEpisode(18L, 12L)))));
        household(half, 0).remove(PersistedFields.HOUSEHOLD_FOOD_EPISODE_ALLOCATED);

        assertUndecodable(half, "food_episode_demand without food_episode_allocated");
    }

    @Test
    void rejectsAShortageEpisodeBesideNoStreak() {
        // Totals for an episode nobody is having. A file can now say this, and it means the writer
        // disagreed with itself about whether a shortage was running.
        CompoundTag contradictory = encode(dataWithHouseholdFoodSecurity(new FoodSecurity(
                Optional.of(new DailyAllocation(6L, 4L)), 3L, Optional.of(new ShortageEpisode(18L, 12L)))));
        household(contradictory, 0).putLong(PersistedFields.HOUSEHOLD_FOOD_SHORTAGE_DAYS, 0L);

        assertUndecodable(contradictory, "cannot exist with no shortage streak");
    }

    @Test
    void rejectsAFullySuppliedStoredEpisode() {
        // Every day of an active episode was a shortage day, so a stored total that met its own
        // demand describes days a streak would never have counted.
        CompoundTag met = encode(dataWithHouseholdFoodSecurity(new FoodSecurity(
                Optional.of(new DailyAllocation(6L, 4L)), 3L, Optional.of(new ShortageEpisode(18L, 12L)))));
        household(met, 0).putLong(PersistedFields.HOUSEHOLD_FOOD_EPISODE_ALLOCATED, 18L);

        assertUndecodable(met, "allocated 18 against a demand of 18");
    }

    @Test
    void rejectsANegativeStoredEpisodeTotal() {
        CompoundTag negative = encode(dataWithHouseholdFoodSecurity(new FoodSecurity(
                Optional.of(new DailyAllocation(6L, 4L)), 3L, Optional.of(new ShortageEpisode(18L, 12L)))));
        household(negative, 0).putLong(PersistedFields.HOUSEHOLD_FOOD_EPISODE_DEMAND, -1L);

        assertUndecodable(negative, "a shortage episode's demand must not be negative");
    }

    @Test
    void writesTheFoodSecurityFieldNamesTheCoreDeclares() {
        CompoundTag document = encode(dataWithHouseholdFoodSecurity(
                new FoodSecurity(Optional.of(new DailyAllocation(6L, 4L)), 3L,
                        Optional.of(new ShortageEpisode(18L, 12L)))));
        CompoundTag observed = household(document, 0);

        assertTrue(observed.contains(PersistedFields.HOUSEHOLD_FOOD_DEMAND));
        assertTrue(observed.contains(PersistedFields.HOUSEHOLD_FOOD_ALLOCATED));
        assertTrue(observed.contains(PersistedFields.HOUSEHOLD_FOOD_SHORTAGE_DAYS),
                "the streak is written even when it is zero, because zero is a true answer");
        assertTrue(observed.contains(PersistedFields.HOUSEHOLD_FOOD_EPISODE_DEMAND),
                "a running episode is written, and only a running one");
        assertTrue(observed.contains(PersistedFields.HOUSEHOLD_FOOD_EPISODE_ALLOCATED));
    }

    /** The fixture for the food-security tests: one household carrying {@code security}. */
    private static SimulationData dataWithHouseholdFoodSecurity(FoodSecurity security) {
        SimulationData base = dataWithHouseholds();
        Household observed = base.households().get(0);
        Household housed = new Household(observed.id(), observed.settlementId(),
                observed.members(), observed.home(), security);
        return new SimulationData(base.dataVersion(), base.tick(), base.seed(),
                base.settlements(), base.people(), base.buildings(), List.of(housed),
                base.history());
    }

    private static CompoundTag household(CompoundTag document, int index) {
        return (CompoundTag) document.getList(PersistedFields.HOUSEHOLDS).orElseThrow().get(index);
    }

    /** The history list in a freshly encoded document, so a test can corrupt one fact. */
    private static CompoundTag history(CompoundTag document, int index) {
        return (CompoundTag) document.getList(PersistedFields.HISTORY).orElseThrow().get(index);
    }

    private static CompoundTag person(CompoundTag document, int index) {
        return (CompoundTag) document.getList(PersistedFields.PEOPLE).orElseThrow().get(index);
    }

    /** A building may not reference a settlement the world does not have. */
    @Test
    void rejectsABuildingReferencingAMissingSettlement() {
        Building orphan = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(99L),
                WorldPosition.overworld(0, 0), 64, Construction.starting(),
                BuildingProjection.notStarted());
        List<Settlement> settlements = Settlements.empty().all();

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(SimulationData.CURRENT_VERSION, 0L, SEED, settlements,
                        List.of(), List.of(orphan), List.of()));

        assertTrue(thrown.getMessage().contains("missing settlement"));
    }

    /**
     * Two settlements, two people, one building and two households: one housed with both members in
     * a deliberate non-creation order, and one with neither a member nor a home.
     *
     * <p>Built directly rather than through a simulation, because what is under test is the codec:
     * the fixture's job is to hold a value in every field the encoding has to carry, including the
     * two absences (no home, no members) that a "write everything" codec would flatten.
     */
    private static SimulationData dataWithHouseholds() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        settlements.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));
        Person lucia = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), 0L, false);
        Person marco = new Person(PersonId.of(2L), "Marco", SettlementId.of(1L), 0L, false);
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70, Construction.starting(),
                BuildingProjection.notStarted());
        Building ravennaHall = new Building(BuildingId.of(2L), BuildingType.HALL, SettlementId.of(2L),
                WorldPosition.overworld(-40, 200), 70, Construction.starting(),
                BuildingProjection.notStarted());
        Household housed = new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(PersonId.of(2L), PersonId.of(1L)), Optional.of(BuildingId.of(1L)));
        Household homeless = new Household(HouseholdId.of(2L), SettlementId.of(1L), List.of(),
                Optional.empty());
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, settlements.all(),
                List.of(lucia, marco), List.of(hall, ravennaHall), List.of(housed, homeless), List.of());
    }

    private static SimulationData dataWithBuilding() {
        return dataWithBuildingAtConstructionWork(0L);
    }

    /** One declared building with an exact amount of construction done, and nothing projected. */
    private static SimulationData dataWithBuildingAtConstructionWork(long work) {
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED,
                dataWithTwoSettlements().settlements(), List.of(),
                List.of(new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                        WorldPosition.overworld(100, 200), 70,
                        new Construction(work, Construction.DEFAULT_REQUIRED_WORK),
                        BuildingProjection.notStarted())),
                List.of());
    }

    /** Progress and a recorded conflict, built through the model so both are real. */
    private static SimulationData dataWithConflictedBuilding() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        Buildings buildings = Buildings.empty();
        Building created = buildings.create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);
        // A projection is only allowed to run on a finished building, so the construction is
        // finished first: the fixture builds its state through the model rather than around it.
        while (!created.construction().isComplete()) {
            buildings.advanceConstruction(1L);
            created = buildings.find(created.id()).orElseThrow();
        }
        buildings.requestProjection(created.id());
        List<BlueprintCell> cells = BuildingBlueprint.cells(BuildingType.HALL);
        buildings.applyWork(created.id(), List.of(
                CellObservation.of(0, cells.get(0).kind()),
                CellObservation.of(1, BlockKind.UNMANAGED)));
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED,
                settlements.all(), List.of(), buildings.all(), List.of());
    }

    // Settlement name: schema 23
    // ----------------------------------------------------------------------------------------

    /**
     * A known settlement name is written, and an absent one is written as no field at all.
     *
     * <p>The absence is the meaning, exactly as it is for a person: a place the model has no name for
     * must not be recorded as a blank string, and must not be given a label derived from its id — both
     * would be the file asserting something the model decided not to say. See
     * {@code docs/adr/0048-fresh-world-bootstrap.md}.
     */
    @Test
    void roundTripsKnownSettlementNamesAndWritesAnAbsentOneAsNoFieldAtAll() {
        SimulationData data = dataWithSettlementNames();

        CompoundTag encoded = encode(data);

        assertEquals("Aquileia", settlement(encoded, 0).getString(PersistedFields.SETTLEMENT_NAME).orElseThrow());
        assertEquals("Ravenna", settlement(encoded, 1).getString(PersistedFields.SETTLEMENT_NAME).orElseThrow());
        assertFalse(settlement(encoded, 2).contains(PersistedFields.SETTLEMENT_NAME),
                "an unknown settlement name is the absence of the field: a file writing \"\" or a"
                        + " derived \"Settlement #3\" would be asserting a label nobody gave it");

        SimulationData decoded = decode(encoded);

        assertEquals(data, decoded);
        assertEquals(Optional.of("Aquileia"), decoded.settlements().get(0).name());
        assertEquals(Optional.empty(), decoded.settlements().get(2).name(),
                "the known-versus-absent distinction survives a save and a load");
    }

    /**
     * The v22-to-v23 link through real NBT: every legacy settlement keeps the name it had.
     *
     * <p>The step could have done real work and deliberately does none, for the reason the v21-to-v22
     * step records: a schema 22 world is one in which no settlement was ever unnamed, and the
     * temptation the new schema creates is to normalise it — give a place a plausible label, or
     * rewrite one that looks technical. The assertion is that every name arrived byte for byte.
     */
    @Test
    void schemaTwentyTwoSettlementsLoadWithEveryNameExactlyAsItWas() {
        CompoundTag writtenByVersionTwentyTwo = encode(dataWithSettlementNames());
        writtenByVersionTwentyTwo.putInt(PersistedFields.DATA_VERSION, 22);
        // A schema 22 file cannot contain an unnamed settlement, because the field was mandatory, so
        // the fixture's third place is named here exactly as that schema's writer would have named it.
        settlement(writtenByVersionTwentyTwo, 2).putString(PersistedFields.SETTLEMENT_NAME, "Verona");

        SimulationData migrated = SimulationDataMigrations.migrate(decode(writtenByVersionTwentyTwo));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(3, migrated.settlements().size(),
                "no settlement was created, removed or reordered by the upgrade");
        assertEquals(List.of("Aquileia", "Ravenna", "Verona"),
                migrated.settlements().stream().map(s -> s.name().orElseThrow()).toList(),
                "every legacy name arrived exactly as it left, in the file's own order");
    }

    /** Three places, the third of which the model has no name for. */
    private static SimulationData dataWithSettlementNames() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        settlements.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));
        settlements.create(Optional.empty(), SimulationTime.of(4800L), WorldPosition.overworld(0, 0));
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, settlements.all(),
                List.of(), List.of(), List.of(), List.of());
    }

    private static CompoundTag settlement(CompoundTag document, int index) {
        return (CompoundTag) document.getList(PersistedFields.SETTLEMENTS).orElseThrow().get(index);
    }

    // A founded world: what the bytes actually have to carry
    // ----------------------------------------------------------------------------------------

    /**
     * A genuinely new world, begun by the production path and then read back through real NBT.
     *
     * <p>Every other fixture in this file is hand-built, which is right for testing a field. This one
     * is not: it is the world the server actually starts, so what the round trip has to carry is the
     * whole beginning — the epoch, a settlement the model has no name for, and a population whose every
     * member has a recorded birth time, a recorded biology, no name and no parents, grouped into
     * households and wired into pairs. The property that matters most is asserted last: what comes back
     * is a world that <i>has begun</i>, so no later boot may bootstrap or found it again
     * ({@code docs/adr/0048-fresh-world-bootstrap.md}, {@code docs/adr/0049-founding-population-policy.md}).
     */
    @Test
    void aFoundedWorldRoundTripsThroughNbtAndIsNeverFoundedAgain() {
        WorldSimulation world = foundedWorld();
        SimulationData saved = snapshotOf(world);

        SimulationData decoded = decode(encode(saved));

        assertEquals(saved, decoded);
        assertEquals(SEED, decoded.seed(), "the seed is what makes two runs agree or disagree");
        assertFalse(FreshWorld.isGenuinelyNew(true, decoded),
                "a decoded founded world has a document, so a restart neither bootstraps nor founds it");
        assertEquals(FreshWorld.EPOCH_TICKS, decoded.tick(),
                "the world's whole age begins at the epoch, and the file carries it");
        assertEquals(1, decoded.settlements().size());
        assertTrue(decoded.settlements().get(0).name().isEmpty(),
                "the settlement a world begins in has no name, and the file must not invent one");
        assertEquals(FoundingPolicy.FOUNDER_COUNT, decoded.people().size());
        assertTrue(decoded.history().isEmpty(), "a founded world records no history at all");
        for (Person founder : decoded.people()) {
            assertTrue(founder.birthAt().isPresent(),
                    "every founder's birth time survived, or the demographic rules cannot date them");
            assertTrue(founder.name().isEmpty(), "no founder is named, in memory or in the bytes");
            assertTrue(founder.parents().isEmpty(), "a founder's parentage is unknown, not absent");
            assertEquals(Occupation.UNASSIGNED, founder.occupation());
        }
        assertEquals(world.households().all().size(), decoded.households().size());
        assertEquals(spouseLinks(world), decoded.people().stream()
                .filter(person -> person.canonicalSpouse().isPresent()).count(),
                "the canonical spouse links are stored and survive the codec");
    }

    /**
     * A reloaded founded world continues rather than beginning again, byte for byte.
     *
     * <p>The world is advanced, saved, decoded and advanced again beside the world that was never
     * interrupted. The two must end identical, which is the strongest statement available at this layer:
     * the codec did not lose, reorder, drop or normalise anything the demographic rules read.
     */
    @Test
    void aReloadedFoundedWorldContinuesRatherThanBeginningAgain() {
        WorldSimulation world = foundedWorld();
        advance(world, 60);

        SimulationData saved = SimulationDataMigrations.migrate(snapshotOf(world));
        WorldSimulation reloaded = reload(saved);

        assertEquals(world.tickCount(), reloaded.tickCount());
        assertEquals(world.persons().all(), reloaded.persons().all());
        assertEquals(world.households().all(), reloaded.households().all());
        assertEquals(world.history().all(), reloaded.history().all());

        advance(world, 60);
        advance(reloaded, 60);

        assertEquals(world.persons().all(), reloaded.persons().all(),
                "a reloaded world must diverge nowhere from the one that was never interrupted");
        assertEquals(world.households().all(), reloaded.households().all());
        assertEquals(world.history().all(), reloaded.history().all());
        assertEquals(world.settlements().all(), reloaded.settlements().all());
    }

    /**
     * A world begun by the production path, with the two rules that can change who exists.
     *
     * <p>It runs on this file's own seed rather than the default one, because {@link #snapshotOf}
     * records that seed in the document: two worlds whose seeds disagree diverge at the first window,
     * which is precisely what a restart test is for and exactly what it would report as a mysterious
     * difference rather than as a mismatched seed.
     */
    private static WorldSimulation foundedWorld() {
        WorldSimulation world = new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                Buildings.empty(), Households.empty()),
                List.of(new FertilitySubsystem(), new MortalitySubsystem()));
        FreshWorld.begin(world, WorldPosition.overworld(64, -32));
        return world;
    }

    private static WorldSimulation reload(SimulationData data) {
        return new WorldSimulation(new SimulationContext(SimulationTime.of(data.tick()), NO_WORLD,
                Settlements.restore(data.settlements()), WorldHistory.restore(data.history()),
                new SimulationRandom(data.seed()), Persons.restore(data.people()),
                Buildings.restore(data.buildings()), Households.restore(data.households())),
                List.of(new FertilitySubsystem(), new MortalitySubsystem()));
    }

    private static void advance(WorldSimulation world, int windows) {
        for (int window = 0; window < windows; window++) {
            world.restoreTick(world.tickCount() + MortalityV1Policy.EVALUATION_WINDOW_TICKS - 1L);
            world.tick();
        }
    }

    private static SimulationData snapshotOf(WorldSimulation world) {
        return new SimulationData(SimulationData.CURRENT_VERSION, world.tickCount(), SEED,
                world.settlements().all(), world.persons().all(), world.buildings().all(),
                world.households().all(), world.history().all());
    }

    private static long spouseLinks(WorldSimulation world) {
        return world.persons().all().stream()
                .filter(person -> person.canonicalSpouse().isPresent()).count();
    }

    private static CompoundTag encode(SimulationData data) {
        Tag encoded = SimulationDataCodec.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        return (CompoundTag) encoded;
    }

    private static SimulationData decode(Tag tag) {
        return SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
    }
}
