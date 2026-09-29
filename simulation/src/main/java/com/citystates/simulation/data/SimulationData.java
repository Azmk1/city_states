package com.citystates.simulation.data;

import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.person.EndedPair;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The persisted projection of simulation state.
 *
 * <p>This is not the live model. It is a deliberate, small, stable shape that the live model is
 * projected into on save and rebuilt from on load. Keeping the two apart means an internal
 * refactor does not automatically change what is on disk, and a save file from an older build
 * always has an obvious, testable upgrade path.
 *
 * <p><b>{@code dataVersion} is always the first field.</b> Anything that reads a save file reads
 * the version first and decides what to do with the rest of the payload, rather than guessing
 * from whichever fields happen to be present.
 *
 * <p>{@code dataVersion} is deliberately not validated as "must be current" or even "must be
 * positive" here: data read from disk can legitimately carry a version this build does not know.
 * Deciding whether a version is readable is {@link SimulationDataMigrations}' job, so that there
 * is exactly one place that answers that question.
 *
 * <p>To change the schema: bump {@link #CURRENT_VERSION}, register a migration step in
 * {@link SimulationDataMigrations}, and add a test. Never change what an existing version means.
 *
 * @param dataVersion the schema version this data was written in
 * @param tick the simulation clock at the time it was written
 * @param seed the world's random seed
 * @param settlements every settlement in the world
 * @param people every logical person in the world
 * @param buildings every logical building in the world, with any projection progress
 * @param households every logical household in the world, with its members and its home
 * @param history every recorded historical fact, oldest first
 * @param endedPairs every pair the model has seen end, in the order the ends were committed
 */
public record SimulationData(int dataVersion, long tick, long seed, List<Settlement> settlements,
        List<Person> people, List<Building> buildings, List<Household> households,
        List<HistoricalFact> history, List<EndedPair> endedPairs) {

    /**
     * The seed given to a world that has never had one: a brand new world, and every world
     * migrated from a schema older than 6.
     *
     * <p>A fixed constant on purpose. The legacy policy has to be deterministic and it has to be
     * the <i>same</i> for every upgraded world, because there is nothing in an old save to derive a
     * seed from — inventing one per world from its clock, its name or its contents would be exactly
     * the wall-clock and guesswork dependence the seed exists to forbid. So every pre-schema-6
     * world, and every new world, starts from one documented value.
     *
     * <p>Once written, a seed belongs to its world: it is persisted from then on and only changes
     * if somebody deliberately changes the save. This constant is the policy for what "no seed
     * yet" means, not a way to reset a running world.
     */
    public static final long DEFAULT_SEED = 0x4369747953746565L; // "CityStee"

    /**
     * The schema version this build writes.
     *
     * <ul>
     *   <li><b>1</b> — clock only.
     *   <li><b>2</b> — adds the settlement list.
     *   <li><b>3</b> — adds a dimension to settlement locations, and adds history.
     *   <li><b>4</b> — adds settlement population.
     *   <li><b>5</b> — adds settlement subsistence capacity.
     *   <li><b>6</b> — adds the world seed.
     *   <li><b>7</b> — adds logical people and their projection-fencing state.
     *   <li><b>8</b> — adds logical person life state and typed death history.
     *   <li><b>9</b> — adds logical buildings and their per-cell projection progress.
     *   <li><b>10</b> — adds logical construction progress to each building.
     *   <li><b>11</b> — adds logical households: membership and an optional home building.
     *   <li><b>12</b> — adds ordered parent ids and one canonical spouse link to each person.
     *   <li><b>13</b> — adds an optional known birth time to each person; absent means unknown.
     *   <li><b>14</b> — adds the {@code person_born} historical fact type.
     *   <li><b>15</b> — adds each person's semantic location, defaulting legacy people to their
     *       already-persisted settlement association.
     *   <li><b>16</b> — adds each person's occupation, defaulting legacy people to unassigned. No
     *       workplace is inferred for anybody, from a household home, a building or anything else.
     *   <li><b>17</b> — adds the {@code at_work} person location, for a person whose occupation
     *       names a workplace. Legacy people keep the location they had; none is put at work,
     *       because employment plus a home is not evidence that anybody was at work when the file
     *       was written.
     *   <li><b>18</b> — adds each settlement's resource ledger. A legacy settlement holds nothing,
     *       and nothing is inferred for it: not from its population, its subsistence capacity, its
     *       buildings, its people's occupations or its age. A stockpile is something that was
     *       counted, and a count nobody took cannot be reconstructed after the fact — see
     *       {@code docs/adr/0022-resource-ledger.md}.
     *   <li><b>21</b> — adds each person's coarse biological classification. A legacy person's is
     *       <b>unknown</b>, permanently: a name, a parent slot, a spouse link, a household, an
     *       occupation, a settlement and a creation order are all evidence of who somebody is and of
     *       nothing about their body, so no value is inferred for anybody and the field's absence is
     *       the honest reading — see {@code docs/adr/0040-reproductive-identity.md}.
     *   <li><b>22</b> — makes each person's name <b>optional</b>, where its absence means the model
     *       does not know what that person is called. A legacy name was mandatory, so every legacy
     *       name stays <b>known and exactly as written</b>: this step never invents an absent one and
     *       never rewrites a present one into anything else. Identity is unaffected — a name was
     *       never how the model referred to a person, and {@code PersonId} still is — see
     *       {@code docs/adr/0041-name-and-identity-label-semantics.md}.
     *   <li><b>23</b> — makes each settlement's name <b>optional</b>, for the same reason and in the
     *       same shape schema 22 made a person's: its absence means the model has no name for that
     *       place. A legacy name was mandatory, so every legacy name stays <b>known and exactly as
     *       written</b> and this step invents nothing. `SettlementId` was and remains the whole of
     *       settlement identity — see {@code docs/adr/0004-settlements.md} — and a world that begins
     *       without a name for the place it begins in can now say so instead of manufacturing a
     *       label; see {@code docs/adr/0048-fresh-world-bootstrap.md}.
     *   <li><b>24</b> — adds the list of <b>pairs that have ended</b>. A canonical spouse link now
     *       means a pair whose two members are both alive, so a link with a dead endpoint is not
     *       current state: it is archived as one {@link EndedPair} and cleared, which is what makes a
     *       survivor available to the pairing rule again. The end tick is <b>absent</b> for every
     *       migrated pair, because a person's death tick lives in the {@code PersonDied} fact rather
     *       than on the person, and this model does not replay history to reconstruct canonical
     *       relationship state — see {@code docs/adr/0054-relationship-lifecycle.md}.
     * </ul>
     */
    public static final int CURRENT_VERSION = 24;

    public SimulationData {
        if (tick < 0L) {
            throw new IllegalArgumentException("tick must not be negative but was " + tick);
        }
        Objects.requireNonNull(settlements, "settlements");
        Objects.requireNonNull(people, "people");
        Objects.requireNonNull(buildings, "buildings");
        Objects.requireNonNull(households, "households");
        Objects.requireNonNull(history, "history");
        Objects.requireNonNull(endedPairs, "endedPairs");
        // Defensive copies: reject null elements and make the data immune to later mutation of the
        // caller's lists, which matters because save data is handed to the game's own writer.
        settlements = List.copyOf(settlements);
        people = List.copyOf(people);
        buildings = List.copyOf(buildings);
        households = List.copyOf(households);
        history = List.copyOf(history);
        endedPairs = List.copyOf(endedPairs);

        Set<SettlementId> settlementIds = new HashSet<>();
        for (Settlement settlement : settlements) {
            settlementIds.add(settlement.id());
        }
        Map<PersonId, SettlementId> personOwners = new HashMap<>();
        Map<PersonId, Person> peopleById = new HashMap<>();
        for (Person person : people) {
            if (!settlementIds.contains(person.settlementId())) {
                throw new IllegalArgumentException("person " + person.id().value()
                        + " references missing settlement " + person.settlementId().value());
            }
            SettlementId previousOwner = personOwners.putIfAbsent(person.id(), person.settlementId());
            if (previousOwner != null) {
                throw new IllegalArgumentException("duplicate person id: " + person.id().value());
            }
            // A known birth can be checked against the one thing this document knows about time:
            // the clock it was written at. A birth after that tick is a contradiction, and the
            // file is refused rather than repaired. An unknown birth is not a defect.
            person.birthAt().ifPresent(birth -> {
                if (birth.tick() > tick) {
                    throw new IllegalArgumentException("person " + person.id().value()
                            + " has a known birth at tick " + birth.tick()
                            + " which is after the document's tick " + tick);
                }
            });
            peopleById.put(person.id(), person);
        }
        Persons.validateKinship(peopleById, people);
        Map<BuildingId, SettlementId> buildingOwners = new HashMap<>();
        for (Building building : buildings) {
            if (!settlementIds.contains(building.settlementId())) {
                throw new IllegalArgumentException("building " + building.id().value()
                        + " references missing settlement " + building.settlementId().value());
            }
            // Duplicate identity would silently shadow in any index built on load, so it is
            // rejected here as well as in Buildings.restore: this is the shape handed to the game's
            // writer, and it is the last point at which a corrupt list can be caught.
            if (buildingOwners.putIfAbsent(building.id(), building.settlementId()) != null) {
                throw new IllegalArgumentException("duplicate building id: " + building.id().value());
            }
        }
        Map<PersonId, HouseholdId> memberOf = checkHouseholds(
                households, settlementIds, personOwners, buildingOwners);
        Map<HouseholdId, Household> householdsById = new HashMap<>();
        for (Household household : households) {
            householdsById.put(household.id(), household);
        }
        checkPersonLocations(people, personOwners, householdsById, memberOf, buildingOwners);
        checkOccupations(people, personOwners, buildingOwners);
        checkHistory(history, peopleById);
        checkRelationships(dataVersion, peopleById, endedPairs, tick);
    }

    /**
     * Rejects relationship state that cannot describe one consistent world.
     *
     * <p><b>Three families of rule live here.</b> The first is the store's own identity rule: an
     * ended pair names two people this document holds, and it names them <b>once</b>, because under
     * this version the same two people cannot pair again — one of them is dead — so a second record
     * for one pair is a document the model cannot have produced. The second is the boundary between
     * the two states of one concept: <b>a pair is either current or ended and never both.</b> A file
     * where the surviving link is still in place beside its own ended record would be a world that
     * cannot answer "is A paired to B" — the exact overload schema 24 exists to remove — so it is
     * refused rather than resolved in either direction.
     *
     * <p><b>The third is what "current" now means, and it is the rule that makes the split a fact
     * rather than a convention.</b> A current link is a pair whose two members are <b>both alive</b>,
     * so a schema-24 document holding a link to a dead person is refused. Without this the overload
     * could grow back: a death path that forgot to end a pair, or a writer that put a link back,
     * would still load, and the pairing rule would again refuse a survivor for a partner who is in
     * the ground. It is checked only at schema 24 and above on purpose — at 23 and below the same
     * field meant the wider thing this schema is replacing, so a legacy file is read with the old
     * meaning and then migrated, and holding it to the new rule while it is still in the old
     * vocabulary would refuse the very files the migration exists to carry forward.
     *
     * <p>An end that is dated is also checked against the one thing this document knows about time:
     * the clock it was written at. An end after that tick is a contradiction and the file is refused;
     * an <b>undated</b> end is not a defect, it is a migrated one, and the model says so by omitting
     * the field rather than by inventing a tick.
     */
    private static void checkRelationships(int dataVersion, Map<PersonId, Person> peopleById,
            List<EndedPair> endedPairs, long tick) {
        if (dataVersion >= 24) {
            for (Person person : peopleById.values()) {
                person.canonicalSpouse().map(peopleById::get).ifPresent(partner -> {
                    if (!person.alive() || !partner.alive()) {
                        throw new IllegalArgumentException("person " + person.id().value()
                                + " is written as currently paired to " + partner.id().value()
                                + ", and a current pair is a pair whose members are both alive: this"
                                + " document should have archived that pair as ended");
                    }
                });
            }
        }
        Set<PairKey> seen = new HashSet<>();
        for (EndedPair ended : endedPairs) {
            Person first = peopleById.get(ended.first());
            Person second = peopleById.get(ended.second());
            if (first == null || second == null) {
                throw new IllegalArgumentException("an ended pair names missing person "
                        + (first == null ? ended.first().value() : ended.second().value()));
            }
            if (!seen.add(new PairKey(ended.first().value(), ended.second().value()))) {
                throw new IllegalArgumentException("pair " + ended.first().value() + ":"
                        + ended.second().value() + " is recorded as ended more than once");
            }
            if (first.canonicalSpouse().filter(ended.second()::equals).isPresent()
                    || second.canonicalSpouse().filter(ended.first()::equals).isPresent()) {
                throw new IllegalArgumentException("pair " + ended.first().value() + ":"
                        + ended.second().value() + " is recorded as both current and ended");
            }
            ended.endedAt().ifPresent(at -> {
                if (at.tick() > tick) {
                    throw new IllegalArgumentException("an ended pair records an end at tick " + at.tick()
                            + " which is after the document's tick " + tick);
                }
            });
        }
    }

    /** The canonical endpoint pair, which is the whole of an ended record's identity. */
    private record PairKey(long first, long second) {
    }

    /**
     * Rejects semantic locations whose references are not justified by the same document.
     *
     * <p>The location owns no duplicate settlement or building id: {@code AT_SETTLEMENT} uses the
     * person's settlement field, and {@code AT_HOME} names a household whose one home building is
     * then resolved against the building list. Membership and settlement compatibility are checked
     * here along with the household's own constraints, so no loaded file can make a person claim a
     * home they do not belong to or that belongs to another settlement.
     */
    private static void checkPersonLocations(List<Person> people,
            Map<PersonId, SettlementId> personOwners, Map<HouseholdId, Household> householdsById,
            Map<PersonId, HouseholdId> memberOf, Map<BuildingId, SettlementId> buildingOwners) {
        for (Person person : people) {
            if (person.location() instanceof PersonLocation.AtSettlement) {
                continue;
            }
            if (person.location() instanceof PersonLocation.AtHome atHome) {
                Household household = householdsById.get(atHome.householdId());
                if (household == null) {
                    throw new IllegalArgumentException("person " + person.id().value()
                            + " references missing location household " + atHome.householdId().value());
                }
                if (!household.id().equals(memberOf.get(person.id()))) {
                    throw new IllegalArgumentException("person " + person.id().value()
                            + " is at the home of household " + household.id().value()
                            + " but is not a member");
                }
                if (!personOwners.get(person.id()).equals(household.settlementId())) {
                    throw new IllegalArgumentException("person " + person.id().value()
                            + " and location household " + household.id().value()
                            + " belong to different settlements");
                }
                BuildingId home = household.home().orElseThrow(() ->
                        new IllegalArgumentException("person " + person.id().value()
                                + " claims AT_HOME for household " + household.id().value()
                                + " without a home"));
                SettlementId homeSettlement = buildingOwners.get(home);
                if (homeSettlement == null || !homeSettlement.equals(personOwners.get(person.id()))) {
                    throw new IllegalArgumentException("person " + person.id().value()
                            + " has a home location whose building is missing or in another settlement");
                }
                continue;
            }
            if (person.location() instanceof PersonLocation.AtWork) {
                // AT_WORK stores no reference of its own; it resolves through the workplace on the
                // occupation, so an AT_WORK person without one names nothing at all. The existence
                // and settlement of that workplace are already checked by checkOccupations.
                if (person.occupation().workplace().isEmpty()) {
                    throw new IllegalArgumentException("person " + person.id().value()
                            + " is at work without an occupation that names a workplace");
                }
                continue;
            }
            throw new IllegalArgumentException("person " + person.id().value()
                    + " has unknown semantic location " + person.location());
        }
    }

    /**
     * Rejects an occupation whose workplace is not justified by the same document.
     *
     * <p>A workplace must be a building this world holds and must belong to the worker's own
     * settlement, so no loaded file can make somebody work in another settlement or in a building
     * that does not exist. Whether the building's <i>type</i> may be worked in is deliberately not
     * re-litigated here, for the same reason a household's home type is not: a save file is not the
     * place to re-argue a question a later build may answer differently, and a world written by
     * this build can only contain combinations this build would have produced. An unassigned person
     * needs no check at all, because {@code Occupation} cannot hold a workplace without a kind that
     * allows one.
     */
    private static void checkOccupations(List<Person> people,
            Map<PersonId, SettlementId> personOwners, Map<BuildingId, SettlementId> buildingOwners) {
        for (Person person : people) {
            BuildingId workplace = person.occupation().workplace().orElse(null);
            if (workplace == null) {
                continue;
            }
            SettlementId workplaceSettlement = buildingOwners.get(workplace);
            if (workplaceSettlement == null) {
                throw new IllegalArgumentException("person " + person.id().value()
                        + " works at missing building " + workplace.value());
            }
            if (!workplaceSettlement.equals(personOwners.get(person.id()))) {
                throw new IllegalArgumentException("person " + person.id().value() + " works at building "
                        + workplace.value() + " in another settlement");
            }
        }
    }

    /**
     * Rejects history that cannot describe the world it is stored with.
     *
     * <p>A person is never deleted, so a fact about somebody who is not in the people list is a
     * document that lost a person rather than a world where an identity ceased to exist; the load
     * path refuses it instead of leaving history pointing at nobody. A birth fact is held to two more
     * rules. Its birth time is stored twice — once on the person and once as the fact's own time — and
     * a file where they disagree is not a file we understand, the same way a founding fact whose time
     * disagrees with its settlement is refused. And a person is born once: two birth facts for one
     * identity is a document the model cannot have produced, because the only thing that writes one is
     * the birth operation, which creates the identity it describes.
     *
     * <p>The "birth after the document's tick" contradiction needs no check here: a birth fact must
     * carry a person born at its own time, and a person born after the tick the document was written
     * at is already refused where people are validated.
     */
    private static void checkHistory(List<HistoricalFact> history, Map<PersonId, Person> peopleById) {
        Set<PersonId> born = new HashSet<>();
        for (HistoricalFact fact : history) {
            switch (fact) {
                case PersonBorn birth -> {
                    PersonId id = birth.newborn().id();
                    Person person = peopleById.get(id);
                    if (person == null) {
                        throw new IllegalArgumentException(
                                "history records a birth for missing person " + id.value());
                    }
                    if (!person.birthAt().map(bornAt -> bornAt.tick() == birth.at().tick()).orElse(false)) {
                        throw new IllegalArgumentException("person " + id.value() + " was born at "
                                + person.birthAt().map(bornAt -> "tick " + bornAt.tick())
                                        .orElse("an unknown time")
                                + " but history records the birth at tick " + birth.at().tick());
                    }
                    if (!born.add(id)) {
                        throw new IllegalArgumentException(
                                "person " + id.value() + " has more than one birth fact");
                    }
                }
                case PersonDied death -> {
                    if (!peopleById.containsKey(death.person().id())) {
                        throw new IllegalArgumentException(
                                "history records a death for missing person "
                                        + death.person().id().value());
                    }
                }
                case SettlementFounded ignored -> {
                    // A founding fact carries its own settlement rather than a person reference.
                }
            }
        }
    }

    /**
     * Rejects a household list that cannot describe one consistent world.
     *
     * <p>These are the checks that need every list at once — that a household's settlement exists,
     * that each of its members exists and belongs to that same settlement, that its home exists and
     * belongs to that settlement too, and that no person and no building is claimed twice. They are
     * made here as well as in {@link com.citystates.simulation.household.Households#restore} because
     * this is the shape handed to the game's writer: it is the last point at which a corrupt list
     * can be caught before it reaches disk.
     *
     * <p>Deliberately <b>not</b> checked here: whether the home building's kind may serve as a home.
     * That is a rule about what a household may be assigned, enforced by the domain operation that
     * assigns it, and a save file is not the place to re-litigate it — a world that holds such a
     * home must keep loading even if a later build answers the question differently.
     */
    private static Map<PersonId, HouseholdId> checkHouseholds(List<Household> households,
            Set<SettlementId> settlementIds, Map<PersonId, SettlementId> personOwners,
            Map<BuildingId, SettlementId> buildingOwners) {
        Set<HouseholdId> householdIds = new HashSet<>();
        Map<PersonId, HouseholdId> memberOf = new HashMap<>();
        Map<BuildingId, HouseholdId> homeOf = new HashMap<>();
        for (Household household : households) {
            if (!settlementIds.contains(household.settlementId())) {
                throw new IllegalArgumentException("household " + household.id().value()
                        + " references missing settlement " + household.settlementId().value());
            }
            if (!householdIds.add(household.id())) {
                throw new IllegalArgumentException("duplicate household id: " + household.id().value());
            }
            for (PersonId member : household.members()) {
                SettlementId settlement = personOwners.get(member);
                if (settlement == null) {
                    throw new IllegalArgumentException("household " + household.id().value()
                            + " references missing person " + member.value());
                }
                if (!settlement.equals(household.settlementId())) {
                    throw new IllegalArgumentException("household " + household.id().value()
                            + " belongs to settlement " + household.settlementId().value()
                            + " but member " + member.value() + " belongs to settlement "
                            + settlement.value());
                }
                HouseholdId already = memberOf.putIfAbsent(member, household.id());
                if (already != null) {
                    throw new IllegalArgumentException("person " + member.value()
                            + " is a member of household " + already.value() + " and of household "
                            + household.id().value());
                }
            }
            if (household.home().isEmpty()) {
                continue;
            }
            BuildingId home = household.home().orElseThrow();
            SettlementId settlement = buildingOwners.get(home);
            if (settlement == null) {
                throw new IllegalArgumentException("household " + household.id().value()
                        + " references missing building " + home.value());
            }
            if (!settlement.equals(household.settlementId())) {
                throw new IllegalArgumentException("household " + household.id().value()
                        + " belongs to settlement " + household.settlementId().value()
                        + " but its home " + home.value() + " belongs to settlement "
                        + settlement.value());
            }
            HouseholdId resident = homeOf.putIfAbsent(home, household.id());
            if (resident != null) {
                throw new IllegalArgumentException("building " + home.value()
                        + " is the home of household " + resident.value() + " and of household "
                        + household.id().value());
            }
        }
        return memberOf;
    }

    /**
     * Compatibility constructor for data written before a pair could end; it holds no ended pairs.
     *
     * <p>That is a real shape rather than a hypothetical one: every schema at or before 23 recorded
     * no end, and a document decoded from one has nothing to put here. A world with no ended pair is a
     * complete, normal world — a young one, or one whose pairs none of which have ended.
     */
    public SimulationData(int dataVersion, long tick, long seed, List<Settlement> settlements,
            List<Person> people, List<Building> buildings, List<Household> households,
            List<HistoricalFact> history) {
        this(dataVersion, tick, seed, settlements, people, buildings, households, history, List.of());
    }

    /** Compatibility constructor for pre-household data; it creates no households. */
    public SimulationData(int dataVersion, long tick, long seed, List<Settlement> settlements,
            List<Person> people, List<Building> buildings, List<HistoricalFact> history) {
        this(dataVersion, tick, seed, settlements, people, buildings, List.of(), history, List.of());
    }

    /** Compatibility constructor for pre-building data; it creates no buildings or households. */
    public SimulationData(int dataVersion, long tick, long seed, List<Settlement> settlements,
            List<Person> people, List<HistoricalFact> history) {
        this(dataVersion, tick, seed, settlements, people, List.of(), List.of(), history, List.of());
    }

    /** Compatibility constructor for pre-person simulation fixtures; it creates no people. */
    public SimulationData(int dataVersion, long tick, long seed, List<Settlement> settlements,
            List<HistoricalFact> history) {
        this(dataVersion, tick, seed, settlements, List.of(), List.of(), List.of(), history, List.of());
    }

    /**
     * Data for a world that has never been simulated.
     *
     * <p><b>Tick zero, deliberately, and not the world epoch.</b> This document means "nothing has
     * been recorded for this world yet", which is a different statement from "a world has begun here"
     * — the epoch is established by the bootstrap that starts one
     * ({@code docs/adr/0048-fresh-world-bootstrap.md}). Keeping the two apart matters most on the path
     * that is <i>not</i> a new world: {@code ServerSimulation} falls back to this value when a file
     * cannot be read, and a fallback that jumped the clock to the epoch would be a read-only session
     * reporting a world age nobody recorded.
     */
    public static SimulationData fresh() {
        return new SimulationData(CURRENT_VERSION, 0L, DEFAULT_SEED, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of());
    }

    /** The same data at a different tick, preserving the schema version, seed and everything else. */
    public SimulationData withTick(long newTick) {
        return new SimulationData(dataVersion, newTick, seed, settlements, people, buildings, households,
                history, endedPairs);
    }

    /** Whether this data is already written in the schema this build produces. */
    public boolean isCurrent() {
        return dataVersion == CURRENT_VERSION;
    }
}
