package com.citystates.neoforge.persistence;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.data.PersistedFields;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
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
 *       subsistence capacity, schema 5 files have no seed, and schema 6 files have no people; all
 *       of them must still decode. The
 *       default a missing field takes is its historical meaning — see the comments on each field —
 *       and files written now always carry them.
 *   <li><b>Invalid values throw.</b> The core's constructors reject bad data, and letting that
 *       exception escape is intentional: the caller treats an undecodable file as unreadable and
 *       leaves it alone, rather than silently repairing somebody's world into something plausible.
 * </ul>
 */
final class SimulationDataCodec {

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
     * sensible reading: the settlement was never modelled demographically and takes the founding
     * baseline. That is a stated modelling decision rather than a fact recovered from the file —
     * see {@code docs/adr/0007-population.md} — and it is the same shape of default as the
     * dimension: absence has a single meaning, so one decoder for every schema is still correct.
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
     * founding population. That is a stated modelling decision, not a fact recovered from the file —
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

    /** A single settlement, flat and self-describing. */
    private static final Codec<Settlement> SETTLEMENT_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    Codec.LONG.fieldOf(PersistedFields.SETTLEMENT_ID).forGetter(settlement -> settlement.id().value()),
                    Codec.STRING.fieldOf(PersistedFields.SETTLEMENT_NAME).forGetter(Settlement::name),
                    Codec.LONG.fieldOf(PersistedFields.SETTLEMENT_FOUNDED_AT)
                            .forGetter(settlement -> settlement.foundedAt().tick()),
                    POPULATION_CODEC.forGetter(Settlement::population),
                    CAPACITY_CODEC.forGetter(Settlement::subsistenceCapacity),
                    DIMENSION_CODEC.forGetter(settlement -> settlement.location().dimension()),
                    Codec.INT.fieldOf(PersistedFields.SETTLEMENT_X)
                            .forGetter(settlement -> settlement.location().x()),
                    Codec.INT.fieldOf(PersistedFields.SETTLEMENT_Z)
                            .forGetter(settlement -> settlement.location().z()))
            .apply(instance, (id, name, foundedAt, population, capacity, dimension, x, z) -> new Settlement(
                    SettlementId.of(id), name, SimulationTime.of(foundedAt),
                    new WorldPosition(dimension, x, z), population, capacity)));


    /** A logical person, including only the projection generation used to fence stale entities. */
    private static final Codec<Person> PERSON_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    Codec.LONG.fieldOf(PersistedFields.PERSON_ID).forGetter(person -> person.id().value()),
                    Codec.STRING.fieldOf(PersistedFields.PERSON_NAME).forGetter(Person::name),
                    Codec.LONG.fieldOf(PersistedFields.PERSON_SETTLEMENT)
                            .forGetter(person -> person.settlementId().value()),
                    Codec.LONG.fieldOf(PersistedFields.PERSON_PROJECTION_EPOCH)
                            .forGetter(Person::projectionEpoch),
                    Codec.BOOL.fieldOf(PersistedFields.PERSON_PROJECTION_ACTIVE)
                            .forGetter(Person::projectionActive))
            .apply(instance, (id, name, settlement, epoch, active) -> new Person(
                    PersonId.of(id), name, SettlementId.of(settlement), epoch, active)));

    /**
     * A founding fact. The settlement is nested whole rather than referenced by id, so the fact
     * records what was true when it happened rather than pointing at whatever is true later.
     */
    private static final Codec<SettlementFounded> SETTLEMENT_FOUNDED_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    Codec.LONG.fieldOf(PersistedFields.HISTORY_AT).forGetter(fact -> fact.at().tick()),
                    SETTLEMENT_CODEC.fieldOf(PersistedFields.HISTORY_SETTLEMENT)
                            .forGetter(SettlementFounded::settlement))
            .apply(instance, (at, settlement) -> new SettlementFounded(SimulationTime.of(at), settlement)));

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
                    // Tolerated as absent because schemas 1 and 2 had no history. Absent meant
                    // nothing had been recorded, which is exactly what those versions meant — and it
                    // means loading an old world adds no facts it never recorded.
                    optionalOnReadAlwaysWritten(SETTLEMENT_FOUNDED_CODEC, PersistedFields.HISTORY)
                            .xmap(SimulationDataCodec::asFacts, SimulationDataCodec::asFoundingFacts)
                            .forGetter(SimulationData::history))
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

    private static List<HistoricalFact> asFacts(List<SettlementFounded> founded) {
        return List.<HistoricalFact>copyOf(founded);
    }

    /**
     * The encoded history format of schema 3 has no type discriminator, because exactly one kind of
     * fact exists. That keeps the format honest about what it knows, and puts the cost here: adding a
     * second kind of fact is a schema change that has to teach this method (and the format) about it,
     * rather than a name that quietly appears in a file.
     */
    private static List<SettlementFounded> asFoundingFacts(List<HistoricalFact> facts) {
        List<SettlementFounded> founded = new ArrayList<>(facts.size());
        for (HistoricalFact fact : facts) {
            if (!(fact instanceof SettlementFounded settlementFounded)) {
                throw new IllegalArgumentException("the on-disk history format of schema "
                        + SimulationData.CURRENT_VERSION + " only knows settlement-foundation facts, so a "
                        + fact.getClass().getSimpleName() + " cannot be written; adding a kind of fact is a schema change");
            }
            founded.add(settlementFounded);
        }
        return List.copyOf(founded);
    }
}
