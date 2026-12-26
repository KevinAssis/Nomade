package dev.nomade;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.component.system.CancellableEcsEvent;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.protocol.BlockPosition;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.windows.WindowManager;
import com.hypixel.hytale.server.core.event.events.ecs.BreakBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.DamageBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.UseBlockEvent;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3i;

import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

final class ChestSeals {
    private static final int RECOVERY_RADIUS = 3;

    enum Phase { READY, WARNING, SEALED, COOLDOWN }

    static final class Seal implements Component<ChunkStore> {
        static final BuilderCodec<Seal> CODEC = BuilderCodec.builder(Seal.class, Seal::new)
            .append(new KeyedCodec<>("Phase", new EnumCodec<>(Phase.class)),
                (seal, phase) -> seal.phase = phase, seal -> seal.phase).add()
            .append(new KeyedCodec<>("Deadline", Codec.LONG),
                (seal, deadline) -> seal.deadline = deadline, seal -> seal.deadline).add()
            .build();

        Phase phase = Phase.READY;
        long deadline;
        private Ref<EntityStore> recovering;
        private long recoveryAt;
        private long nextCheck;

        void change(Phase next, long until) {
            phase = next;
            deadline = until;
            recovering = null;
            recoveryAt = 0;
        }

        // Use the original deadlines so unloaded chunks and restarts cannot extend a seal.
        void advance(long now, boolean stocked, NomadeConfig.ChestSeal rules) {
            if (phase == Phase.WARNING) {
                if (!stocked) change(Phase.COOLDOWN, after(now, rules.cooldownSeconds()));
                else if (now >= deadline) change(Phase.SEALED, after(deadline, rules.sealSeconds()));
            }
            if (phase == Phase.SEALED && now >= deadline) {
                change(Phase.COOLDOWN, after(deadline, rules.cooldownSeconds()));
            }
            if (phase == Phase.COOLDOWN && now >= deadline) change(Phase.READY, 0);
        }

        @Override
        public Seal clone() {
            var copy = new Seal();
            copy.change(phase, deadline);
            return copy;
        }
    }

    private record Chest(Ref<ChunkStore> ref, ItemContainerBlock container, BlockModule.BlockStateInfo info,
                         BlockPressure.Cell cell) {
        boolean stocked() {
            return container.getItemContainer() != null && !container.getItemContainer().isEmpty();
        }
    }

    private final NomadePlugin plugin;
    final ComponentType<ChunkStore, Seal> component;

    ChestSeals(NomadePlugin plugin, ComponentType<ChunkStore, Seal> component) {
        this.plugin = plugin;
        this.component = component;
    }

    void scan(World world, List<Expedition.Participant> players, NomadeConfig.Blocks blocks, long now) {
        var rules = blocks.chestSeal();
        if (rules.probability() == 0) return;
        var store = world.getChunkStore().getStore();
        var spatial = store.getResource(BlockModule.get().getItemContainerSpatialResourceType()).getSpatialStructure();
        var nearby = SpatialResource.<ChunkStore>getThreadLocalReferenceList();
        var chances = new HashMap<Chest, Double>();
        for (var player : players) {
            double chance = rules.chance(player.outside());
            if (chance <= 0) continue;
            nearby.clear();
            // The index uses the corner of the block, while pressure uses its center.
            spatial.collect(player.position(), blocks.radius() + 1, nearby);
            for (var ref : nearby) {
                var chest = chestAt(store, ref);
                if (chest != null && chest.stocked() && chest.cell.inRange(player.position(), blocks.radius())) {
                    chances.merge(chest, chance, Double::sum);
                }
            }
        }
        nearby.clear();

        var random = ThreadLocalRandom.current();
        for (var entry : chances.entrySet()) {
            if (random.nextDouble() >= entry.getValue()) continue;
            var chest = entry.getKey();
            var current = store.getComponent(chest.ref, component);
            if (current != null && current.phase != Phase.READY) continue;
            var warning = new Seal();
            warning.change(Phase.WARNING, after(now, rules.warningSeconds()));
            store.putComponent(chest.ref, component, warning);
            chest.info.markNeedsSaving(store);
            notifyNearby(world, chest.cell, warningMessage(chest.cell, warning.deadline, now), blocks.radius());
        }
    }

    private static Chest chestAt(Store<ChunkStore> store, Ref<ChunkStore> ref) {
        if (ref == null || !ref.isValid() || ref.getStore() != store) return null;
        var container = store.getComponent(ref, ItemContainerBlock.getComponentType());
        var info = store.getComponent(ref, BlockModule.BlockStateInfo.getComponentType());
        if (container == null || info == null || !info.getSectionRef().isValid()) return null;

        var position = new Vector3i();
        if (!info.fillWorldPos(store, position)) return null;
        var section = store.getComponent(info.getSectionRef(), BlockSection.getComponentType());
        if (section == null) return null;
        var type = BlockType.getAssetMap().getAsset(section.get(position.x, position.y, position.z));
        if (type == null || !BlockPressure.isChest(type)) return null;
        return new Chest(ref, container, info, new BlockPressure.Cell(position.x, position.y, position.z));
    }

    private static Ref<ChunkStore> blockReference(ChunkGrid grid, Vector3i target) {
        var base = BlockOperations.resolveBaseBlockPosition(grid, new BlockPosition(target.x, target.y, target.z));
        var section = grid.getChunkSectionReferenceAtBlock(base.x, base.y, base.z);
        return section == null || !section.isValid() ? null
            : BlockModule.getBlockEntity(grid.getStore(), section, base.x, base.y, base.z);
    }

    private static boolean inRecoveryRange(Ref<EntityStore> user, World world, BlockPressure.Cell chest) {
        if (!user.isValid()) return false;
        var store = user.getStore();
        if (store.getExternalData().getWorld() != world || store.getComponent(user, DeathComponent.getComponentType()) != null) {
            return false;
        }
        var player = store.getComponent(user, Player.getComponentType());
        var transform = store.getComponent(user, TransformComponent.getComponentType());
        return player != null && player.getGameMode() == GameMode.Adventure && transform != null
            && chest.inRange(transform.getPosition(), RECOVERY_RADIUS);
    }

    private void refresh(World world, Store<ChunkStore> store, Chest chest, Seal seal, NomadeConfig.Blocks blocks, long now) {
        var rules = blocks.chestSeal();
        var before = seal.phase;
        seal.advance(now, chest.stocked(), rules);
        if (seal.phase == Phase.SEALED && seal.recovering != null) {
            var user = seal.recovering;
            if (!inRecoveryRange(user, world, chest.cell)) {
                if (user.isValid()) {
                    var recipient = user.getStore().getComponent(user, PlayerRef.getComponentType());
                    if (recipient != null) recipient.sendMessage(message("interrupted", chest.cell));
                }
                seal.recovering = null;
                seal.recoveryAt = 0;
            } else if (now >= seal.recoveryAt) {
                seal.change(Phase.COOLDOWN, after(now, rules.cooldownSeconds()));
            }
        }
        if (seal.phase == before) return;
        chest.info.markNeedsSaving(store);
        if (seal.phase == Phase.SEALED) {
            if (!chest.container.getWindows().isEmpty()) {
                world.execute(() -> {
                    if (chest.ref.isValid() && store.getComponent(chest.ref, component) == seal
                        && seal.phase == Phase.SEALED && enabled(world, plugin.config)) {
                        WindowManager.closeAndRemoveAll(chest.container.getWindows());
                    }
                });
            }
            notifyNearby(world, chest.cell, message("sealed", chest.cell)
                .param("seconds", remaining(seal.deadline, now)), blocks.radius());
        } else if (before == Phase.SEALED) {
            notifyNearby(world, chest.cell, message("released", chest.cell), blocks.radius());
        } else if (before == Phase.WARNING && seal.phase == Phase.COOLDOWN && !chest.stocked()) {
            notifyNearby(world, chest.cell, message("emptied", chest.cell), blocks.radius());
        }
    }

    private static boolean enabled(World world, NomadeConfig config) {
        return config.worlds().contains(world.getName()) && config.blocks().chestSeal().probability() > 0;
    }

    final class Clock extends EntityTickingSystem<ChunkStore> {
        @Override
        public Query<ChunkStore> getQuery() { return component; }

        @Override
        public boolean isParallel(int archetypeChunkSize, int taskCount) { return false; }

        @Override
        public void tick(float dt, int index, ArchetypeChunk<ChunkStore> chunk, Store<ChunkStore> store,
                         CommandBuffer<ChunkStore> buffer) {
            var ref = chunk.getReferenceTo(index);
            var seal = chunk.getComponent(index, component);
            var world = store.getExternalData().getWorld();
            var config = plugin.config;
            long now = System.currentTimeMillis();
            boolean active = enabled(world, config);
            if (active && now < seal.nextCheck && now < seal.deadline) return;
            seal.nextCheck = now + 100;
            var chest = chestAt(store, ref);
            if (!active || chest == null) {
                if (chest != null) chest.info.markNeedsSaving(store);
                buffer.removeComponent(ref, component);
                return;
            }
            refresh(world, store, chest, seal, config.blocks(), now);
            if (seal.phase == Phase.READY) buffer.removeComponent(ref, component);
        }
    }

    final class Use extends EntityEventSystem<EntityStore, UseBlockEvent.Pre> {
        Use() { super(UseBlockEvent.Pre.class); }

        @Override
        public Query<EntityStore> getQuery() { return PlayerRef.getComponentType(); }

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store,
                           CommandBuffer<EntityStore> buffer, UseBlockEvent.Pre event) {
            if (event.isCancelled()) return;
            var world = store.getExternalData().getWorld();
            var config = plugin.config;
            if (!enabled(world, config) || event.getTargetBlock() == null) return;
            var grid = event.getChunkGrid();
            var blocks = grid.getStore();
            var ref = blockReference(grid, event.getTargetBlock());
            if (ref == null || !ref.isValid()) return;
            var seal = blocks.getComponent(ref, component);
            if (seal == null) return;
            var chest = chestAt(blocks, ref);
            if (chest == null) return;

            var user = chunk.getReferenceTo(index);
            var player = chunk.getComponent(index, PlayerRef.getComponentType());
            long now = System.currentTimeMillis();
            refresh(world, blocks, chest, seal, config.blocks(), now);
            if (seal.phase == Phase.WARNING && event.getInteractionType() == InteractionType.Use) {
                player.sendMessage(warningMessage(chest.cell, seal.deadline, now));
            }
            if (seal.phase != Phase.SEALED) return;

            event.setCancelled(true);
            if (event.getInteractionType() != InteractionType.Use) return;
            if (seal.recovering == null && inRecoveryRange(user, world, chest.cell)) {
                seal.recovering = user;
                seal.recoveryAt = after(now, config.blocks().chestSeal().unlockSeconds());
                player.sendMessage(message("unlocking", chest.cell)
                    .param("seconds", remaining(Math.min(seal.recoveryAt, seal.deadline), now))
                    .param("radius", RECOVERY_RADIUS));
            } else if (seal.recovering == null) {
                player.sendMessage(message("approach", chest.cell).param("radius", RECOVERY_RADIUS)
                    .param("seconds", remaining(seal.deadline, now)));
            } else {
                long ready = seal.recovering == user ? Math.min(seal.recoveryAt, seal.deadline) : seal.deadline;
                player.sendMessage(message("sealed", chest.cell).param("seconds", remaining(ready, now)));
            }
        }
    }

    abstract class Protect<E extends CancellableEcsEvent> extends EntityEventSystem<EntityStore, E> {
        Protect(Class<E> type) { super(type); }

        @Override
        public Query<EntityStore> getQuery() { return PlayerRef.getComponentType(); }

        abstract ChunkGrid grid(E event);
        abstract Vector3i target(E event);

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store,
                           CommandBuffer<EntityStore> buffer, E event) {
            if (event.isCancelled() || !enabled(store.getExternalData().getWorld(), plugin.config)) return;
            var grid = grid(event);
            var target = target(event);
            if (target == null) return;
            var ref = blockReference(grid, target);
            if (ref == null || !ref.isValid()) return;
            var seal = grid.getStore().getComponent(ref, component);
            if (seal != null && seal.phase == Phase.SEALED && System.currentTimeMillis() < seal.deadline) {
                event.setCancelled(true);
            }
        }
    }

    final class Break extends Protect<BreakBlockEvent> {
        Break() { super(BreakBlockEvent.class); }
        @Override ChunkGrid grid(BreakBlockEvent event) { return event.getChunkGrid(); }
        @Override Vector3i target(BreakBlockEvent event) { return event.getTargetBlock(); }
    }

    final class Damage extends Protect<DamageBlockEvent> {
        Damage() { super(DamageBlockEvent.class); }
        @Override ChunkGrid grid(DamageBlockEvent event) { return event.getChunkGrid(); }
        @Override Vector3i target(DamageBlockEvent event) { return event.getTargetBlock(); }
    }

    private static void notifyNearby(World world, BlockPressure.Cell cell, Message message, int radius) {
        for (var player : world.getPlayerRefs()) {
            var ref = player.getReference();
            if (ref == null || !ref.isValid()) continue;
            var transform = ref.getStore().getComponent(ref, TransformComponent.getComponentType());
            if (transform != null && cell.inRange(transform.getPosition(), radius)) player.sendMessage(message);
        }
    }

    private static Message warningMessage(BlockPressure.Cell cell, long deadline, long now) {
        return message("warning", cell).param("seconds", remaining(deadline, now));
    }

    private static Message message(String key, BlockPressure.Cell cell) {
        return Message.translation("server.nomade.chestSeal." + key)
            .param("x", cell.x()).param("y", cell.y()).param("z", cell.z());
    }

    private static long after(long now, int seconds) { return now + seconds * 1000L; }
    private static int remaining(long deadline, long now) { return (int) Math.max(0, (deadline - now + 999) / 1000); }
}
