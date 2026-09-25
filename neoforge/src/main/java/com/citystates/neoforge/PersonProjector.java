package com.citystates.neoforge;

import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/**
 * The one physical person projection used by the V0 lifecycle proof.
 *
 * <p>A logical {@link Person} is stored in NeoForge's entity persistent-data compound with its
 * {@link PersonId} and current projection epoch. The entity UUID remains a Minecraft projection
 * detail and is never written into the logical person. There is no observation or writeback path:
 * metadata is only compared with the model, and a stale entity is discarded.
 *
 * <p>The small per-server map remembers loaded projection entities so repeated materialize calls
 * can be idempotent and dematerialize can remove the current entity immediately. It is not an
 * ownership ledger: if an entity unloads, the UUID lookup misses without loading its chunk, and
 * the explicit materialize command fences any old physical generation by advancing the epoch.
 */
@EventBusSubscriber(modid = CityStatesMod.MOD_ID)
final class PersonProjector {

    static final String PERSON_ID_KEY = "citystates_person_id";
    static final String PROJECTION_EPOCH_KEY = "citystates_projection_epoch";

    private final Map<PersonId, UUID> loadedProjectionByPerson = new HashMap<>();

    MaterializationResult materialize(ServerSimulation active, ServerLevel level, BlockPos position, PersonId id) {
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(id, "id");

        Person existingPerson = requirePerson(active, id);
        Entity existing = findLoaded(level.getServer(), id);
        if (existing != null && isCurrent(existing, existingPerson)) {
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
            active.save();
            throw new IllegalStateException("Minecraft could not create a villager projection");
        }

        npc.snapTo(position, 0.0F, 0.0F);
        npc.setNoAi(true);
        npc.setNoGravity(true);
        npc.setSilent(true);
        npc.setInvulnerable(true);
        npc.setPersistenceRequired();
        npc.setCustomName(Component.literal(person.name()));
        npc.setCustomNameVisible(true);
        new PersonProjectionMetadata(person.id(), person.projectionEpoch()).writeTo(npc.getPersistentData());

        if (!level.addFreshEntity(npc)) {
            active.simulation().dematerializePerson(id);
            active.save();
            throw new IllegalStateException("Minecraft refused the person projection at " + position.toShortString());
        }
        loadedProjectionByPerson.put(person.id(), npc.getUUID());
        active.save();
        return new MaterializationResult(person, npc, true);
    }

    DematerializationResult dematerialize(ServerSimulation active, MinecraftServer server, PersonId id) {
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
        active.save();
        return new DematerializationResult(person, removed);
    }

    /** The currently loaded projection entity for an operator readout, if there is one. */
    Optional<Entity> loadedProjection(MinecraftServer server, PersonId id) {
        return Optional.ofNullable(findLoaded(server, id));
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
        if (person.isEmpty() || !person.orElseThrow().acceptsProjection(metadata.projectionEpoch())) {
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
