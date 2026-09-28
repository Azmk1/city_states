package com.citystates.neoforge;

import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/**
 * The one physical person projection used by explicit and player-interest lifecycles.
 *
 * <p>A logical {@link Person} is stored in NeoForge's entity persistent-data compound with its
 * {@link PersonId} and current projection epoch. The entity UUID remains a Minecraft projection
 * detail and is never written into the logical person. There is no general observation or writeback
 * path: the one physical-to-logical operation is a projection's death event, which calls a typed,
 * epoch-fenced simulation operation with its own {@link PersonId} and epoch.
 *
 * <p>The small per-server map remembers loaded projection entities so repeated materialize calls
 * can be idempotent and dematerialize can remove the current entity immediately. The automatic
 * ownership set is adapter-only state used by the V1 interest poll; it is deliberately not written
 * to the logical person or persisted. If an entity unloads, the UUID lookup misses without loading
 * its chunk, and the existing epoch fence remains authoritative.
 */
@EventBusSubscriber(modid = CityStatesMod.MOD_ID)
final class PersonProjector {

    static final String PERSON_ID_KEY = "citystates_person_id";
    static final String PROJECTION_EPOCH_KEY = "citystates_projection_epoch";

    private final Map<PersonId, UUID> loadedProjectionByPerson = new HashMap<>();
    // Membership is tested but never enumerated, so hash iteration cannot affect an outcome.
    private final Set<PersonId> automaticProjectionIds = new HashSet<>();

    MaterializationResult materialize(ServerSimulation active, ServerLevel level, BlockPos position, PersonId id) {
        return materialize(active, level, position, id, false);
    }

    /** The same V0 lifecycle, with adapter-only ownership for the interest poller. */
    MaterializationResult materializeAutomatic(
            ServerSimulation active, ServerLevel level, BlockPos position, PersonId id) {
        return materialize(active, level, position, id, true);
    }

    private MaterializationResult materialize(
            ServerSimulation active, ServerLevel level, BlockPos position, PersonId id, boolean automatic) {
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(id, "id");
        if (!automatic) {
            releaseAutomatic(id);
        }

        Person existingPerson = requirePerson(active, id);
        Entity existing = findLoaded(level.getServer(), id);
        if (existing != null && isCurrent(existing, existingPerson)) {
            if (automatic) {
                acquireAutomatic(existingPerson.id());
            }
            return new MaterializationResult(existingPerson, existing, false);
        }
        if (existing != null) {
            forgetIfOwned(existing);
            existing.discard();
        }

        Person person = active.simulation().materializePerson(id);
        PersonProjectionEntity npc = CityStatesMod.PERSON_PROJECTION.get().create(level, EntitySpawnReason.COMMAND);
        if (npc == null) {
            active.simulation().dematerializePerson(id);
            active.requestSave();
            throw new IllegalStateException("Minecraft could not create a villager projection");
        }

        npc.snapTo(position, 0.0F, 0.0F);
        if (!level.noCollision(npc, npc.getBoundingBox())) {
            npc.discard();
            active.simulation().dematerializePerson(id);
            active.requestSave();
            throw new IllegalStateException("Minecraft position " + position.toShortString()
                    + " is obstructed; person " + id.value() + " remains at the same semantic location");
        }
        npc.setNoAi(true);
        npc.setNoGravity(true);
        npc.setSilent(true);
        npc.setInvulnerable(true);
        npc.setPersistenceRequired();
        npc.setCustomName(Component.literal(projectionLabel(person)));
        npc.setCustomNameVisible(true);
        new PersonProjectionMetadata(person.id(), person.projectionEpoch()).writeTo(npc.getPersistentData());

        if (!level.addFreshEntity(npc)) {
            active.simulation().dematerializePerson(id);
            active.requestSave();
            throw new IllegalStateException("Minecraft refused the person projection at " + position.toShortString());
        }
        loadedProjectionByPerson.put(person.id(), npc.getUUID());
        if (automatic) {
            acquireAutomatic(person.id());
        }
        active.requestSave();
        return new MaterializationResult(person, npc, true);
    }

    /** True only for a projection currently owned by the automatic interest policy. */
    boolean isAutomaticProjection(PersonId id) {
        return automaticProjectionIds.contains(Objects.requireNonNull(id, "id"));
    }

    /**
     * The label an entity shows above a projected person.
     *
     * <p><b>What this is not.</b> It is not canonical state, it is not the person's name, and it is
     * never read back: the only thing that links an entity to a person is
     * {@link PersonProjectionMetadata}, which holds an id and a projection epoch and nothing else.
     * Nothing in this class, in {@code PersonProjectionMetadata} or anywhere else reads an entity's
     * custom name, so a name on an entity cannot become logical truth — the projection stays the
     * one-way reconciliation it has always been.
     *
     * <p>When the person has a name it is shown, unchanged. When they do not, the entity is labelled
     * with a reference <b>derived from their {@link PersonId}</b>, because a villager standing in a
     * field with nothing above it is indistinguishable from every other unlabelled villager and an
     * operator materialising people to look at them needs to tell them apart. The derived form is a
     * rendering decision made in the adapter, at materialisation time, and it is deliberately not
     * mirrored back into the person, the history, the save file or any command
     * ({@code docs/adr/0041-name-and-identity-label-semantics.md}).
     */
    static String projectionLabel(Person person) {
        return person.name().orElseGet(() -> "Person #" + person.id().value());
    }

    void acquireAutomatic(PersonId id) {
        automaticProjectionIds.add(Objects.requireNonNull(id, "id"));
    }

    void releaseAutomatic(PersonId id) {
        automaticProjectionIds.remove(Objects.requireNonNull(id, "id"));
    }

    DematerializationResult dematerialize(ServerSimulation active, MinecraftServer server, PersonId id) {
        releaseAutomatic(id);
        return dematerializeOwned(active, server, id);
    }

    /** Dematerializes only when this adapter still owns the projection automatically. */
    DematerializationResult dematerializeAutomatic(
            ServerSimulation active, MinecraftServer server, PersonId id) {
        if (!isAutomaticProjection(id)) {
            return new DematerializationResult(requirePerson(active, id), false);
        }
        return dematerializeOwned(active, server, id);
    }

    private DematerializationResult dematerializeOwned(
            ServerSimulation active, MinecraftServer server, PersonId id) {
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(id, "id");
        Person person = active.simulation().dematerializePerson(id);
        Entity loaded = findLoaded(server, id);
        boolean removed = loaded != null;
        if (loaded != null) {
            forgetIfOwned(loaded);
            loaded.discard();
        } else {
            loadedProjectionByPerson.remove(id);
        }
        releaseAutomatic(id);
        active.requestSave();
        return new DematerializationResult(person, removed);
    }

    /** The currently loaded projection entity for an operator readout, if there is one. */
    Optional<Entity> loadedProjection(MinecraftServer server, PersonId id) {
        return Optional.ofNullable(findLoaded(server, id));
    }

    /**
     * The narrow physical-to-logical death boundary. Only an actual death event for the current
     * projection generation is eligible; ordinary discard, chunk unload and entity removal never
     * call a simulation operation.
     */
    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof PersonProjectionEntity entity)
                || !(entity.level() instanceof ServerLevel level)) {
            return;
        }
        Optional<PersonProjectionMetadata> metadata = PersonProjectionMetadata.from(entity.getPersistentData());
        if (metadata.isEmpty()) {
            return;
        }
        ServerSimulation active = ServerSimulation.of(level.getServer());
        if (active == null) {
            return;
        }
        active.personProjector().recordProjectionDeath(active, entity, metadata.orElseThrow());
    }

    private void recordProjectionDeath(
            ServerSimulation active, Entity entity, PersonProjectionMetadata metadata) {
        UUID remembered = loadedProjectionByPerson.get(metadata.personId());
        if (remembered != null && !remembered.equals(entity.getUUID())) {
            // A duplicate carrying the same logical metadata cannot steal a death from the entity
            // currently remembered for that person.
            return;
        }
        if (!active.simulation().recordPersonDeath(metadata.personId(), metadata.projectionEpoch())) {
            // Stale epochs, inactive projections and duplicate death notifications are no-ops.
            return;
        }
        forgetIfOwned(entity);
        releaseAutomatic(metadata.personId());
        active.requestSave();
    }

    @SubscribeEvent
    public static void afterEntityTick(EntityTickEvent.Post event) {
        Entity entity = event.getEntity();
        if (!(entity instanceof PersonProjectionEntity) || !(entity.level() instanceof ServerLevel level)) {
            return;
        }
        Optional<PersonProjectionMetadata> metadata = PersonProjectionMetadata.from(entity.getPersistentData());
        if (metadata.isEmpty()) {
            // A custom projection without valid identity is not an unowned ordinary villager;
            // discard it rather than leaving an unidentifiable physical duplicate alive.
            entity.discard();
            return;
        }

        ServerSimulation active = ServerSimulation.of(level.getServer());
        if (active == null) {
            entity.discard();
            return;
        }
        active.personProjector().reconcileLoaded(active, level.getServer(), entity, metadata.orElseThrow());
    }

    private void reconcileLoaded(
            ServerSimulation active, MinecraftServer server, Entity entity, PersonProjectionMetadata metadata) {
        Optional<Person> person = active.simulation().persons().find(metadata.personId());
        if (person.isEmpty()) {
            releaseAutomatic(metadata.personId());
            forgetIfOwned(entity);
            entity.discard();
            return;
        }
        if (!person.orElseThrow().acceptsProjection(metadata.projectionEpoch())) {
            if (!person.orElseThrow().projectionActive()) {
                releaseAutomatic(metadata.personId());
            }
            forgetIfOwned(entity);
            entity.discard();
            return;
        }

        UUID remembered = loadedProjectionByPerson.get(metadata.personId());
        if (remembered != null && !remembered.equals(entity.getUUID())) {
            Entity other = findLoaded(server, metadata.personId());
            if (other != null && other != entity && other.isAlive()) {
                entity.discard();
                return;
            }
        }
        loadedProjectionByPerson.put(metadata.personId(), entity.getUUID());
    }

    private boolean isCurrent(Entity entity, Person person) {
        return PersonProjectionMetadata.from(entity.getPersistentData())
                .map(metadata -> metadata.personId().equals(person.id())
                        && person.acceptsProjection(metadata.projectionEpoch()))
                .orElse(false);
    }

    private Entity findLoaded(MinecraftServer server, PersonId id) {
        if (server == null) {
            return null;
        }
        UUID uuid = loadedProjectionByPerson.get(id);
        if (uuid == null) {
            return null;
        }
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(uuid);
            if (entity != null) {
                return entity;
            }
        }
        loadedProjectionByPerson.remove(id);
        return null;
    }

    private void forgetIfOwned(Entity entity) {
        Optional<PersonProjectionMetadata> metadata = PersonProjectionMetadata.from(entity.getPersistentData());
        if (metadata.isPresent()) {
            loadedProjectionByPerson.remove(metadata.orElseThrow().personId(), entity.getUUID());
        }
    }

    private static Person requirePerson(ServerSimulation active, PersonId id) {
        return active.simulation().persons().find(id)
                .orElseThrow(() -> new IllegalArgumentException("no person with id " + id.value()));
    }

    record MaterializationResult(Person person, Entity entity, boolean created) {
    }

    record DematerializationResult(Person person, boolean removedLoadedEntity) {
    }
}

/** The complete logical identity and fencing token carried by a physical person projection. */
record PersonProjectionMetadata(PersonId personId, long projectionEpoch) {

    PersonProjectionMetadata {
        if (personId == null) {
            throw new NullPointerException("personId");
        }
        if (projectionEpoch < 1L) {
            throw new IllegalArgumentException("projection epoch must be positive");
        }
    }

    void writeTo(CompoundTag tag) {
        tag.putLong(PersonProjector.PERSON_ID_KEY, personId.value());
        tag.putLong(PersonProjector.PROJECTION_EPOCH_KEY, projectionEpoch);
    }

    static Optional<PersonProjectionMetadata> from(CompoundTag tag) {
        if (!tag.contains(PersonProjector.PERSON_ID_KEY) || !tag.contains(PersonProjector.PROJECTION_EPOCH_KEY)) {
            return Optional.empty();
        }
        long personId = tag.getLong(PersonProjector.PERSON_ID_KEY).orElse(0L);
        long epoch = tag.getLong(PersonProjector.PROJECTION_EPOCH_KEY).orElse(0L);
        if (personId < 1L || epoch < 1L) {
            return Optional.empty();
        }
        return Optional.of(new PersonProjectionMetadata(PersonId.of(personId), epoch));
    }
}
