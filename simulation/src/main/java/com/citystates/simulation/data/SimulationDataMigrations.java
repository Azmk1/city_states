package com.citystates.simulation.data;

import java.util.Map;
import java.util.Objects;

/**
 * Upgrades persisted simulation data from older schemas to {@link SimulationData#CURRENT_VERSION}.
 *
 * <p>Migrations only ever move forward, one version at a time, so a save from three versions
 * back is upgraded by running three small, individually testable steps instead of one step that
 * has to understand every historical layout.
 *
 * <p>Failures are loud and non-destructive. If a version cannot be upgraded (unknown older
 * schema, or data written by a newer build of the mod), {@link UnsupportedDataVersionException}
 * is thrown and the caller is expected to leave the file untouched rather than overwrite
 * somebody's save with a guess. The glue module implements that policy.
 *
 * <h2>How a step relates to the codec</h2>
 *
 * A field that is absent from an older schema is given its <i>historical</i> meaning while the
 * document is decoded — an absent settlement list meant no settlements, an absent dimension meant the
 * overworld, an absent history meant nothing had been recorded, an absent population or capacity
 * meant the settlement was never modelled demographically and takes the founding baseline, an
 * absent seed meant the world predates randomness and takes {@link SimulationData#DEFAULT_SEED},
 * and an absent people list meant the world predates logical people and takes an empty list — so by
 * the time a step runs, the payload already has the current shape. Steps therefore <b>stamp the
 * version and carry the data forward unchanged</b>. Two rules follow, and they are the whole policy:
 *
 * <ol>
 *   <li><b>Never invent data.</b> A step must not manufacture anything the old schema could not have
 *       contained. In particular, migrating a world that has settlements but no history must leave
 *       history empty, even though each settlement's founding time is known and a founding fact could
 *       be reconstructed from it. History means "this was recorded", not "this can be deduced". The
 *       one sanctioned default is a value whose absence has only one sensible reading: a * populationless or capacityless settlement takes the founding baseline, and a seedless world
 * takes the documented default seed. Each is a stated modelling decision rather than a fact
 * dug up from a file. In particular the seed is <b>not</b> derived from the tick, the world
 * name or a hash of the contents: any of those would be an invented fact, and deriving it
 * from the clock would reintroduce the wall-clock dependence the seed exists to prevent.
 * The same applies to buildings: a world with no {@code buildings} list predates logical
 * buildings and takes an empty list, so no building and no projection progress is ever
 * manufactured for a world that never had one. A building in a schema 9 world has no
 * construction progress recorded and takes it as finished, which is the only reading that
 * keeps such a world loadable — see {@code docs/adr/0012-logical-construction.md}. And a world
 * with no {@code households} list predates logical households and takes an empty list: nobody
 * is married into a household, made a member of one, or moved into a building by an upgrade,
 * because a household is something that was recorded and not something that can be deduced
 * from who lives in the same settlement — see {@code docs/adr/0014-households.md}. And a person
 * with no {@code birth_tick} has an <b>unknown</b> birth time, permanently: no world start, no
 * settlement founding and no person-creation tick is a valid stand-in for a birth that was never
 * recorded, so a pre-schema-13 person is not given one — see
 * {@code docs/adr/0016-temporal-identity.md}. The same refusal gives a pre-schema-21 person an
 * <b>unknown</b> biological classification: a name, a parent slot, a spouse link, a household, an
 * occupation, a settlement and a creation order are evidence of who somebody is and of nothing
 * about their body, so nothing is inferred and the field's absence is the honest reading — see
 * {@code docs/adr/0040-reproductive-identity.md}. And a world that predates the {@code person_born} fact
 * type gains no birth facts, even for people whose birth time is known: a known timestamp is not
 * evidence that the system recorded the birth, and history means "this was recorded" — see
 * {@code docs/adr/0017-birth-transaction.md}. Schema 15 adds semantic location; an older person's
 * existing settlement association is enough to say {@code AT_SETTLEMENT}, but neither a household
 * home nor a physical coordinate is inferred. And schema 16 adds occupation; an older person is
 * {@code UNASSIGNED}, because neither a household home nor a finished building is evidence that
 * anybody worked anywhere, so no workplace is invented for a single person. And schema 18 adds a
 * resource ledger per settlement; an older settlement holds nothing, because a stockpile is a count
 * somebody took, and no population, capacity, building, occupation or age is such a count — see
 * {@code docs/adr/0022-resource-ledger.md}.
 *   <li><b>Never discard data.</b> A step must not drop a field it did not create, even if it looks
 *       impossible for the old schema to have contained it.
 * </ol>
 *
 * <p>The alternative — version-aware decoding with one codec per schema — would let a step do
 * transformative work, at the cost of moving schema knowledge into the codec and multiplying the
 * decode paths that every future version has to keep working. See
 * {@code docs/adr/0005-dimension-aware-locations.md}, {@code docs/adr/0007-population.md},
 * {@code docs/adr/0009-subsistence-capacity.md} and
 * {@code docs/adr/0010-deterministic-randomness.md}.
 */
public final class SimulationDataMigrations {

    /** Transforms data at version {@code n} into version {@code n + 1}. */
    @FunctionalInterface
    public interface Step {
        SimulationData apply(SimulationData data);
    }

    /**
     * Registered steps, keyed by the version they upgrade <i>from</i>.
     *
     * <p>A step must always produce the literal version it is responsible for, never
     * {@link SimulationData#CURRENT_VERSION}: when a later version is added, the step below must
     * still turn v1 into v2, not into the new current version.
     *
     * <p>Assembled with {@link Map#ofEntries} rather than {@link Map#of}, because the chain has
     * outgrown the ten-pair limit and will keep growing: one entry per schema, one line each.
     */
    private static final Map<Integer, Step> STEPS = Map.ofEntries(
            Map.entry(1, data -> stampAs(2, data)),
            Map.entry(2, data -> stampAs(3, data)),
            Map.entry(3, data -> stampAs(4, data)),
            Map.entry(4, data -> stampAs(5, data)),
            Map.entry(5, data -> stampAs(6, data)),
            Map.entry(6, data -> stampAs(7, data)),
            Map.entry(7, data -> stampAs(8, data)),
            Map.entry(8, data -> stampAs(9, data)),
            Map.entry(9, data -> stampAs(10, data)),
            Map.entry(10, data -> stampAs(11, data)),
            Map.entry(11, data -> stampAs(12, data)),
            Map.entry(12, data -> stampAs(13, data)),
            Map.entry(13, data -> stampAs(14, data)),
            Map.entry(14, data -> stampAs(15, data)),
            Map.entry(15, data -> stampAs(16, data)),
            // A schema 16 person keeps the location they had. Nothing here decides that an employed,
            // housed person was at work: the document says what they were, not when, and the routine
            // will put them at work on the next work phase boundary if they are eligible for it.
            Map.entry(16, data -> stampAs(17, data)),
            // A schema 17 settlement held no resources, so a schema 18 one holds none. Nothing is
            // inferred from its population, its capacity, its buildings, its people's occupations or
            // its age: every one of those would be inventing a count nobody took. The document
            // decoder has already given the settlement the empty ledger, so there is nothing left
            // for this step to do but record that the file is now written in the current schema.
            Map.entry(17, data -> stampAs(18, data)),
            // A schema 18 household kept no record of any food allocation, so a schema 19 one keeps
            // none. This is a refusal to invent rather than a default: yesterday's demand and
            // yesterday's allocation are not derivable from the current ledger, from the settlement's
            // food, or from anything else a file can say, and a household that has never been short
            // has a streak of zero which is true rather than convenient. The decoder has already given
            // every household an absent observation, so there is nothing left for this step to do but
            // record that the file is now written in the current schema.
            Map.entry(18, data -> stampAs(19, data)),
            // A schema 19 household kept its last day and its streak, and nothing about how severe
            // the running shortage had been. Those totals are not derivable from what it did keep: a
            // file that recorded `lastDay 4/6` with a streak of 9 cannot tell you what the eight
            // days before it were, because a household's demand moves as people are born and die.
            // Multiplying the last day by the streak is the tempting repair and it is a fabrication —
            // a plausible number that no day ever recorded.
            //
            // So the step fabricates nothing, and the decoder leaves the episode pair absent. A
            // household with a zero streak then means "no shortage is happening", and a household
            // with a nonzero streak means "a shortage is happening and its depth is unknown" — the
            // streak is what tells those apart, so no extra flag is stored and no combination of
            // fields can mean two things at once. Both keep the last day and streak they had, which
            // are facts the file really did record. The totals become knowable again, exactly and
            // from its first day, once a full or zero-demand day ends the episode.
            Map.entry(19, data -> stampAs(20, data)),
            // A schema 20 person recorded no biology, so a schema 21 person's is unknown. This is a
            // refusal to invent rather than a default: a name, a parent slot, a spouse link, a
            // household, an occupation, a settlement and a creation order are all evidence of who
            // somebody is and of nothing about their body, and the model's own law is that an
            // unknowable fact stays unknown rather than becoming a plausible one. So the step
            // fabricates nothing, the decoder has already read every absent `sex` field as an
            // unknown, and a migrated world is a world of people whose biology the model does not
            // know — which is exactly the state every person created before this field existed was
            // already in. There is nothing left for the step to do but record that the file is now
            // written in the current schema. See `docs/adr/0040-reproductive-identity.md`.
            Map.entry(20, data -> stampAs(21, data)),
            // A schema 21 person's name was mandatory, so every one of them is known, and every one
            // of them stays exactly what it was. This is the one migration in the table that could
            // have done real work and deliberately does none: making the name optional opens the
            // possibility of a file in which somebody has no name, and the tempting thing to do with
            // that is to normalise the existing world — turn Aulus into "Aulus" plus a derived
            // label, or rewrite a name that looks technical into a known one. Both would be
            // fabrication in the one direction or the other, and both would rewrite a truth the file
            // actually recorded. So the step touches no person at all: it stamps the version, the
            // decoder reads every existing `name` field as a known name, and a schema 21 world
            // arrives at schema 22 with every name identical and nothing invented. The absence the
            // new schema can express is one only a caller can state in the first place. See
            // `docs/adr/0041-name-and-identity-label-semantics.md`.
            Map.entry(21, data -> stampAs(22, data)),
            // A schema 22 settlement's name was mandatory, so every one of them is known and stays
            // exactly what it was. This step is the schema 21 step's shape applied to the other
            // record that was made optional, and it does the same deliberate nothing: the tempting
            // move is to normalise existing worlds — give an unnamed settlement a plausible label, or
            // rewrite one whose name now looks technical — and both directions are fabrication. So
            // the decoder reads every existing `name` field as a known name, the step touches no
            // settlement, and a migrated world arrives with every name identical and nothing
            // invented. The absence the new schema can express is one only a caller can state. See
            // `docs/adr/0041-name-and-identity-label-semantics.md` and
            // `docs/adr/0048-fresh-world-bootstrap.md`.
            Map.entry(22, data -> stampAs(23, data)));

    private SimulationDataMigrations() {
    }

    /** Upgrades data to {@link SimulationData#CURRENT_VERSION}. */
    public static SimulationData migrate(SimulationData data) {
        return migrate(data, STEPS, SimulationData.CURRENT_VERSION);
    }

    /** Records that the document is now written in {@code version}, changing nothing else. */
    private static SimulationData stampAs(int version, SimulationData data) {
        return new SimulationData(
                version, data.tick(), data.seed(), data.settlements(), data.people(), data.buildings(),
                data.households(), data.history());
    }

    /**
     * Upgrade logic with the step table and target version injected. Exists so that the chain
     * itself can be tested with synthetic schemas, including the ordering and version-stamping
     * rules, without inventing real migrations.
     */
    public static SimulationData migrate(SimulationData data, Map<Integer, Step> steps, int targetVersion) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(steps, "steps");
        if (targetVersion < 1) {
            throw new IllegalArgumentException("targetVersion must be >= 1 but was " + targetVersion);
        }

        int version = data.dataVersion();
        if (version < 1) {
            throw new UnsupportedDataVersionException(version, targetVersion,
                    "the data is not versioned, or its version field is corrupt");
        }
        if (version > targetVersion) {
            throw new UnsupportedDataVersionException(version, targetVersion,
                    "the data was written by a newer build of the mod");
        }

        SimulationData current = data;
        while (version < targetVersion) {
            Step step = steps.get(version);
            if (step == null) {
                throw new UnsupportedDataVersionException(version, targetVersion,
                        "no migration step is registered for this version");
            }
            current = Objects.requireNonNull(step.apply(current), "migration step returned null");
            if (current.dataVersion() != version + 1) {
                throw new IllegalStateException("migration from v" + version + " must produce v"
                        + (version + 1) + " but produced v" + current.dataVersion());
            }
            version = current.dataVersion();
        }
        return current;
    }
}
