package dev.nomade;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.events.StartWorldEvent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

public final class NomadePlugin extends JavaPlugin {
    private final ConcurrentHashMap<World, Expedition> expeditions = new ConcurrentHashMap<>();
    volatile NomadeConfig config;
    private NomadeProfiles profiles;
    ChestSeals chestSeals;
    ComponentType<EntityStore, CreatureSystems.Stats> stats;
    ComponentType<EntityStore, CreatureSystems.Extra> extra;

    public NomadePlugin(JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup() {
        try {
            config = NomadeConfig.load(getDataDirectory());
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Configuração do Nômade inválida em " + getDataDirectory(), failure);
        }
        var registry = getEntityStoreRegistry();
        stats = registry.registerComponent(CreatureSystems.Stats.class, CreatureSystems.Stats::new);
        extra = registry.registerComponent(CreatureSystems.Extra.class, "NomadeExtra", CreatureSystems.Extra.CODEC);
        registry.registerSystem(new Clock());
        var chunks = getChunkStoreRegistry();
        var seal = chunks.registerComponent(ChestSeals.Seal.class, "NomadeChestSeal", ChestSeals.Seal.CODEC);
        chestSeals = new ChestSeals(this, seal);
        chunks.registerSystem(chestSeals.new Clock());
        registry.registerSystem(chestSeals.new Use());
        registry.registerSystem(chestSeals.new Break());
        registry.registerSystem(chestSeals.new Damage());
        var creatures = new CreatureSystems(this);
        registry.registerSystem(creatures.new Track());
        registry.registerSystem(creatures.new Update());
        registry.registerSystem(creatures.new Motion());
        registry.registerSystem(creatures.new OutgoingDamage());
        NPCPlugin.get().registerCoreComponentType("NomadeHunterAttack", () -> new HunterBrain.AttackBuilder(this));
        NPCPlugin.get().registerCoreComponentType("NomadeCombatStrafing", () -> new HunterBrain.StrafingBuilder(this));
        getCommandRegistry().registerCommand(new NomadeCommand(this));
        getEventRegistry().registerGlobal(StartWorldEvent.class, event -> {
            var world = event.getWorld();
            if (config.worlds().contains(world.getName())) expeditions.computeIfAbsent(world, key -> new Expedition(key, this));
        });
    }

    Expedition expedition(World world) {
        return expeditions.get(world);
    }

    synchronized NomadeProfiles profiles() {
        if (profiles == null) profiles = new NomadeProfiles(NomadeProfiles.directory(Universe.get().getPath(), getDataDirectory()));
        return profiles;
    }

    static final class StaleSettings extends IllegalStateException {}

    synchronized void applyConfig(NomadeConfig expected, NomadeConfig next) throws IOException {
        if (config != expected) throw new StaleSettings();
        next.save(getDataDirectory());
        config = next;
    }

    @Override
    protected void shutdown() {
        expeditions.values().forEach(Expedition::save);
    }

    final class Clock extends TickingSystem<EntityStore> {
        @Override
        public void tick(float dt, int index, Store<EntityStore> store) {
            var world = store.getExternalData().getWorld();
            var settings = config;
            var active = expedition(world);
            if (active == null && settings.worlds().contains(world.getName())) {
                active = expeditions.computeIfAbsent(world, key -> new Expedition(key, NomadePlugin.this));
            }
            if (active != null) active.tick(dt, store, settings);
        }
    }
}
