package com.citystates.neoforge.persistence;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.building.BlockKind;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.data.PersistedFields;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.EndedPair;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.OccupationKind;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The byte-level mapping between {@link SimulationData} and NBT.
 *
 * <p>This lives in the glue module for one reason: {@code Codec} is a Minecraft-side type, and the
 * core is not allowed to know about it (see {@code docs/adr/0002-module-boundaries.md}). Everything
 * else about the schema — the version number, the migration chain, the field names, the validation
 * rules — lives in the core, so this class is a translation table and nothing more. It decides no
 * policy: it does not know which versions are readable, and it does not migrate anything.
 *
 * <p>Two deliberate asymmetries:
 *
 * <ul>
 *   <li><b>Fields that older schemas did not have are optional on read and always written on
 *       write.</b> Schema 1 files have no settlement list, schema 2 files have no dimension on a
 *       location and no history, schema 3 files have no population, schema 4 files have no
 *       subsistence capacity, schema 5 files have no seed, schema 6 files have no people, schema 8
 *       files have no buildings, schema 9 files have no construction progress on a building, schema
 *       10 files have no households, schema 11 files have no kinship, schema 12 files have no birth
 *       time, schema 13 files have no birth facts, and schema 17 files have no resource ledger; all
 *       of them must still decode. The
 *       default a missing field takes is its historical meaning — see the comments on each field —
 *       and files written now always carry them.
 *   <li><b>Invalid values throw.</b> The core's constructors reject bad data, and letting that
 *       exception escape is intentional: the caller treats an undecodable file as unreadable and
 *       leaves it alone, rather than silently repairing somebody's world into something plausible.
 * </ul>
 */
final class SimulationDataCodec {

    private static final String SETTLEMENT_FOUNDED_TYPE = "settlement_founded";
    private static final String PERSON_DIED_TYPE = "person_died";
    private static final String PERSON_BORN_TYPE = "person_born";

    /**
     * The dimension a settlement sits in, always written and tolerated as absent.
     *
     * <p>It is optional for exactly one reason: schemas 1 and 2 wrote locations without one, and those
     * locations meant the overworld, because there was no other dimension to mean. Unlike a missing
     * settlement list or history — where "absent" can only ever mean "empty" — a missing dimension is
     * a <i>policy</i> default, so this deliberately does not use {@code optionalFieldOf(name, default)}:
     * that overload omits the field when the value equals the default, which would leave files written
     * today silently depending on a default we might want to change later.
     */
    private static final MapCodec<WorldDimension> DIMENSION_CODEC = Codec.STRING
            .optionalFieldOf(PersistedFields.SETTLEMENT_DIMENSION)
            .xmap(optionalId -> optionalId.map(WorldDimension::of).orElse(WorldDimension.OVERWORLD),
                    dimension -> Optional.of(dimension.id()));

    /**
     * A settlement's current population, always written and tolerated as absent.
     *
     * <p>Absent means "the build that wrote this file had no population", which has only one
     * sensible reading: the settlement predates the field and takes the legacy schema's baseline of
     * {@link Settlement#INITIAL_POPULATION}. That is a stated modelling decision rather than a fact
     * recovered from the file — see {@code docs/adr/0007-population.md} — and the loaded world then
     * reconciles the count to the living identities, so the default is never believed for long. It is
     * the same shape of default as the dimension: absence has a single meaning, so one decoder for
     * every schema is still correct.
     */
    private static final MapCodec<Long> POPULATION_CODEC = Codec.LONG
            .optionalFieldOf(PersistedFields.SETTLEMENT_POPULATION)
            .xmap(optionalPopulation -> optionalPopulation.orElse(Settlement.INITIAL_POPULATION),
                    population -> Optional.of(population));

    /**
     * A settlement's subsistence capacity, always written and tolerated as absent.
     *
     * <p>Absent means "the build that wrote this file had no capacity", which has only one sensible
     * reading: the settlement takes the founding capacity, exactly as an absent population takes the
     * legacy baseline. That is a stated modelling decision, not a fact recovered from the file —
     * see {@code docs/adr/0009-subsistence-capacity.md}.
     */
    private static final MapCodec<Long> CAPACITY_CODEC = Codec.LONG
            .optionalFieldOf(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY)
            .xmap(optionalCapacity -> optionalCapacity.orElse(Settlement.INITIAL_CAPACITY),
                    capacity -> Optional.of(capacity));

    /**
     * The world's random seed, always written and tolerated as absent.
     *
     * <p>Absent means "the build that wrote this file had no seed", which means the world predates
     * randomness. There is nothing in such a file to recover a seed from, and deriving one from the
     * clock or the contents would be inventing a fact — and would reintroduce the wall-clock
     * dependence the seed exists to prevent — so every seedless world takes the one documented
     * default. A world that has a seed keeps exactly the seed it had, which is what makes a
     * restarted world continue its random sequence rather than starting a new one.
     * See {@code docs/adr/0010-deterministic-randomness.md}.
     */
    private static final MapCodec<Long> SEED_CODEC = Codec.LONG
            .optionalFieldOf(PersistedFields.SEED)
            .xmap(optionalSeed -> optionalSeed.orElse(SimulationData.DEFAULT_SEED), Optional::of);

    /**
     * A person's logical life state. Older schemas had no such field, so absence means the only
     * historical possibility: alive. The current writer always emits the boolean explicitly.
     */
    private static final MapCodec<Boolean> ALIVE_CODEC = Codec.BOOL
            .optionalFieldOf(PersistedFields.PERSON_LIFE_STATE)
            .xmap(optionalAlive -> optionalAlive.orElse(true), Optional::of);

    /**
     * Kinship added in schema 12. A missing parent list means no parent relationships were
     * recorded, and spouse links are optional because only paired people carry the canonical link.
     * Wrapping the write-side list in {@code Optional.of} keeps even an empty parent list explicit.
     */
    private static final MapCodec<List<PersonId>> PARENTS_CODEC = Codec.LONG
            .listOf().optionalFieldOf(PersistedFields.PERSON_PARENTS)
            .xmap(optional -> optional.orElse(List.of()).stream().map(PersonId::of).toList(),
                    parents -> Optional.of(parents.stream().map(PersonId::value).toList()));

    private static final MapCodec<Optional<PersonId>> SPOUSE_CODEC = Codec.LONG
            .optionalFieldOf(PersistedFields.PERSON_SPOUSE)
            .xmap(optional -> optional.map(PersonId::of),
                    spouse -> spouse.map(PersonId::value));

    /**
     * Temporal identity added in schema 13. Absence means the birth time is unknown — a permanent
     * state, not a default — so unlike a defaultable field this one is written only when it has a
     * value, exactly like the canonical spouse link next to it. See
     * {@code docs/adr/0016-temporal-identity.md}.
     */
    private static final MapCodec<Optional<SimulationTime>> BIRTH_TIME_CODEC = Codec.LONG
            .optionalFieldOf(PersistedFields.PERSON_BIRTH_TICK)
            .xmap(optional -> optional.map(SimulationTime::of),
                    birth -> birth.map(SimulationTime::tick));

    /**
     * Semantic location added in schema 15. Older people are associated with their existing
     * settlement, which is the strongest location the older schema can honestly justify. The
     * household reference is present only for {@code at_home}; constructor validation below rejects
     * a missing reference or one attached to {@code at_settlement}.
     */
    private static final MapCodec<PersonLocation> PERSON_LOCATION_CODEC =
            RecordCodecBuilder.<PersonLocation>mapCodec(instance -> instance.group(
                            Codec.STRING.optionalFieldOf(PersistedFields.PERSON_LOCATION)
                                    .xmap(kind -> kind.orElse(PersonLocation.AT_SETTLEMENT), Optional::of)
                                    .forGetter(PersonLocation::persistedId),
                            Codec.LONG.optionalFieldOf(PersistedFields.PERSON_LOCATION_HOUSEHOLD)
                                    .xmap(household -> household.map(HouseholdId::of),
                                            household -> household.map(HouseholdId::value))
                                    .forGetter(PersonLocation::householdReference))
                    .apply(instance, (kind, household) ->
                            PersonLocation.fromPersisted(kind, household)));

    /**
     * Occupation added in schema 16. An older person is unassigned, which is the only reading a file
     * without these fields honestly supports: nothing about a person's existence, household, home or
     * settlement says they worked anywhere. The workplace is written only for a kind that allows
     * one, and {@link Occupation#fromPersisted} rejects any other combination rather than
     * normalising it away.
     */
    private static final MapCodec<Occupation> OCCUPATION_CODEC =
            RecordCodecBuilder.<Occupation>mapCodec(instance -> instance.group(
                            Codec.STRING.optionalFieldOf(PersistedFields.PERSON_OCCUPATION)
                                    .xmap(kind -> kind.orElse(OccupationKind.UNASSIGNED.persistedId()),
                                            Optional::of)
                                    .forGetter(occupation -> occupation.kind().persistedId()),
                            Codec.LONG.optionalFieldOf(PersistedFields.PERSON_OCCUPATION_WORKPLACE)
                                    .xmap(workplace -> workplace.map(BuildingId::of),
                                            workplace -> workplace.map(BuildingId::value))
                                    .forGetter(Occupation::workplace))
                    .apply(instance, (kind, workplace) -> Occupation.fromPersisted(kind, workplace)));

    private static MapCodec<List<PersonId>> personParentsCodec() {
        return PARENTS_CODEC.xmap(ids -> ids, ids -> ids);
    }

    /**
     * A closed set of names mapped to a core enum, with an unknown name reported as a decode
     * failure rather than thrown.
     *
     * <p>The vocabulary itself lives in the core, beside the thing it names, so the on-disk words are
     * decided in one place and the codec only translates. The failure mode is the point: a name this
     * build does not know is an unreadable document, and unreadable is a state the loader already
     * knows how to handle — it keeps the file and starts read-only — whereas an exception escaping a
     * decoder would be a crash.
     */
    private static <E> Codec<E> namedEnum(String what, java.util.function.Function<String, E> fromId,
            java.util.function.Function<E, String> toId) {
        return Codec.STRING.comapFlatMap(id -> {
            try {
                return DataResult.success(fromId.apply(id));
            } catch (IllegalArgumentException e) {
                return DataResult.error(() -> "unknown " + what + ": " + id);
            }
        }, toId);
    }

    private static final Codec<BuildingType> BUILDING_TYPE_CODEC = namedEnum("building type",
            BuildingType::byPersistedId, BuildingType::persistedId);

    /**
     * A resource kind, by its persisted name. An unknown name is a decode failure rather than an
     * exception, and a silent substitution would be the worst possible reading of a corrupt file:
     * timber counted as food is a world that is quietly lying about its own stocks.
     */
    private static final Codec<ResourceKind> RESOURCE_KIND_CODEC =
            namedEnum("resource kind", ResourceKind::byPersistedId, ResourceKind::persistedId);

    private static final Codec<BuildingProjection.Status> PROJECTION_STATUS_CODEC =
            namedEnum("building projection status",
                    BuildingProjection.Status::byPersistedId, BuildingProjection.Status::persistedId);

    private static final Codec<BlockKind> BLOCK_KIND_CODEC = namedEnum("block kind",
            BlockKind::byPersistedId, BlockKind::persistedId);

    /**
     * How much construction a building has had, always written and tolerated as absent.
     *
     * <p>Absent means "the build that wrote this file had no construction model", which has one
     * sensible reading: the building is finished. Under schema 9 a declared building was already the
     * finished thing — its projection could be requested the moment it existed — so a world whose
     * projection progress is complete must load as a building that has finished constructing, or
     * the core's own rule that a projection cannot outrun its construction would refuse the file.
     * It is a stated modelling decision rather than a fact recovered from the file; see
     * {@code docs/adr/0012-logical-construction.md}.
     */
    private static final MapCodec<Long> CONSTRUCTION_WORK_CODEC = Codec.LONG
            .optionalFieldOf(PersistedFields.BUILDING_CONSTRUCTION_WORK)
            .xmap(optionalWork -> optionalWork.orElse(Construction.DEFAULT_REQUIRED_WORK), Optional::of);

    /**
     * How much construction a building needs, always written and tolerated as absent.
     *
     * <p>Absent takes the same requirement a new building is declared with, which is the only
     * reading available: schema 9 recorded no requirement, and a requirement dug out of a file
     * would be an invented fact.
     */
    private static final MapCodec<Long> CONSTRUCTION_REQUIRED_CODEC = Codec.LONG
            .optionalFieldOf(PersistedFields.BUILDING_CONSTRUCTION_REQUIRED)
            .xmap(optionalRequired -> optionalRequired.orElse(Construction.DEFAULT_REQUIRED_WORK),
                    Optional::of);

    /**
     * The one cell that paused a conflicted projection.
     *
     * <p>Written only when there is a conflict. This is genuinely absent-or-present data rather than
     * a defaultable value, so unlike {@link #SEED_CODEC} it is <i>not</i> forced to always be
     * written: a building that is projecting has no conflict, and saying so by omitting the field is
     * the honest encoding.
     */
    private static final MapCodec<Optional<BuildingProjection.Conflict>> OPTIONAL_CONFLICT_CODEC =
            // The explicit type witness is needed because the target type sits on
            // optionalFieldOf's return, and inference cannot flow it back through the receiver to
            // create's own type parameter; without it O resolves to Object and no group matches.
            RecordCodecBuilder.<BuildingProjection.Conflict>create(instance -> instance.group(
                            Codec.INT.fieldOf(PersistedFields.BUILDING_CONFLICT_X)
                                    .forGetter(BuildingProjection.Conflict::x),
                            Codec.INT.fieldOf(PersistedFields.BUILDING_CONFLICT_Y)
                                    .forGetter(BuildingProjection.Conflict::y),
                            Codec.INT.fieldOf(PersistedFields.BUILDING_CONFLICT_Z)
                                    .forGetter(BuildingProjection.Conflict::z),
                            BLOCK_KIND_CODEC.fieldOf(PersistedFields.BUILDING_CONFLICT_KIND)
                                    .forGetter(BuildingProjection.Conflict::observed))
                            .apply(instance, BuildingProjection.Conflict::new))
                    .optionalFieldOf(PersistedFields.BUILDING_CONFLICT);

    /**
     * A logical building: identity, ownership, anchor, base height, construction progress and
     * projection progress.
     *
     * <p>Note what is <b>not</b> here: no blueprint, no block, no chunk. The shape of a building is
     * code that ships with the mod, and the document records only how far the two kinds of progress
     * have got. That is what makes a building loadable with no world present at all, and it is why
     * the two halves of a building can be reasoned about separately.
     *
     * <p>The construction counters are two independent longs rather than a stored status, because
     * "complete" is arithmetic: work equal to required. Storing it would add a third field that
     * could disagree with the two it summarises, and the core rejects such a record anyway.
     */
    private static final Codec<Building> BUILDING_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    Codec.LONG.fieldOf(PersistedFields.BUILDING_ID)
                            .forGetter(building -> building.id().value()),
                    BUILDING_TYPE_CODEC.fieldOf(PersistedFields.BUILDING_TYPE)
                            .forGetter(Building::type),
                    Codec.LONG.fieldOf(PersistedFields.BUILDING_SETTLEMENT)
                            .forGetter(building -> building.settlementId().value()),
                    DIMENSION_CODEC.forGetter(building -> building.anchor().dimension()),
                    Codec.INT.fieldOf(PersistedFields.BUILDING_X)
                            .forGetter(building -> building.anchor().x()),
                    Codec.INT.fieldOf(PersistedFields.BUILDING_Z)
                            .forGetter(building -> building.anchor().z()),
                    Codec.INT.fieldOf(PersistedFields.BUILDING_BASE_Y)
                            .forGetter(Building::baseY),
                    CONSTRUCTION_WORK_CODEC.forGetter(building -> building.construction().work()),
                    CONSTRUCTION_REQUIRED_CODEC.forGetter(building -> building.construction().required()),
                    Codec.LONG.fieldOf(PersistedFields.BUILDING_CLAIMED_MASK)
                            .forGetter(building -> building.projection().claimedMask()),
                    PROJECTION_STATUS_CODEC.fieldOf(PersistedFields.BUILDING_STATUS)
                            .forGetter(building -> building.projection().status()),
                    OPTIONAL_CONFLICT_CODEC.forGetter(building -> building.projection().conflict()))
            .apply(instance, (id, type, settlement, dimension, x, z, baseY, constructionWork,
                    constructionRequired, claimedMask, status, conflict)
                    -> new Building(BuildingId.of(id), type, SettlementId.of(settlement),
                            new WorldPosition(dimension, x, z), baseY,
                            new Construction(constructionWork, constructionRequired),
                            new BuildingProjection(claimedMask, status, conflict))));

    /**
     * The demand of a household's most recent completed daily allocation, absent if it never had one.
     *
     * <p>Two fields rather than one, so that "never observed" is genuinely <i>absent</i> data rather
     * than a zero. Zero is a real observation — it is what a household with no living members
     * records, and it is what a household receives from an empty settlement — and those are
     * different facts, so they are not collapsed into one number.
     *
     * <p>Every arithmetic rule about the stored values lives in {@link FoodSecurity}'s constructor:
     * a negative demand, an allocation above the demand, a negative streak, or a streak that could
     * not have accumulated given the day it ends on are all refused there, so this codec has nothing
     * to re-check.
     */
    private static final MapCodec<Optional<Long>> HOUSEHOLD_FOOD_DEMAND_CODEC =
            Codec.LONG.optionalFieldOf(PersistedFields.HOUSEHOLD_FOOD_DEMAND);

    /** The allocation of a household's most recent completed daily allocation; see above. */
    private static final MapCodec<Optional<Long>> HOUSEHOLD_FOOD_ALLOCATED_CODEC =
            Codec.LONG.optionalFieldOf(PersistedFields.HOUSEHOLD_FOOD_ALLOCATED);

    /**
     * A household's consecutive shortage days, defaulting to zero when the field is absent.
     *
     * <p>Written unconditionally, unlike the pair it belongs to, because zero <i>is</i> a
     * meaningful streak for a household with no observation: it has never been short, which is
     * true. What is absent is the observation, not the streak.
     */
    private static final MapCodec<Long> HOUSEHOLD_FOOD_SHORTAGE_DAYS_CODEC =
            Codec.LONG.optionalFieldOf(PersistedFields.HOUSEHOLD_FOOD_SHORTAGE_DAYS)
                    .xmap(optional -> optional.orElse(0L), Optional::of);

    /**
     * The total modelled demand across a household's <i>current</i> consecutive shortage days.
     *
     * <p>Written only when that episode's depth is known, and written as a pair with the
     * allocation below. The two together are the whole of what a shortage episode records: they
     * are counted arithmetic over the daily results already computed by the food subsystem, they
     * mean nothing beyond that, and nothing in the simulation reads them to decide anything yet.
     * The derived shortfall and the derived fulfilment are deliberately not stored — they are
     * functions of these two numbers and would be a second, diverging copy of the same fact.
     *
     * <p>Absent is a real, expected state and it is not a zero. A household that has never been
     * short has no episode; a household carrying a streak restored from schema 19 has an episode
     * whose depth was never recorded, and writing zero for it would assert that a household in a
     * live shortage has been fed nothing. See {@code docs/adr/0027-shortage-episodes.md}.
     */
    private static final MapCodec<Optional<Long>> HOUSEHOLD_FOOD_EPISODE_DEMAND_CODEC =
            Codec.LONG.optionalFieldOf(PersistedFields.HOUSEHOLD_FOOD_EPISODE_DEMAND);

    /**
     * The total food allocated to a household across the same days as
     * {@link #HOUSEHOLD_FOOD_EPISODE_DEMAND_CODEC} above; see there. It is stored beside the
     * demand rather than a shortfall because "ten unmet units" says nothing about severity: a
     * household short one unit a day and one short nineteen are not the same event.
     */
    private static final MapCodec<Optional<Long>> HOUSEHOLD_FOOD_EPISODE_ALLOCATED_CODEC =
            Codec.LONG.optionalFieldOf(PersistedFields.HOUSEHOLD_FOOD_EPISODE_ALLOCATED);

    /**
     * A logical household: identity, settlement, members and an optional home.
     *
     * <p>Members are a list of person ids in membership order, and the home is a building id, so
     * nothing here is a coordinate, a chunk or an entity. Note what is <b>not</b> written: no
     * reverse relationship, no member count, no residence position and no copy of a person or a
     * building. A household names what it holds, and everything else is derived on load — which is
     * what keeps one canonical direction on disk as well as in memory.
     *
     * <p>The home is written only when there is one. A household with no home is a complete,
     * ordinary household, so unlike a seed or a construction counter there is nothing to default —
     * see {@code docs/adr/0014-households.md}.
     */
    private static final Codec<Household> HOUSEHOLD_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    Codec.LONG.fieldOf(PersistedFields.HOUSEHOLD_ID)
                            .forGetter(household -> household.id().value()),
                    Codec.LONG.fieldOf(PersistedFields.HOUSEHOLD_SETTLEMENT)
                            .forGetter(household -> household.settlementId().value()),
                    Codec.LONG.listOf().fieldOf(PersistedFields.HOUSEHOLD_MEMBERS)
                            .forGetter(household -> household.members().stream().map(PersonId::value).toList()),
                    Codec.LONG.optionalFieldOf(PersistedFields.HOUSEHOLD_HOME)
                            .xmap(optional -> optional.map(BuildingId::of),
                                    home -> home.map(BuildingId::value))
                            .forGetter(Household::home),
                    HOUSEHOLD_FOOD_DEMAND_CODEC.forGetter(
                            household -> household.foodSecurity().lastDay()
                                    .map(FoodSecurity.DailyAllocation::demand)),
                    HOUSEHOLD_FOOD_ALLOCATED_CODEC.forGetter(
                            household -> household.foodSecurity().lastDay()
                                    .map(FoodSecurity.DailyAllocation::allocated)),
                    HOUSEHOLD_FOOD_SHORTAGE_DAYS_CODEC.forGetter(
                            household -> household.foodSecurity().consecutiveShortageDays()),
                    HOUSEHOLD_FOOD_EPISODE_DEMAND_CODEC.forGetter(
                            household -> household.foodSecurity().shortageEpisode()
                                    .map(FoodSecurity.ShortageEpisode::demand)),
                    HOUSEHOLD_FOOD_EPISODE_ALLOCATED_CODEC.forGetter(
                            household -> household.foodSecurity().shortageEpisode()
                                    .map(FoodSecurity.ShortageEpisode::allocated)))
            .apply(instance, (id, settlement, members, home, foodDemand, foodAllocated, shortageDays,
                    episodeDemand, episodeAllocated) ->
                    new Household(
                            HouseholdId.of(id), SettlementId.of(settlement),
                            members.stream().map(PersonId::of).toList(), home,
                            foodSecurityOf(id, foodDemand, foodAllocated, shortageDays,
                                    episodeDemand, episodeAllocated))));

    /**
     * Rebuilds one household's food security from the five stored fields.
     *
     * <p>The last day and the shortage episode are each a <i>pair</i>, and a file holding one half of
     * either is refused rather than resolved, because half an observation is not a smaller truth, it
     * is a corrupt document. A file with neither pair is the honest shape of a household with no
     * history: a schema 19 or earlier household, which knew its streak but never its episode depth,
     * or one that has not yet completed a daily allocation.
     *
     * <p>Both absent pairs are the same encoding, and the streak is what separates their meanings —
     * a zero streak with no episode is "nothing is happening", a nonzero streak with no episode is
     * "something is happening and its depth was never recorded". That is why an absent episode is
     * not defaulted to zero: a zero would claim a household in a live shortage was being fed
     * nothing at all, which is the one thing a migration must never assert.
     *
     * <p>Everything else is {@link FoodSecurity}'s own business: the arithmetic refuses a negative
     * demand, an allocation above the demand, a negative streak, a streak that could not have
     * accumulated given the day it ends on, and an episode recorded beside a zero streak.
     */
    private static FoodSecurity foodSecurityOf(long householdId, Optional<Long> demand,
            Optional<Long> allocated, long shortageDays, Optional<Long> episodeDemand,
            Optional<Long> episodeAllocated) {
        if (demand.isPresent() != allocated.isPresent()) {
            throw new IllegalArgumentException("household " + householdId + " stores "
                    + (demand.isPresent() ? "food_demand" : "food_allocated")
                    + " without the other: a completed daily allocation is a pair");
        }
        if (episodeDemand.isPresent() != episodeAllocated.isPresent()) {
            throw new IllegalArgumentException("household " + householdId + " stores "
                    + (episodeDemand.isPresent() ? "food_episode_demand" : "food_episode_allocated")
                    + " without the other: a shortage episode is a pair");
        }
        Optional<FoodSecurity.ShortageEpisode> episode = episodeDemand
                .map(total -> new FoodSecurity.ShortageEpisode(total, episodeAllocated.orElseThrow()));
        return new FoodSecurity(
                demand.map(day -> new FoodSecurity.DailyAllocation(day, allocated.orElseThrow())),
                shortageDays, episode);
    }

    /**
     * One stored quantity: a kind and a whole number of logical units.
     *
     * <p>Deliberately a pair of flat fields rather than a map. A map in NBT would have to pick an
     * iteration order to write, which is exactly the thing {@code ResourceLedger.entries()} refuses
     * to depend on, and it would make a duplicate kind structurally impossible — so the encoding
     * would never exercise the rule that a duplicate is rejected rather than resolved. As two
     * fields a file can say the same kind twice, and the ledger refuses it.
     */
    private static final Codec<StoredQuantity> STORED_QUANTITY_CODEC =
            RecordCodecBuilder.<StoredQuantity>create(instance -> instance.group(
                            RESOURCE_KIND_CODEC.fieldOf(PersistedFields.RESOURCE_KIND)
                                    .forGetter(StoredQuantity::kind),
                            Codec.LONG.fieldOf(PersistedFields.RESOURCE_QUANTITY)
                                    .forGetter(StoredQuantity::quantity))
                    .apply(instance, StoredQuantity::new));

    /**
     * A settlement's whole resource ledger, always written and tolerated as absent.
     *
     * <p>Absent means the file predates resource accounting, which can only ever have meant the
     * settlement held nothing: nothing wrote a quantity, so there is no count to recover. That is a
     * reading with one possible meaning rather than a modelling default, in the same family as an
     * absent people list or an absent household list — and emphatically not in the family of an
     * absent population, which <i>is</i> a modelling default. See
     * {@code docs/adr/0022-resource-ledger.md}.
     *
     * <p>A zero quantity is written rather than omitted. A settlement that was credited and then
     * spent everything is holding a zero, and that is a state worth being able to read back; storing
     * only what is non-zero would make "has run out" indistinguishable from "never had any".
     *
     * <p>Two kinds of bad entry are refused rather than absorbed. A negative quantity is rejected by
     * the ledger's own constructor, and a kind listed twice is rejected here before it can be
     * silently collapsed into one row — a file that says a settlement holds 10 food and then 5 food
     * is not a file with an ordering problem, it is a file whose meaning is not knowable, and
     * picking one of the two numbers would be inventing data. Both surface as an exception from the
     * decoder, which is this class's stated policy for invalid values: the loader treats the file as
     * unreadable and leaves it alone.
     */
    private static final MapCodec<ResourceLedger> RESOURCES_CODEC = Codec
            .list(STORED_QUANTITY_CODEC)
            .optionalFieldOf(PersistedFields.SETTLEMENT_RESOURCES)
            .xmap(optional -> optional.map(quantities -> {
                        Map<ResourceKind, Long> byKind = new EnumMap<>(ResourceKind.class);
                        for (StoredQuantity stored : quantities) {
                            Long previous = byKind.putIfAbsent(stored.kind(), stored.quantity());
                            if (previous != null) {
                                throw new IllegalArgumentException("settlement resources list "
                                        + stored.kind().persistedId() + " twice, with quantities "
                                        + previous + " and " + stored.quantity());
                            }
                        }
                        return new ResourceLedger(byKind);
                    }).orElse(ResourceLedger.EMPTY),
                    ledger -> Optional.of(ledger.entries().stream()
                            .map(entry -> new StoredQuantity(entry.getKey(), entry.getValue()))
                            .toList()));

    /** One kind/quantity pair as it sits on disk, before the ledger decides what it means. */
    private record StoredQuantity(ResourceKind kind, long quantity) {
    }

    /**
     * A settlement's display name, or its absence, added in schema 23.
     *
     * <p>The exact shape {@link #NAME_CODEC} already has for a person, and for the same two reasons.
     * It is written only when there is one, because the absence <i>is</i> the meaning: a file with no
     * {@code name} field says the model has no name for that place. The {@code Optional}-returning
     * {@code optionalFieldOf} overload is used deliberately — the {@code (name, default)} form omits a
     * field equal to the default, and a default here would be a fabricated label rather than a policy
     * default. And a name that is present but blank, over-long or control-bearing still fails to build
     * a {@link Settlement}, because this codec reads and the record validates; nothing is quietly
     * downgraded to unknown. See {@code docs/adr/0041-name-and-identity-label-semantics.md}.
     */
    private static final MapCodec<Optional<String>> SETTLEMENT_NAME_CODEC = Codec.STRING
            .optionalFieldOf(PersistedFields.SETTLEMENT_NAME);

    /** A single settlement, flat and self-describing. */
    private static final Codec<Settlement> SETTLEMENT_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    Codec.LONG.fieldOf(PersistedFields.SETTLEMENT_ID).forGetter(settlement -> settlement.id().value()),
                    SETTLEMENT_NAME_CODEC.forGetter(Settlement::name),
                    Codec.LONG.fieldOf(PersistedFields.SETTLEMENT_FOUNDED_AT)
                            .forGetter(settlement -> settlement.foundedAt().tick()),
                    POPULATION_CODEC.forGetter(Settlement::population),
                    CAPACITY_CODEC.forGetter(Settlement::subsistenceCapacity),
                    DIMENSION_CODEC.forGetter(settlement -> settlement.location().dimension()),
                    Codec.INT.fieldOf(PersistedFields.SETTLEMENT_X)
                            .forGetter(settlement -> settlement.location().x()),
                    Codec.INT.fieldOf(PersistedFields.SETTLEMENT_Z)
                            .forGetter(settlement -> settlement.location().z()),
                    RESOURCES_CODEC.forGetter(Settlement::resources))
            .apply(instance, (id, name, foundedAt, population, capacity, dimension, x, z, resources)
                    -> new Settlement(SettlementId.of(id), name, SimulationTime.of(foundedAt),
                            new WorldPosition(dimension, x, z), population, capacity, resources)));


    /**
     * A person's coarse biological classification, added in schema 21.
     *
     * <p>An absent field means the model does not know, permanently and for the same reason an absent
     * birth tick does: nothing in an older file records it, and nothing in an older file can support
     * a guess. A name this build does not know is a decode failure rather than an exception, because
     * a person's biology silently becoming a different class is the worst possible reading of a
     * corrupt file — see {@code docs/adr/0040-reproductive-identity.md}.
     */
    private static final MapCodec<Optional<BiologicalSex>> SEX_CODEC = namedEnum("biological sex",
            BiologicalSex::byPersistedId, BiologicalSex::persistedId)
            .optionalFieldOf(PersistedFields.PERSON_SEX);

    /**
     * A person's human name, or its absence.
     *
     * <p>Written only when there is one, because the absence <i>is</i> the meaning: a file with no
     * {@code name} field says the model does not know what this person is called, which is a
     * different and equally true statement from the one a name would make. The {@code Optional}-
     * returning {@code optionalFieldOf} overload is used deliberately — the {@code (name, default)}
     * form omits any field equal to the default, and a default here would be a fabricated name rather
     * than a policy default. A name that is present but blank, over-long or control-bearing still
     * fails to build a {@link Person}, because this codec reads and the record validates; nothing is
     * quietly downgraded to unknown. See {@code docs/adr/0041-name-and-identity-label-semantics.md}.
     */
    private static final MapCodec<Optional<String>> NAME_CODEC = Codec.STRING
            .optionalFieldOf(PersistedFields.PERSON_NAME);

    /** A logical person, including only the projection generation used to fence stale entities. */
    private static final Codec<Person> PERSON_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    Codec.LONG.fieldOf(PersistedFields.PERSON_ID).forGetter(person -> person.id().value()),
                    NAME_CODEC.forGetter(Person::name),
                    Codec.LONG.fieldOf(PersistedFields.PERSON_SETTLEMENT)
                            .forGetter(person -> person.settlementId().value()),
                    ALIVE_CODEC.forGetter(Person::alive),
                    Codec.LONG.fieldOf(PersistedFields.PERSON_PROJECTION_EPOCH)
                            .forGetter(Person::projectionEpoch),
                    Codec.BOOL.fieldOf(PersistedFields.PERSON_PROJECTION_ACTIVE)
                            .forGetter(Person::projectionActive),
                    personParentsCodec().forGetter(Person::parents),
                    SPOUSE_CODEC.forGetter(Person::canonicalSpouse),
                    BIRTH_TIME_CODEC.forGetter(Person::birthAt),
                    PERSON_LOCATION_CODEC.forGetter(Person::location),
                    OCCUPATION_CODEC.forGetter(Person::occupation),
                    SEX_CODEC.forGetter(Person::biologicalSex))
            .apply(instance, (id, name, settlement, alive, epoch, active, parents, spouse, birthAt, location,
                    occupation, sex) ->
                    new Person(PersonId.of(id), name, SettlementId.of(settlement), alive, epoch, active,
                            parents, spouse, birthAt, location, occupation, sex)));

    /**
     * A founding fact. The settlement is nested whole rather than referenced by id, so the fact
     * records what was true when it happened rather than pointing at whatever is true later.
     */
    private static final Codec<SettlementFounded> SETTLEMENT_FOUNDED_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    historyType(SETTLEMENT_FOUNDED_TYPE).forGetter(ignored -> SETTLEMENT_FOUNDED_TYPE),
                    Codec.LONG.fieldOf(PersistedFields.HISTORY_AT).forGetter(fact -> fact.at().tick()),
                    SETTLEMENT_CODEC.fieldOf(PersistedFields.HISTORY_SETTLEMENT)
                            .forGetter(SettlementFounded::settlement))
            .apply(instance, (type, at, settlement) -> new SettlementFounded(
                    SimulationTime.of(at), settlement)));

    /** A death fact snapshots the retained logical person, never a physical entity. */
    private static final Codec<PersonDied> PERSON_DIED_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    historyType(PERSON_DIED_TYPE).forGetter(ignored -> PERSON_DIED_TYPE),
                    Codec.LONG.fieldOf(PersistedFields.HISTORY_AT).forGetter(fact -> fact.at().tick()),
                    PERSON_CODEC.fieldOf(PersistedFields.HISTORY_PERSON).forGetter(PersonDied::person))
            .apply(instance, (type, at, person) -> new PersonDied(SimulationTime.of(at), person)));

    /**
     * A birth fact snapshots the newborn as the birth transaction left them: alive, born at the
     * fact's own time, and carrying the parent ids the birth recorded. It is the newest fact type
     * (schema 14), so a file written before it can only mean a world where no birth was recorded.
     */
    private static final Codec<PersonBorn> PERSON_BORN_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    historyType(PERSON_BORN_TYPE).forGetter(ignored -> PERSON_BORN_TYPE),
                    Codec.LONG.fieldOf(PersistedFields.HISTORY_AT).forGetter(fact -> fact.at().tick()),
                    PERSON_CODEC.fieldOf(PersistedFields.HISTORY_PERSON).forGetter(PersonBorn::newborn))
            .apply(instance, (type, at, newborn) -> new PersonBorn(SimulationTime.of(at), newborn)));

    /**
     * Dispatches the closed fact union by its persisted type. A missing type is the schema 3 to 7
     * founding-only shape; schema 8 always writes both fact types explicitly.
     */
    private static final Codec<HistoricalFact> HISTORICAL_FACT_CODEC = new Codec<>() {
        @Override
        public <T> DataResult<Pair<HistoricalFact, T>> decode(DynamicOps<T> ops, T input) {
            String type = new Dynamic<>(ops, input).get(PersistedFields.HISTORY_TYPE)
                    .asString().result().orElse(SETTLEMENT_FOUNDED_TYPE);
            if (SETTLEMENT_FOUNDED_TYPE.equals(type)) {
                return SETTLEMENT_FOUNDED_CODEC.decode(ops, input)
                        .map(decoded -> decoded.mapFirst(fact -> (HistoricalFact) fact));
            }
            if (PERSON_DIED_TYPE.equals(type)) {
                return PERSON_DIED_CODEC.decode(ops, input)
                        .map(decoded -> decoded.mapFirst(fact -> (HistoricalFact) fact));
            }
            if (PERSON_BORN_TYPE.equals(type)) {
                return PERSON_BORN_CODEC.decode(ops, input)
                        .map(decoded -> decoded.mapFirst(fact -> (HistoricalFact) fact));
            }
            return DataResult.error(() -> "unknown historical fact type: " + type);
        }

        @Override
        public <T> DataResult<T> encode(HistoricalFact fact, DynamicOps<T> ops, T input) {
            if (fact instanceof SettlementFounded founded) {
                return SETTLEMENT_FOUNDED_CODEC.encode(founded, ops, input);
            }
            if (fact instanceof PersonDied died) {
                return PERSON_DIED_CODEC.encode(died, ops, input);
            }
            if (fact instanceof PersonBorn born) {
                return PERSON_BORN_CODEC.encode(born, ops, input);
            }
            return DataResult.error(() -> "unknown historical fact type: " + fact.getClass().getSimpleName());
        }
    };

    /**
     * One pair that has ended: its two endpoints, canonically oriented, and when the model saw it end.
     *
     * <p><b>Both endpoints are written, and a symmetric copy is not.</b> A record at each endpoint would
     * be two copies of one fact, free to disagree after a partial write, which is the failure the
     * canonical one-sided spouse link exists to prevent; the endpoints are stored in canonical order and
     * a file that lists them the other way round reads back as the same record, because the record's own
     * constructor orients them.
     *
     * <p><b>An absent end tick is the meaning, not a missing value.</b> The {@code Optional}-returning
     * overload is used deliberately: {@code optionalFieldOf(name, 0L)} would write a tick for every
     * undated record and so make a migrated pair indistinguishable from one this simulation watched end
     * at tick zero. A file that omits the field says what the model actually knows — that the pair is
     * over and that nobody recorded when — and it is the same shape
     * {@code docs/adr/0054-relationship-lifecycle.md} decided for every archived end.
     */
    private static final Codec<EndedPair> ENDED_PAIR_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    Codec.LONG.fieldOf(PersistedFields.ENDED_PAIR_FIRST)
                            .forGetter(pair -> pair.first().value()),
                    Codec.LONG.fieldOf(PersistedFields.ENDED_PAIR_SECOND)
                            .forGetter(pair -> pair.second().value()),
                    Codec.LONG.optionalFieldOf(PersistedFields.ENDED_PAIR_ENDED_AT)
                            .xmap(optional -> optional.map(SimulationTime::of), at -> at.map(SimulationTime::tick))
                            .forGetter(EndedPair::endedAt))
            .apply(instance, (first, second, endedAt) -> new EndedPair(PersonId.of(first),
                    PersonId.of(second), endedAt)));

    static final Codec<SimulationData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    Codec.INT.fieldOf(PersistedFields.DATA_VERSION).forGetter(SimulationData::dataVersion),
                    Codec.LONG.fieldOf(PersistedFields.TICK).forGetter(SimulationData::tick),
                    // Tolerated as absent because schemas 1 to 5 had no seed; a world without one
                    // takes the single documented default, and keeps its own once it has one.
                    SEED_CODEC.forGetter(SimulationData::seed),
                    // Tolerated as absent because schema 1 had no settlement list — and it can only
                    // ever have meant "no settlements", so no default is at risk here.
                    optionalOnReadAlwaysWritten(SETTLEMENT_CODEC, PersistedFields.SETTLEMENTS)
                            .forGetter(SimulationData::settlements),
                    // Tolerated as absent because schemas 1 to 6 had no logical people. Absent can
                    // only have meant an empty list; the current writer always emits it.
                    optionalOnReadAlwaysWritten(PERSON_CODEC, PersistedFields.PEOPLE)
                            .forGetter(SimulationData::people),
                    // Tolerated as absent because schemas 1 to 8 had no logical buildings. Absent
                    // can only have meant an empty list, so upgrading a world never manufactures a
                    // building or any projection progress; the current writer always emits it.
                    optionalOnReadAlwaysWritten(BUILDING_CODEC, PersistedFields.BUILDINGS)
                            .forGetter(SimulationData::buildings),
                    // Tolerated as absent because schemas 1 to 10 had no logical households. Absent
                    // can only have meant an empty list, so upgrading a world never manufactures a
                    // household, a membership or a residence; the current writer always emits it.
                    optionalOnReadAlwaysWritten(HOUSEHOLD_CODEC, PersistedFields.HOUSEHOLDS)
                            .forGetter(SimulationData::households),
                    // Tolerated as absent because schemas 1 and 2 had no history. Absent meant
                    // nothing had been recorded, which is exactly what those versions meant — and it
                    // means loading an old world adds no facts it never recorded.
                    optionalOnReadAlwaysWritten(HISTORICAL_FACT_CODEC, PersistedFields.HISTORY)
                            .forGetter(SimulationData::history),
                    // Tolerated as absent because schemas 1 to 23 could not record an ended pair at
                    // all. Absent can only have meant "none as far as this file can say", so loading
                    // an old world manufactures no relationship history — and a schema 23 link whose
                    // endpoint is dead is turned into one of these records by the 23-to-24 migration
                    // rather than here.
                    optionalOnReadAlwaysWritten(ENDED_PAIR_CODEC, PersistedFields.ENDED_PAIRS)
                            .forGetter(SimulationData::endedPairs))
            .apply(instance, SimulationData::new));

    private SimulationDataCodec() {
    }

    /**
     * A list that an older schema may not have had, but that this build always writes — including
     * when it is empty.
     *
     * <p>Deliberately not {@code optionalFieldOf(name, List.of())}. That overload omits the field
     * whenever the value equals the default, so an empty world would be written with no settlement
     * and no history field at all: a file whose <i>shape</i> depends on a default, and one that a
     * reader can only tell apart from a schema-1 file by trusting the version number. That is the
     * same trap {@link #DIMENSION_CODEC} avoids, and it was found by loading a real world rather
     * than by a test: an empty history silently vanished from disk. The {@link Optional}-returning
     * overload has no such rule — {@code Optional.of(list)} never equals {@code Optional.empty()} —
     * so every document this build writes carries both fields and describes itself.
     */
    private static <T> MapCodec<List<T>> optionalOnReadAlwaysWritten(Codec<T> elementCodec, String fieldName) {
        return Codec.list(elementCodec)
                .optionalFieldOf(fieldName)
                .xmap(optional -> optional.orElse(List.of()), Optional::of);
    }

    /**
     * Writes a closed-union discriminator explicitly. Missing means the sole legacy founding fact;
     * an explicitly different value is rejected instead of being coerced into another fact type.
     */
    private static MapCodec<String> historyType(String expected) {
        return Codec.STRING.optionalFieldOf(PersistedFields.HISTORY_TYPE)
                .xmap(actual -> {
                    String found = actual.orElse(SETTLEMENT_FOUNDED_TYPE);
                    if (!expected.equals(found)) {
                        throw new IllegalArgumentException("expected history type " + expected + " but found " + found);
                    }
                    return found;
                }, ignored -> Optional.of(expected));
    }
}
