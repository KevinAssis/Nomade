package dev.nomade;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.function.consumer.TriConsumer;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.*;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.modules.entitystats.modifier.Modifier.ModifierTarget;
import com.hypixel.hytale.server.core.modules.entitystats.modifier.StaticModifier;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import com.hypixel.hytale.server.npc.role.support.PositionCache;
import com.hypixel.hytale.server.npc.components.SpawnBeaconReference;
import com.hypixel.hytale.server.npc.components.SpawnMarkerReference;
import com.hypixel.hytale.server.npc.components.Timers;
import com.hypixel.hytale.server.npc.movement.controllers.MotionControllerWalk;
import com.hypixel.hytale.server.npc.role.support.CombatSupport;
import com.hypixel.hytale.server.npc.systems.RoleSystems;
import com.hypixel.hytale.server.npc.systems.SteeringSystem;
import com.hypixel.hytale.server.spawning.SpawnTestResult;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

final class CreatureSystems {
    private static final String HEALTH = "nomade:max_health";
    private static final String HUNTER = "Nomade_Hunter";
    private static final double RUN_STEERING = .75;
    private final NomadePlugin plugin;

    CreatureSystems(NomadePlugin plugin) { this.plugin = plugin; }

    static final class Stats implements Component<EntityStore> {
        Expedition.Factors factors = Expedition.Factors.BASE;
        boolean spawned;
        boolean speedModified;
        float secondsAlone;
        long revision = -1;
        HunterBrain brain;
        CreatureVision vision;

        @Override public Stats clone() { return new Stats(); }
    }

    static final class Extra implements Component<EntityStore> {
        static final BuilderCodec<Extra> CODEC = BuilderCodec.builder(Extra.class, Extra::new).build();
        @Override public Extra clone() { return new Extra(); }
    }

    final class Track extends RefSystem<EntityStore> {
        @Override public Query<EntityStore> getQuery() { return NPCComponent.getComponentType(); }

        @Override
        public void onEntityAdded(Ref<EntityStore> ref, AddReason reason, Store<EntityStore> store,
                                  CommandBuffer<EntityStore> buffer) {
            buffer.run(current -> {
                if (!ref.isValid() || ref.getStore() != current) return;
                var existing = current.getComponent(ref, plugin.stats);
                if (existing != null) {
                    // Chunk and flock restoration can return an entity with its runtime components.
                    existing.revision = -1;
                    existing.spawned = false;
                    return;
                }
                var state = current.ensureAndGetComponent(ref, plugin.stats);
                state.spawned = reason == AddReason.SPAWN;
            });
        }

        @Override
        public void onEntityRemove(Ref<EntityStore> ref, RemoveReason reason, Store<EntityStore> store,
                                   CommandBuffer<EntityStore> buffer) {}
    }

    final class Update extends EntityTickingSystem<EntityStore> {
        @Override public Query<EntityStore> getQuery() {
            return Query.and(plugin.stats, NPCComponent.getComponentType(), TransformComponent.getComponentType(),
                Query.not(DeathComponent.getComponentType()));
        }

        @Override public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.BEFORE, RoleSystems.BehaviourTickSystem.class),
                new SystemDependency<>(Order.AFTER, NomadePlugin.Clock.class));
        }

        @Override
        public void tick(float dt, int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store,
                         CommandBuffer<EntityStore> buffer) {
            var active = plugin.expedition(store.getExternalData().getWorld());
            var state = chunk.getComponent(index, plugin.stats);
            var npc = chunk.getComponent(index, NPCComponent.getComponentType());
            if (npc.getRole() == null || npc.getRoleName() == null) return;
            boolean hunter = HUNTER.equals(npc.getRoleName());
            var ref = chunk.getReferenceTo(index);
            var position = chunk.getComponent(index, TransformComponent.getComponentType()).getPosition();
            if (active == null || !active.enabled()) {
                if (state.revision != Long.MIN_VALUE) {
                    state.revision = Long.MIN_VALUE;
                    state.factors = Expedition.Factors.BASE;
                    state.spawned = false;
                    updateHealth(store, ref, 1);
                    if (state.vision != null) state.vision.apply(1);
                    if (state.brain != null) state.brain.clear(ref, position, buffer);
                    state.brain = null;
                }
                return;
            }
            if (state.revision != active.revision()) {
                state.revision = active.revision();
                state.factors = hunter && !active.config.hunter().enabled() ? Expedition.Factors.BASE : active.factors(position, hunter);
                updateHealth(store, ref, state.factors.health());
                if (!hunter && (state.factors.vision() > 1 || state.vision != null)) {
                    var cache = PositionCache.get(ref, buffer);
                    if (cache != null) {
                        if (state.vision == null || !state.vision.matches(npc.getRole(), cache)) {
                            state.vision = new CreatureVision(npc.getRole(), cache);
                        }
                        state.vision.apply(state.factors.vision());
                    }
                }
            }
            boolean extra = store.getComponent(ref, plugin.extra) != null;
            if (hunter || extra) {
                double range = Math.max(64, active.config.creatures().radius() * 1.5);
                boolean nearby = active.players().stream().anyMatch(player ->
                    Expedition.horizontalSquared(player.position(), position) <= range * range);
                state.secondsAlone = nearby ? 0 : state.secondsAlone + dt;
                if (state.secondsAlone >= 30 && !npc.isDespawning() && !npc.isPlayingDespawnAnim()) {
                    npc.setToDespawn();
                    npc.setDespawnTime(0);
                    return;
                }
            }
            if (state.spawned) {
                state.spawned = false;
                if (!hunter && !extra && state.factors.spawn() > 1
                    && (npc.getSpawnConfiguration() >= 0 || store.getComponent(ref, SpawnBeaconReference.getComponentType()) != null
                        || store.getComponent(ref, SpawnMarkerReference.getComponentType()) != null)) {
                    var origin = new Vector3d(position);
                    String role = npc.getRoleName();
                    double extras = state.factors.spawn() - 1;
                    var settings = active.config;
                    buffer.run(current -> {
                        if (plugin.config == settings) spawnExtras(active, current, role, origin, extras);
                    });
                }
            }
            if (!hunter && state.factors.cadence() > 1) {
                var timers = store.getComponent(ref, Timers.getComponentType());
                float extraTime = finiteFloat(dt * (state.factors.cadence() - 1));
                if (timers != null) {
                    for (var timer : timers.getTimers()) timer.tick(extraTime);
                }
            }
            if (hunter && !active.config.hunter().enabled()) {
                if (state.brain != null) state.brain.clear(ref, position, buffer);
                state.brain = null;
            } else if (hunter) {
                if (state.brain == null) state.brain = new HunterBrain();
                state.brain.tick(dt, ref, position, active, buffer, state.factors.cadence(), state.factors.vision());
            }
        }
    }

    static void updateHealth(Store<EntityStore> store, Ref<EntityStore> entity, double multiplier) {
        var stats = store.getComponent(entity, EntityStatMap.getComponentType());
        int key = DefaultEntityStatTypes.getHealth();
        var hp = stats == null ? null : stats.get(key);
        if (hp == null || hp.get() <= 0 || hp.getMax() <= 0) return;
        var current = stats.getModifier(key, HEALTH);
        double base = current instanceof StaticModifier modifier ? hp.getMax() / (double) modifier.getAmount() : hp.getMax();
        float desired = finiteFloat(Math.min(multiplier, Float.MAX_VALUE / Math.max(1, base)));
        if (current instanceof StaticModifier modifier && modifier.getAmount() == desired
            || current == null && desired == 1) return;
        float fraction = hp.get() / hp.getMax();
        if (desired == 1) {
            stats.removeModifier(key, HEALTH);
        } else {
            stats.putModifier(key, HEALTH, new StaticModifier(ModifierTarget.MAX,
                StaticModifier.CalculationType.MULTIPLICATIVE, desired));
        }
        stats.setStatValue(key, fraction * hp.getMax());
    }

    final class Motion extends EntityTickingSystem<EntityStore> {
        // The 0.8.1 NPC API reads this cached effect multiplier inside the walk controller
        // and exposes no setter or per-NPC cooldown modifier.
        private final Field speed = field(NPCComponent.class, "cachedEntityHorizontalSpeedMultiplier");
        private final Field attackPause = field(CombatSupport.class, "attackPause");

        @Override public Query<EntityStore> getQuery() {
            return Query.and(plugin.stats, NPCComponent.getComponentType(), Query.not(DeathComponent.getComponentType()));
        }

        @Override public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.AFTER, RoleSystems.BehaviourTickSystem.class),
                new SystemDependency<>(Order.BEFORE, SteeringSystem.class),
                new SystemDependency<>(Order.BEFORE, RoleSystems.PostBehaviourSupportTickSystem.class));
        }

        @Override
        public void tick(float dt, int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store,
                         CommandBuffer<EntityStore> buffer) {
            var state = chunk.getComponent(index, plugin.stats);
            var npc = chunk.getComponent(index, NPCComponent.getComponentType());
            var role = npc.getRole();
            if (role == null) return;
            var ref = chunk.getReferenceTo(index);
            try {
                double boost = 1;
                if (role.getActiveMotionController() instanceof MotionControllerWalk) {
                    boost = role.getBodySteering().getSpeed() >= RUN_STEERING ? state.factors.run() : state.factors.walk();
                }
                if (boost != 1 || state.speedModified) npc.invalidateCachedHorizontalSpeedMultiplier();
                if (boost != 1) speed.setFloat(npc, finiteFloat(npc.getCurrentHorizontalSpeedMultiplier(ref, buffer) * boost));
                state.speedModified = boost != 1;
                // The custom hunter action already scales its own pause and aim.
                if (state.factors.cadence() > 1 && !HUNTER.equals(npc.getRoleName())) {
                    var combat = CombatSupport.get(ref, buffer);
                    if (combat == null) return;
                    double left = attackPause.getDouble(combat);
                    if (left > 0) attackPause.setDouble(combat, Math.max(0, left - dt * (state.factors.cadence() - 1)));
                }
            } catch (IllegalAccessException failure) {
                throw new IllegalStateException("Não foi possível ajustar o movimento do NPC", failure);
            }
        }
    }

    private static Field field(Class<?> type, String name) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("API de NPC incompatível com esta versão do Nômade", failure);
        }
    }

    final class OutgoingDamage extends DamageEventSystem {
        @Override public Query<EntityStore> getQuery() { return Query.any(); }
        @Override public SystemGroup<EntityStore> getGroup() { return DamageModule.get().getFilterDamageGroup(); }
        @Override public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.BEFORE, DamageSystems.ArmorDamageReduction.class),
                new SystemDependency<>(Order.BEFORE, DamageSystems.WieldingDamageReduction.class));
        }

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store,
                           CommandBuffer<EntityStore> buffer, Damage damage) {
            if (damage.isCancelled() || damage.getAmount() <= 0 || !(damage.getSource() instanceof Damage.EntitySource source)) return;
            var attacker = source.getRef();
            if (attacker == null || !attacker.isValid() || attacker.getStore() != store) return;
            var state = buffer.getComponent(attacker, plugin.stats);
            if (state == null) return;
            double multiplier = state.factors.damage();
            var npc = buffer.getComponent(attacker, NPCComponent.getComponentType());
            if (npc != null && HUNTER.equals(npc.getRoleName())) {
                var active = plugin.expedition(store.getExternalData().getWorld());
                if (active != null && active.enabled() && active.config.hunter().enabled()) {
                    boolean projectile = source instanceof Damage.ProjectileSource || damage.getCause().isOrInherits(DamageCause.PROJECTILE);
                    multiplier *= HunterEquipment.damageMultiplier(buffer, attacker, active.config.hunter().equipment(), projectile);
                }
            }
            damage.setAmount(finiteFloat(damage.getAmount() * multiplier));
        }
    }

    private static void spawnExtras(Expedition active, Store<EntityStore> store, String role, Vector3dc origin, double requested) {
        if (!active.world.getWorldConfig().isSpawningNPC()) return;
        var limits = active.config.creatures();
        int slots = limits.maxExtrasNearby() - count(store, active, origin, limits.radius(), false);
        int amount = rollCount(requested, Math.min(limits.maxExtrasPerSpawn(), slots));
        spawnAround(store, role, origin, amount, false,
            (npc, ref, entities) -> entities.ensureComponent(ref, active.plugin.extra));
    }

    static void spawnHunter(Expedition active, Store<EntityStore> store, Expedition.Participant player, double chance) {
        if (!active.world.getWorldConfig().isSpawningNPC() || !HunterBrain.valid(player.ref().getReference(), store)
            || ThreadLocalRandom.current().nextDouble() >= chance) return;
        var config = active.config.hunter();
        if (config.maxNearby() >= 0 && count(store, active, player.position(), active.config.creatures().radius(), true)
            >= config.maxNearby()) return;
        var equipment = config.equipment();
        double pressure = HunterEquipment.pressure(equipment, active.config.progression(), player, active.activeSeconds());
        spawnAround(store, HUNTER, player.position(), 1, true,
            (npc, ref, entities) -> HunterEquipment.equip(ref, entities, equipment, pressure));
    }

    private static float finiteFloat(double value) { return (float) Math.min(Float.MAX_VALUE, value); }

    static int rollCount(double expected, int limit) {
        if (expected <= 0 || limit <= 0) return 0;
        int whole = Math.min(limit, (int) Math.floor(expected));
        return whole + (whole < limit && ThreadLocalRandom.current().nextDouble() < expected - whole ? 1 : 0);
    }

    private static int count(Store<EntityStore> store, Expedition active, Vector3dc origin, double radius, boolean hunter) {
        var total = new int[1];
        store.forEachChunk(Query.and(NPCComponent.getComponentType(), TransformComponent.getComponentType(),
            Query.not(DeathComponent.getComponentType())), (chunk, buffer) -> {
                for (int i = 0; i < chunk.size(); i++) {
                    var ref = chunk.getReferenceTo(i);
                    var npc = chunk.getComponent(i, NPCComponent.getComponentType());
                    boolean counts = hunter ? HUNTER.equals(npc.getRoleName()) : buffer.getComponent(ref, active.plugin.extra) != null;
                    if (counts && Expedition.horizontalSquared(origin,
                        chunk.getComponent(i, TransformComponent.getComponentType()).getPosition()) <= radius * radius) total[0]++;
                }
            });
        return total[0];
    }

    private static void spawnAround(Store<EntityStore> store, String role, Vector3dc origin, int amount, boolean hunter,
                                    TriConsumer<NPCComponent, Ref<EntityStore>, Store<EntityStore>> onSpawn) {
        var world = store.getExternalData().getWorld();
        var random = ThreadLocalRandom.current();
        for (int i = 0; i < amount; i++) {
            for (int attempt = 0; attempt < 10; attempt++) {
                double angle = random.nextDouble(Math.TAU);
                double radius = hunter ? random.nextDouble(12, 25) : random.nextDouble(2, 7);
                int x = (int) Math.floor(origin.x() + Math.cos(angle) * radius);
                int z = (int) Math.floor(origin.z() + Math.sin(angle) * radius);
                int y = (int) Math.floor(origin.y());
                var section = world.getChunkStore().getChunkSectionReferenceAtBlock(x, y, z);
                if (section == null || !section.isValid()) continue;
                var position = hunter ? BlockPressure.findGround(world, x, y, z, 7)
                    : new Vector3d(x + .5, origin.y(), z + .5);
                if (position == null) continue;
                var result = NPCPlugin.get().spawnNPCWithSpaceValidation(store, role, null, position, new Rotation3f(),
                    onSpawn);
                if (result == SpawnTestResult.TEST_OK) break;
            }
        }
    }
}
