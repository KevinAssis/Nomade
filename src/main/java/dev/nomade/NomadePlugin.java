package dev.nomade;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.events.StartWorldEvent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

public final class NomadePlugin extends JavaPlugin {
    private final ConcurrentHashMap<World, Expedition> expeditions = new ConcurrentHashMap<>();
    NomadeConfig config;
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
        var creatures = new CreatureSystems(this);
        registry.registerSystem(creatures.new Track());
        registry.registerSystem(creatures.new Update());
        registry.registerSystem(creatures.new Motion());
        registry.registerSystem(creatures.new OutgoingDamage());
        NPCPlugin.get().registerCoreComponentType("NomadeHunterAttack", () -> new HunterBrain.AttackBuilder(this));
        NPCPlugin.get().registerCoreComponentType("NomadeCombatStrafing", () -> new HunterBrain.StrafingBuilder(this));
        getEventRegistry().registerGlobal(StartWorldEvent.class, event -> expedition(event.getWorld()));
    }

    Expedition expedition(World world) {
        if (!config.worlds().contains(world.getName())) return null;
        return expeditions.computeIfAbsent(world, key -> new Expedition(key, this));
    }

    @Override
    protected void shutdown() {
        expeditions.values().forEach(Expedition::save);
    }

    final class Clock extends TickingSystem<EntityStore> {
        @Override
        public void tick(float dt, int index, Store<EntityStore> store) {
            var active = expedition(store.getExternalData().getWorld());
            if (active != null) active.tick(dt, store);
        }
    }
}
