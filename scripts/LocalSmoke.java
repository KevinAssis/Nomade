package dev.nomade;

import com.hypixel.hytale.builtin.crafting.component.BenchBlock;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.FormattedMessage;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.ToClientPacket;
import com.hypixel.hytale.protocol.io.ChannelConnection;
import com.hypixel.hytale.protocol.packets.interface_.ServerMessage;
import com.hypixel.hytale.protocol.packets.worldmap.MapMarker;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.fluid.Fluid;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.event.events.ecs.BreakBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.UseBlockEvent;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.io.ProtocolVersion;
import com.hypixel.hytale.server.core.io.handlers.game.GamePacketHandler;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.player.ChunkTracker;
import com.hypixel.hytale.server.core.modules.entity.tracker.EntityTrackerSystems.EntityViewer;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.permissions.PermissionsModule;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.universe.world.storage.GetChunkFlags;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import com.hypixel.hytale.server.core.universe.world.worldmap.markers.MarkersCollector;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.spawning.SpawnTestResult;
import org.joml.Vector3d;
import org.joml.Vector3i;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

final class LocalSmoke {
    private LocalSmoke() {}

    static void run(NomadePlugin plugin) {
        var world = Universe.get().getDefaultWorld();
        var chunks = world.getChunkStore();
        CompletableFuture.allOf(chunks.getChunkSectionReferenceAtBlockAsync(8, 240, 8, GetChunkFlags.SET_TICKING),
            chunks.getChunkSectionReferenceAtBlockAsync(8, 239, 8, GetChunkFlags.SET_TICKING))
            .orTimeout(40, TimeUnit.SECONDS)
            .whenComplete((nothing, failure) -> world.execute(() -> {
                try {
                    if (failure != null) throw new IllegalStateException("carregamento da região de teste", failure);
                    checkWorld(plugin, world);
                } catch (Throwable problem) {
                    fail(problem);
                }
            }));
    }

    private static void checkWorld(NomadePlugin plugin, World world) throws Exception {
        var active = plugin.expedition(world);
        check(active != null, "mundo habilitado");
        var config = active.config;
        checkRoutes(config.beacon());
        var fallback = new Vector3d(10, 240, 20);
        active.advanceRoute(3, fallback);
        verifyMarker(active);
        active.save();
        var resumed = new Expedition(world, plugin);
        near(resumed.activeSeconds(), 3, "tempo salvo");
        near(resumed.beacon().distance(active.beacon().x(), active.beacon().z()), 0, "marcador salvo");
        resumed.advanceRoute(2, fallback);
        near(resumed.activeSeconds(), 5, "tempo continua após recarregar");
        near(resumed.beacon().distance(active.beacon().x(), active.beacon().z()), config.beacon().speed() * 2,
            "rota continua após recarregar");
        var file = world.getSavePath().resolve("Nomade-beacon.json");
        Files.writeString(file, "{\"x\":10,\"y\":240,\"z\":20,\"leg\":1,\"phase\":23}");
        var legacy = new Expedition(world, plugin);
        near(legacy.beacon().distance(10, 20), 0, "posição legada");
        near(legacy.activeSeconds(), 0, "tempo inicial de mundo legado");
        active.save();
        checkProgression(active);
        set(active, "players", List.of());

        var hudCommands = new UICommandBuilder();
        var dummyPlayer = new PlayerRef(null, java.util.UUID.randomUUID(), "NomadeTest", "pt-BR", null, null);
        new NomadeHud(dummyPlayer, config.hud()).build(hudCommands);
        check(hudCommands.getCommands().length == 2, "layout e ancoragem do HUD");
        check(config.beacon().speed() == .01 && config.beacon().safeRadius() == 120
            && config.progression().timeGraceSeconds() == 12000, "margem inicial do perfil fácil");
        check(new NomadeConfig.Curve(NomadeConfig.Shape.AFFINE, 1, 0).at(300) == 301, "curva sem teto");
        near(config.hunter().roundSeconds(0), 75, "intervalo inicial");
        var fasterRounds = config.toJson();
        fasterRounds.getAsJsonObject("hunter").getAsJsonObject("intervalScale").addProperty("cap", 0);
        near(NomadeConfig.fromJson(fasterRounds).hunter().roundSeconds(1e20), 1, "intervalo mínimo");
        for (int limit : new int[] {100, -1, 0}) {
            fasterRounds.getAsJsonObject("hunter").addProperty("maxNearby", limit);
            check(NomadeConfig.fromJson(fasterRounds).hunter().maxNearby() == limit, "limite de caçadores " + limit);
        }
        var pursuit = config.hunter().pursuit();
        near(pursuit.coordinateChance(pursuit.pressure(2999, config.beacon())), 0, "rastreio abaixo do limiar");
        check(pursuit.coordinateChance(pursuit.pressure(10000, config.beacon())) > 0, "rastreio tardio");
        var previewText = new NomadeText(dummyPlayer.getLanguage());
        var baseline = NomadePreview.lines(config, previewText, 0, 0, 0);
        var distant = NomadePreview.lines(config, previewText, 10000, 10000, 10000);
        check(baseline.size() == 10 && distant.size() == 10 && !baseline.equals(distant), "prévia da dificuldade");
        checkMenu(plugin, dummyPlayer);
        checkProfiles(plugin, dummyPlayer);
        var equipment = checkEquipment(config);

        var point = new Vector3d(8.5, 240.5, 8.5);
        var first = new Expedition.Participant(null, null, point, 2, 0);
        var second = new Expedition.Participant(null, null, new Vector3d(point).add(2, 0, 0), 2, 0);
        var cell = BlockPressure.Cell.at(point);
        var single = BlockPressure.at(config.blocks(), List.of(first), cell);
        var overlap = BlockPressure.at(config.blocks(), List.of(first, second), cell);
        for (int i = 0; i < single.length; i++) near(overlap[i], single[i] * 2, "soma na interseção " + i);
        check(overlap[1] > overlap[0], "viés de bancada");
        for (var type : NomadeConfig.Shape.values()) {
            var curve = new NomadeConfig.Curve(type, .5, 4);
            near(curve.at(0), 1, "base da curva " + type);
            check(curve.at(10) >= curve.at(2) && curve.at(1e100) <= 4, "crescimento limitado " + type);
        }
        var chunks = world.getChunkStore();
        var chunkStore = chunks.getStore();
        var section = chunks.getChunkSectionReferenceAtBlock(8, 240, 8);
        var floor = chunks.getChunkSectionReferenceAtBlock(8, 239, 8);
        check(section != null && floor != null, "seções de teste");
        var rock = BlockType.getAssetMap().getAsset("Rock_Stone");
        int rockIndex = BlockType.getAssetMap().getIndex(rock.getId());
        var kinds = BlockPressure.Kind.values();
        var targets = new String[] {"Rock_Stone", "Furniture_Crude_Chest_Small", "Bench_WorkBench"};
        for (int i = 0; i < kinds.length; i++) {
            int x = 8 + i * 4;
            var type = BlockType.getAssetMap().getAsset(targets[i]);
            check(type != null, "asset " + targets[i]);
            check(BlockOperations.setBlock(chunks, section, x, 240, 8, BlockType.getAssetMap().getIndex(type.getId()), type,
                0, 0, 0), "colocação " + targets[i]);
            check(BlockPressure.convert(world, new BlockPressure.Cell(x, 240, 8), kinds[i]), "conversão " + kinds[i]);
            var blocks = chunkStore.getComponent(section, BlockSection.getComponentType());
            check(blocks.get(x, 240, 8) == 0, "bloco removido " + kinds[i]);
            var fluid = chunkStore.getComponent(section, FluidSection.getComponentType());
            String expected = i == 1 ? "Water_Source" : "Lava_Source";
            check(i == 0 ? fluid == null || fluid.getFluidId(x, 240, 8) == 0
                : fluid.getFluid(x, 240, 8) == Fluid.getAssetMap().getAsset(expected), "fluido " + kinds[i]);
        }

        var chestCell = new BlockPressure.Cell(12, 240, 8);
        var chest = BlockType.getAssetMap().getAsset("Furniture_Crude_Chest_Small");
        int chestId = BlockType.getAssetMap().getIndex(chest.getId());
        check(BlockOperations.setBlock(chunks, section, chestCell.x(), chestCell.y(), chestCell.z(),
            chestId, chest, 0, 0, 0), "colocação de baú para testar preservação");
        var chestRef = BlockModule.getBlockEntity(world, chestCell.x(), chestCell.y(), chestCell.z());
        var storage = chunkStore.getComponent(chestRef, ItemContainerBlock.getComponentType()).getItemContainer();
        storage.addItemStack(new ItemStack("Rock_Stone", 2));
        check(!storage.isEmpty(), "baú de teste contém itens");
        for (var kind : kinds) {
            check(!BlockPressure.convert(world, chestCell, kind), "baú com itens protegido de " + kind);
        }
        check(!storage.isEmpty() && chunkStore.getComponent(section, BlockSection.getComponentType())
            .get(chestCell.x(), chestCell.y(), chestCell.z()) == chestId, "bloco e inventário preservados");

        var benchCell = new BlockPressure.Cell(16, 240, 8);
        var bench = BlockType.getAssetMap().getAsset("Bench_WorkBench");
        int benchId = BlockType.getAssetMap().getIndex(bench.getId());
        check(BlockOperations.setBlock(chunks, section, benchCell.x(), benchCell.y(), benchCell.z(),
            benchId, bench, 0, 0, 0), "colocação de bancada para testar preservação");
        var benchRef = BlockModule.getBlockEntity(world, benchCell.x(), benchCell.y(), benchCell.z());
        var benchState = chunkStore.getComponent(benchRef, BenchBlock.getComponentType());
        benchState.setUpgradeItems(new ItemStack[] {new ItemStack("Rock_Stone", 2)});
        for (var kind : kinds) {
            check(!BlockPressure.convert(world, benchCell, kind), "bancada com materiais protegida de " + kind);
        }
        check(benchState.getUpgradeItems()[0].getQuantity() == 2 && chunkStore.getComponent(section, BlockSection.getComponentType())
            .get(benchCell.x(), benchCell.y(), benchCell.z()) == benchId, "bancada e materiais preservados");

        var atOverlap = new BlockPressure.Cell(28, 240, 8);
        var center = new Vector3d(28.5, 240.5, 8.5);
        var steady = new NomadeConfig.Curve(NomadeConfig.Shape.CONSTANT, 0, 1);
        var half = new NomadeConfig.Conversion(10, .5, steady);
        var disabled = new NomadeConfig.Conversion(10, 0, steady);
        var blockRules = new NomadeConfig.Blocks(1, steady, half, disabled, disabled, config.blocks().chestSeal());
        check(BlockOperations.setBlock(chunks, section, 28, 240, 8, rockIndex, rock, 0, 0, 0), "bloco na interseção");
        BlockPressure.apply(world, blockRules, List.of(new Expedition.Participant(null, null, center, 1, 0),
            new Expedition.Participant(null, null, new Vector3d(center).add(.5, 0, 0), 1, 0)), new boolean[] {true, false, false});
        check(chunkStore.getComponent(section, BlockSection.getComponentType()).get(atOverlap.x(), atOverlap.y(), atOverlap.z()) == 0,
            "conversão garantida por duas contribuições de 50%");

        for (int x = 18; x < 25; x++) {
            for (int z = 18; z < 25; z++) BlockOperations.setBlock(chunks, floor, x, 239, z, rockIndex, rock, 0, 0, 0);
        }
        check(BlockPressure.findGround(world, 21, 240, 21, 0) != null, "terreno para surgimento");
        var store = world.getEntityStore().getStore();
        var spawned = new java.util.concurrent.atomic.AtomicReference<com.hypixel.hytale.component.Ref<
            com.hypixel.hytale.server.core.universe.world.storage.EntityStore>>();
        var result = NPCPlugin.get().spawnNPCWithSpaceValidation(store, "Nomade_Hunter", null,
            new Vector3d(21.5, 240, 21.5), new Rotation3f(), (npc, ref, entities) -> {
                HunterEquipment.equip(ref, entities, equipment, 5);
                spawned.set(ref);
            });
        var other = NPCPlugin.get().spawnNPC(store, "Sheep", null, new Vector3d(23.5, 240, 23.5), new Rotation3f());
        var ref = spawned.get();
        check(result == SpawnTestResult.TEST_OK && ref != null && other != null, "surgimento validado do caçador " + result);
        var original = other.left();
        var cache = com.hypixel.hytale.server.npc.role.support.PositionCache.get(original, store);
        var role = store.getComponent(original, com.hypixel.hytale.server.npc.components.NPCComponent.getComponentType()).getRole();
        var vision = new CreatureVision(role, cache);
        var nativePlayers = cache.getPlayers();
        int detection = Math.max(nativePlayers.getMaxDistanceSorted(), nativePlayers.getMaxDistanceUnsorted());
        check(detection > 0, "sensor visual nativo do Sheep");
        vision.apply(2);
        int enhanced = Math.max(nativePlayers.getMaxDistanceSorted(), nativePlayers.getMaxDistanceUnsorted());
        check(enhanced == detection * 2, "alcance visual consultado pela IA foi ampliado");
        vision.apply(1);
        check(Math.max(nativePlayers.getMaxDistanceSorted(), nativePlayers.getMaxDistanceUnsorted()) == detection,
            "alcance visual nativo restaurado");
        check(store.getComponent(original, plugin.stats) != null, "NPC registrado antes de descarregar");
        var holder = store.removeEntity(original, RemoveReason.UNLOAD);
        check(holder.getComponent(plugin.stats) != null, "o holder de restauração contém os atributos do mod");
        var victim = store.addEntity(holder, AddReason.LOAD);
        check(victim != null && store.getComponent(victim, plugin.stats) != null,
            "NPC recarregado sem duplicar seu componente");
        var hotbar = store.getComponent(ref, InventoryComponent.Hotbar.getComponentType());
        var utility = store.getComponent(ref, InventoryComponent.Utility.getComponentType());
        var armor = store.getComponent(ref, InventoryComponent.Armor.getComponentType());
        check(HunterEquipment.itemAt(hotbar, (short) 0).getItemId().equals("Weapon_Daggers_Mithril"), "adagas equipadas");
        check(HunterEquipment.itemAt(hotbar, (short) 1).getItemId().equals("Weapon_Shortbow_Adamantite"), "arco equipado");
        check(HunterEquipment.itemAt(utility, (short) 0).getItemId().equals("Weapon_Shield_Mithril"), "escudo equipado");
        for (var slot : com.hypixel.hytale.protocol.ItemArmorSlot.VALUES) {
            check(HunterEquipment.itemAt(armor, (short) slot.ordinal()).getItemId().equals("Armor_Mithril_" + slot.name()),
                "armadura equipada na posição correta " + slot);
        }
        var stats = store.getComponent(ref, EntityStatMap.getComponentType());
        int health = DefaultEntityStatTypes.getHealth();
        double baseHealth = stats.get(health).getMax();
        check(baseHealth > 0, "HP nativo");
        CreatureSystems.updateHealth(store, ref, 2);
        near(stats.get(health).getMax(), baseHealth * 2, "HP de NPC vivo");
        CreatureSystems.updateHealth(store, ref, 1);
        near(stats.get(health).getMax(), baseHealth, "restauração de HP");

        // Use the real world clock and ECS ordering after the fixtures are placed.
        CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute(() -> world.execute(() -> {
            try {
                var state = store.getComponent(ref, plugin.stats);
                check(state != null && state.brain != null, "sistemas do NPC e cérebro executados");
                state.factors = new Expedition.Factors(1, 2, 1, 1, 1, 1, 1);
                var damage = new Damage(new Damage.EntitySource(ref), DamageCause.PHYSICAL, 10);
                DamageSystems.executeDamage(victim, store, damage);
                check(!damage.isCancelled(), "ataque a NPC de outro papel");
                double melee = config.hunter().equipment().tiers().get(HunterEquipment.Tier.MITHRIL).damageMultiplier();
                near(damage.getAmount(), 20 * melee, "dano corporal multiplica pressão e nível da arma");
                var arrow = new Damage(new Damage.EntitySource(ref), DamageCause.PROJECTILE, 7);
                DamageSystems.executeDamage(victim, store, arrow);
                double bow = config.hunter().equipment().tiers().get(HunterEquipment.Tier.ADAMANTITE).damageMultiplier();
                near(arrow.getAmount(), Math.round(14 * bow), "dano à distância usa nível do arco");
                checkLiveConfig(plugin, active, store);
                plugin.applyConfig(plugin.config, config);
                checkChestSeals(plugin, world, chestCell);
            } catch (Throwable problem) {
                fail(problem);
            }
        }));
    }

    private static void checkChestSeals(NomadePlugin plugin, World world, BlockPressure.Cell chestCell) throws Exception {
        var original = plugin.config;
        check(original.blocks().chestSeal().probability() == 0, "selos desativados por padrão");
        check(NomadeConfig.readProfile("{\"blocks\":{\"radius\":7}}").blocks().chestSeal().probability() == 0,
            "perfil antigo recebe selos desativados");
        var document = original.toJson();
        var config = document.getAsJsonObject("blocks").getAsJsonObject("chestSeal");
        config.addProperty("probability", .5);
        config.addProperty("warningSeconds", 3);
        config.addProperty("sealSeconds", 5);
        config.addProperty("cooldownSeconds", 7);
        config.addProperty("unlockSeconds", 1);
        var enabled = NomadeConfig.fromJson(document);
        var rules = enabled.blocks().chestSeal();
        near(rules.chance(0), 0, "sem selo dentro do raio seguro");
        check(rules.chance(1) > .5, "curva de selos independente");

        var chunks = world.getChunkStore();
        var store = chunks.getStore();
        var ref = BlockModule.getBlockEntity(world, chestCell.x(), chestCell.y(), chestCell.z());
        var center = new Vector3d(chestCell.x() + .5, chestCell.y() + .5, chestCell.z() + .5);
        var players = List.of(new Expedition.Participant(null, null, center, 1, 0),
            new Expedition.Participant(null, null, new Vector3d(center).add(.5, 0, 0), 1, 0));
        var seals = plugin.chestSeals;
        plugin.applyConfig(original, enabled);
        long now = System.currentTimeMillis();
        seals.scan(world, players, original.blocks(), now);
        check(store.getComponent(ref, seals.component) == null, "chance zero não cria aviso");
        seals.scan(world, players, enabled.blocks(), now);
        var seal = store.getComponent(ref, seals.component);
        check(seal != null && seal.phase == ChestSeals.Phase.WARNING && seal.deadline == now + 3000,
            "pressões somadas marcam o baú com itens e iniciam o prazo");
        seals.scan(world, players, enabled.blocks(), now + 1000);
        check(seal.deadline == now + 3000, "novo sorteio não reinicia aviso ativo");

        var cleared = seal.clone();
        cleared.advance(now + 1000, false, rules);
        check(cleared.phase == ChestSeals.Phase.COOLDOWN, "esvaziar baú evita o selo");
        var timed = seal.clone();
        timed.advance(now + 2999, true, rules);
        check(timed.phase == ChestSeals.Phase.WARNING, "aviso dura pelo prazo configurado");
        timed.advance(now + 3000, true, rules);
        check(timed.phase == ChestSeals.Phase.SEALED && timed.deadline == now + 8000, "prazo de selo começa após aviso");
        var restored = ChestSeals.Seal.CODEC.decode(ChestSeals.Seal.CODEC.encode(timed));
        check(restored.phase == ChestSeals.Phase.SEALED && restored.deadline == timed.deadline,
            "estado e cronômetro do baú sobrevivem à serialização");
        restored.advance(now + 12000, true, rules);
        check(restored.phase == ChestSeals.Phase.COOLDOWN && restored.deadline == now + 15000,
            "tempo sem carregar o baú não prolonga o selo");
        restored.advance(now + 15000, true, rules);
        check(restored.phase == ChestSeals.Phase.READY, "baú volta a ficar elegível após proteção");
        var items = store.getComponent(ref, ItemContainerBlock.getComponentType()).getItemContainer();
        check(items.getItemStack((short) 0).getQuantity() == 2, "aviso, selo e expiração preservam os itens");

        var actorStore = world.getEntityStore().getStore();
        var actor = EntityStore.REGISTRY.newHolder();
        // Supply the normal game handler with an inert channel so the ECS can tick the fixture.
        var channel = (ChannelConnection) java.lang.reflect.Proxy.newProxyInstance(ChannelConnection.class.getClassLoader(),
            new Class<?>[] {ChannelConnection.class}, (proxy, method, args) ->
                method.getReturnType() == boolean.class ? false : null);
        var messages = new java.util.ArrayList<FormattedMessage>();
        var packets = new GamePacketHandler(channel, new ProtocolVersion(0), null) {
            @Override public String getIdentifier() { return "NomadSealTest"; }
            @Override public ChannelConnection getChannel(com.hypixel.hytale.protocol.NetworkChannel type) { return channel; }
            @Override public boolean writePacket(ToClientPacket packet, boolean noCache) {
                if (packet instanceof ServerMessage message) messages.add(message.message);
                return true;
            }
            @Override public void disconnect(FormattedMessage reason) {}
        };
        var client = new PlayerRef(actor, java.util.UUID.randomUUID(), "NomadSealTest", "pt-BR", packets, new ChunkTracker());
        var avatar = new Player();
        avatar.init(client.getUuid(), client);
        set(avatar, "gameMode", GameMode.Adventure);
        var transform = new TransformComponent(center, new Rotation3f());
        packets.setPlayerRef(client);
        actor.addComponent(PlayerRef.getComponentType(), client);
        actor.addComponent(Player.getComponentType(), avatar);
        actor.addComponent(TransformComponent.getComponentType(), transform);
        actor.addComponent(HeadRotation.getComponentType(), new HeadRotation(new Rotation3f()));
        actor.addComponent(EntityViewer.getComponentType(), new EntityViewer(0, packets));
        actor.addComponent(NetworkId.getComponentType(), new NetworkId(actorStore.getExternalData().takeNextNetworkId()));
        var actorRef = client.addToStore(actorStore);
        var pos = new Vector3i(chestCell.x(), chestCell.y(), chestCell.z());
        var type = BlockType.getAssetMap().getAsset("Furniture_Crude_Chest_Small");
        var useDuringWarning = new UseBlockEvent.Pre(chunks, InteractionType.Use, null, pos, type);
        actorStore.invoke(actorRef, useDuringWarning);
        check(!useDuringWarning.isCancelled(), "jogador sem OP pode abrir durante o aviso");
        check(messages.stream().anyMatch(message -> "server.nomade.chestSeal.warning".equals(message.messageId)
            && message.params.keySet().containsAll(List.of("x", "y", "z", "seconds"))),
            "aviso localizado indica coordenadas e prazo");
        var section = chunks.getChunkSectionReferenceAtBlock(pos.x, pos.y, pos.z);
        BlockOperations.setBlockInteractionState(chunks, section, pos.x, pos.y, pos.z, type, "OpenWindow", true);
        BlockOperations.setBlockInteractionState(chunks, section, pos.x, pos.y, pos.z, type, "CloseWindow", true);
        check(store.getComponent(ref, seals.component) == seal, "abrir e fechar o baú preserva o aviso");

        // Advance the warning immediately, then let the real ECS handle recovery.
        seal.deadline = System.currentTimeMillis();
        var useWhileSealed = new UseBlockEvent.Pre(chunks, InteractionType.Use, null, pos, type);
        actorStore.invoke(actorRef, useWhileSealed);
        check(useWhileSealed.isCancelled() && seal.phase == ChestSeals.Phase.SEALED,
            "interação bloqueia abertura e inicia recuperação");
        var breaking = new BreakBlockEvent(chunks, null, pos, type);
        actorStore.invoke(actorRef, breaking);
        check(breaking.isCancelled(), "jogador não quebra baú durante o selo");
        transform.setPosition(new Vector3d(center).add(5, 0, 0));
        CompletableFuture.delayedExecutor(1200, TimeUnit.MILLISECONDS).execute(() -> world.execute(() -> {
            try {
                check(seal.phase == ChestSeals.Phase.SEALED, "sair do alcance interrompe recuperação");
                transform.setPosition(center);
                actorStore.invoke(actorRef, new UseBlockEvent.Pre(chunks, InteractionType.Use, null, pos, type));
                CompletableFuture.delayedExecutor(1250, TimeUnit.MILLISECONDS).execute(() -> world.execute(() -> {
                    try {
                        check(seal.phase == ChestSeals.Phase.COOLDOWN, "tempo próximo ao baú remove o selo");
                        var nextUse = new UseBlockEvent.Pre(chunks, InteractionType.Use, null, pos, type);
                        actorStore.invoke(actorRef, nextUse);
                        check(!nextUse.isCancelled(), "baú abre após a recuperação");
                        seals.scan(world, players, enabled.blocks(), System.currentTimeMillis());
                        check(seal.phase == ChestSeals.Phase.COOLDOWN, "sorteio não interrompe proteção");
                        check(items.getItemStack((short) 0).getQuantity() == 2, "recuperação preserva inventário");
                        client.removeFromStore();
                        plugin.applyConfig(enabled, original);
                        Files.writeString(Path.of("success"), "NÔMADE OK: rotas, progressão, controles OP, perfis JSON, "
                            + "conversões, baús com aviso, selo, interrupção e recuperação sem perder itens.\n");
                    } catch (Throwable problem) {
                        fail(problem);
                    }
                }));
            } catch (Throwable problem) {
                fail(problem);
            }
        }));
    }

    private static HunterEquipment.Rules checkEquipment(NomadeConfig config) throws Exception {
        var original = config.hunter().equipment();
        var legacyFolder = Files.createTempDirectory("nomade-config-legacy-");
        Files.writeString(legacyFolder.resolve("nomade.json"), "{\"hunter\":{\"intervalSeconds\":57}}");
        var upgraded = NomadeConfig.load(legacyFolder);
        check(upgraded.hunter().intervalSeconds() == 57 && upgraded.hunter().equipment().equals(original),
            "configuração antiga recebe os padrões de equipamento sem perder valores existentes");
        var player = new Expedition.Participant(null, null, new Vector3d(), 1, 1000);
        near(HunterEquipment.pressure(original, config.progression(), player, 0),
            1 + config.progression().distance(1000), "equipamento considera distância do marcador e do spawn");
        near(HunterEquipment.pressure(original, config.progression(), player, config.progression().timeGraceSeconds() + 1800),
            2 + config.progression().distance(1000), "tempo ativo soma à pressão de equipamento");

        var document = config.toJson();
        var settings = document.getAsJsonObject("hunter").getAsJsonObject("equipment");
        for (String chance : List.of("daggers", "bow", "shield", "helmet", "chestplate", "gloves", "leggings")) {
            settings.getAsJsonObject(chance).addProperty("base", 1);
        }
        var tiers = settings.getAsJsonObject("tiers");
        for (var entry : tiers.entrySet()) {
            var tier = entry.getValue().getAsJsonObject();
            boolean crude = entry.getKey().equals("CRUDE");
            boolean mithril = entry.getKey().equals("MITHRIL");
            boolean adamantite = entry.getKey().equals("ADAMANTITE");
            tier.addProperty("swordWeight", crude ? 1 : 0);
            tier.addProperty("daggerWeight", mithril ? 1 : 0);
            tier.addProperty("bowWeight", adamantite ? 1 : 0);
            tier.addProperty("shieldWeight", mithril ? 1 : 0);
            tier.addProperty("armorWeight", mithril ? 1 : 0);
            tier.addProperty("minimumPressure", mithril || adamantite ? 5 : 0);
        }
        var tuned = NomadeConfig.fromJson(document).hunter().equipment();
        var random = new java.util.Random(42);
        var low = HunterEquipment.roll(tuned, 4.99, random);
        check(low.melee().equals("Weapon_Sword_Crude") && low.bow() == null && low.shield() == null && low.armor().isEmpty(),
            "níveis só entram no sorteio após o limite e espada serve de reserva para adagas");
        var high = HunterEquipment.roll(tuned, 5, random);
        check(high.melee().equals("Weapon_Daggers_Mithril") && high.bow().equals("Weapon_Shortbow_Adamantite")
            && high.shield().equals("Weapon_Shield_Mithril") && high.armor().size() == 4, "kit de níveis altos");

        int advanced = 0;
        var fixedRandom = new java.util.Random(49);
        for (int i = 0; i < 120; i++) {
            var initial = HunterEquipment.roll(original, 0, fixedRandom);
            check(!initial.melee().endsWith("Mithril"), "Mithril fica fora do sorteio inicial");
            var late = HunterEquipment.roll(original, 10, fixedRandom);
            if (late.melee().endsWith("Mithril")) advanced++;
        }
        check(advanced > 0 && advanced < 120, "curvas favorecem níveis altos sem eliminar os demais");
        return tuned;
    }

    private static void checkMenu(NomadePlugin plugin, PlayerRef player) throws Exception {
        var permissions = PermissionsModule.get();
        check(!NomadeCommand.isOperator(player.getUuid()), "jogador comum não tem acesso ao menu");
        permissions.addUserToGroup(player.getUuid(), "hytale:Admin");
        check(NomadeCommand.isOperator(player.getUuid()), "acesso de operador");
        var page = new NomadeSettingsPage(player, plugin);
        var commands = new UICommandBuilder();
        var events = new UIEventBuilder();
        page.build(null, commands, events, null);
        check(commands.getCommands().length > 20 && events.getEvents().length == 8, "comandos e ações do menu gerados");
        var selectors = java.util.Arrays.stream(commands.getCommands()).map(command -> command.selector)
            .filter(java.util.Objects::nonNull).toList();
        check(selectors.containsAll(List.of("#Previous.Visible", "#Next.Visible")), "navegação usa seletor aceito pelo cliente");
        check(selectors.stream().noneMatch(selector -> selector.endsWith(".Enabled")), "menu não envia Enabled ao cliente");
        page.handleDataEvent(null, null, """
            {"Action":"preview","View":"0/0"}
            """);
        var previewCommands = new UICommandBuilder();
        var previewEvents = new UIEventBuilder();
        page.build(null, previewCommands, previewEvents, null);
        check(previewEvents.getEvents().length == 4
            && java.util.Arrays.stream(previewCommands.getCommands())
                .anyMatch(command -> "#Result9.Text".equals(command.selector)), "prévia com três controles e retorno");
        page.handleDataEvent(null, null, """
            {"Action":"preview-change","@Beacon":"10000"}
            """);
        page.handleDataEvent(null, null, """
            {"Action":"preview-back"}
            """);
        var original = plugin.config;
        page.handleDataEvent(null, null, """
            {"Action":"section","View":"0/0","@Section":"1","@Field5":"420"}
            """);
        page.handleDataEvent(null, null, """
            {"Action":"save","View":"1/0","@Field1":"0.5"}
            """);
        var edited = plugin.config;
        check(edited.hud().width() == 420 && edited.beacon().speed() == .5,
            "evento Salvar aplica os valores digitados em duas categorias");
        permissions.removeUserFromGroup(player.getUuid(), "hytale:Admin");
        check(!NomadeCommand.isOperator(player.getUuid()), "acesso revogado");
        page.handleDataEvent(null, null, """
            {"Action":"save","View":"1/0","@Field1":"2"}
            """);
        check(plugin.config == edited, "permissão revalidada ao salvar");
        plugin.applyConfig(edited, original);

        var document = plugin.config.toJson();
        var seen = new java.util.HashSet<String>();
        var portuguese = new NomadeText("pt-BR");
        var english = new NomadeText("en-US");
        var form = SettingsForm.sections(document, portuguese);
        check(form.getFirst().title().equals("Mundos e HUD"), "menu em português");
        check(SettingsForm.sections(document, english).getFirst().title().equals("Worlds and HUD"), "menu em inglês");
        check(new NomadeText("fr-FR").get("hud.beacon", "NE · 24 bl").equals("Beacon  NE · 24 bl"),
            "HUD usa inglês quando não há tradução");
        check(portuguese.get("hud.hunterWave", 1.5, 24).contains("1,50"), "HUD usa números do idioma do jogador");
        for (var section : form) {
            for (var field : section.fields()) {
                check(seen.add(field.path()), "campo duplicado " + field.path());
                field.write(document, field.read(document));
            }
        }
        var expected = new java.util.HashSet<String>();
        flatten(plugin.config.toJson(), "", expected);
        check(seen.equals(expected), "todos os campos da configuração estão editáveis");
        check(NomadeConfig.fromJson(document).equals(plugin.config), "round-trip dos campos do menu");
        var heading = form.stream().flatMap(section -> section.fields().stream())
            .filter(field -> field.path().equals("beacon.initialHeading")).findFirst().orElseThrow();
        heading.write(document, "−35,5");
        check(heading.read(document).equals("-35.5"), "rumos negativos usam hífen ASCII");
        var origin = form.stream().flatMap(section -> section.fields().stream())
            .filter(field -> field.path().equals("beacon.origin")).findFirst().orElseThrow();
        origin.write(document, "−12, 120, –32");
        check(origin.read(document).equals("-12.0, 120.0, -32.0"), "coordenadas negativas usam hífen ASCII");
        var radius = form.stream().flatMap(section -> section.fields().stream())
            .filter(field -> field.path().equals("creatures.radius")).findFirst().orElseThrow();
        try {
            radius.write(document, "1.5");
            throw new AssertionError("raio inteiro aceitou fração");
        } catch (IllegalArgumentException expectedError) {
            check(portuguese.error(expectedError).contains("Raio"), "erro de validação identifica o campo");
        }
    }

    private static void checkProfiles(NomadePlugin plugin, PlayerRef player) throws Exception {
        var userData = Path.of("perfil-teste", "UserData").toAbsolutePath();
        var save = userData.resolve("Saves/Mundo-A");
        var otherSave = userData.resolve("Saves/Mundo-B");
        var shared = userData.resolve("NomadeProfiles");
        var first = NomadeProfiles.directory(save.resolve("universe"), save.resolve("mods/KevinAssis_Nomade"));
        var second = NomadeProfiles.directory(otherSave.resolve("universe"), otherSave.resolve("mods/KevinAssis_Nomade"));
        check(first.equals(shared) && second.equals(shared), "mundos solo compartilham o mesmo diretório de perfis");
        var fallback = NomadeProfiles.directory(Path.of("dedicado/universe"), save.resolve("mods/KevinAssis_Nomade"));
        check(fallback.equals(shared), "diretório de dados identifica o save integrado");
        var initial = plugin.config;
        new NomadeProfiles(first).export("Compartilhado", initial, null);
        check(new NomadeProfiles(second).load("Compartilhado").equals(initial), "perfil exportado em A é importável em B");

        var permissions = PermissionsModule.get();
        permissions.addUserToGroup(player.getUuid(), "hytale:Admin");
        var page = new NomadeSettingsPage(player, plugin);
        page.handleDataEvent(null, null, """
            {"Action":"profiles","View":"0/0","@Field5":"421"}
            """);
        var profilesCommands = new UICommandBuilder();
        var profilesEvents = new UIEventBuilder();
        page.build(null, profilesCommands, profilesEvents, null);
        var selectors = java.util.Arrays.stream(profilesCommands.getCommands()).map(command -> command.selector).toList();
        check(selectors.containsAll(List.of("#ProfileList.Entries", "#InputGroup.Visible", "#ConfirmActions.Visible"))
            && profilesEvents.getEvents().length == 7, "comandos e ações da tela de perfis");
        page.handleDataEvent(null, null, """
            {"Action":"export","@ProfileName":"Expedição-1"}
            """);
        var archive = plugin.profiles();
        check(archive.names().containsAll(List.of("Nomade-Easy", "Nomade-Standard", "Nomade-Hard"))
            && archive.load("Nomade-Easy").beacon().speed() == .01, "perfis automáticos");
        check(archive.names().contains("Expedição-1") && archive.load("Expedição-1").hud().width() == 421
            && plugin.config == initial, "exportação inclui rascunho sem aplicar ao mundo");
        page.handleDataEvent(null, null, """
            {"Action":"back","@ProfileName":"Expedição-1"}
            """);
        page.handleDataEvent(null, null, """
            {"Action":"profiles","View":"0/0","@Field5":"486"}
            """);
        page.handleDataEvent(null, null, """
            {"Action":"export","@ProfileName":"Expedição-1"}
            """);
        check(archive.load("Expedição-1").hud().width() == 421, "sobrescrita depende de confirmação");
        page.handleDataEvent(null, null, """
            {"Action":"cancel-overwrite"}
            """);
        check(archive.load("Expedição-1").hud().width() == 421, "cancelar preserva o arquivo");
        page.handleDataEvent(null, null, """
            {"Action":"export","@ProfileName":"Expedição-1"}
            """);
        page.handleDataEvent(null, null, """
            {"Action":"confirm-overwrite"}
            """);
        check(archive.load("Expedição-1").hud().width() == 486, "confirmação substitui o JSON existente");

        var storage = NomadeProfiles.directory(Universe.get().getPath(), plugin.getDataDirectory());
        page.handleDataEvent(null, null, """
            {"Action":"export","@ProfileName":"Expedição-1"}
            """);
        Files.writeString(storage.resolve("Expedição-1.json"), "{\"hud\":{\"width\":510}}");
        page.handleDataEvent(null, null, """
            {"Action":"confirm-overwrite"}
            """);
        check(archive.load("Expedição-1").hud().width() == 510, "substituição detecta arquivo trocado após solicitar confirmação");
        page.handleDataEvent(null, null, """
            {"Action":"import","@ProfileName":"Expedição-1"}
            """);
        var imported = plugin.config;
        check(imported.hud().width() == 510 && NomadeConfig.load(plugin.getDataDirectory()).equals(imported),
            "JSON substituído na biblioteca é aplicado e gravado no mundo");
        Files.writeString(storage.resolve("Invalido.json"), "{\"hud\": null}");
        page.handleDataEvent(null, null, """
            {"Action":"import","@ProfileName":"Invalido"}
            """);
        check(plugin.config == imported, "JSON inválido preserva as configurações ativas");
        try {
            archive.export("../fora", initial, null);
            throw new AssertionError("nome de perfil inválido aceito");
        } catch (IllegalArgumentException expected) {
            check(Files.notExists(storage.resolveSibling("fora.json")), "nome fica restrito à biblioteca");
        }
        permissions.removeUserFromGroup(player.getUuid(), "hytale:Admin");
        page.handleDataEvent(null, null, """
            {"Action":"import","@ProfileName":"Expedição-1"}
            """);
        check(plugin.config == imported, "importação revalida OP");
        plugin.applyConfig(imported, initial);
    }

    private static void flatten(com.google.gson.JsonObject object, String prefix, java.util.Set<String> keys) {
        object.entrySet().forEach(entry -> {
            String path = prefix + entry.getKey();
            if (entry.getValue().isJsonObject()) flatten(entry.getValue().getAsJsonObject(), path + ".", keys);
            else keys.add(path);
        });
    }

    private static void checkLiveConfig(NomadePlugin plugin, Expedition active,
                                        com.hypixel.hytale.component.Store<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> store)
        throws Exception {
        var original = plugin.config;
        var document = original.toJson();
        document.getAsJsonObject("beacon").addProperty("route", "STATIONARY");
        document.getAsJsonObject("blocks").getAsJsonObject("air").addProperty("intervalSeconds", 7);
        document.getAsJsonObject("progression").addProperty("timeGraceSeconds", 0);
        document.getAsJsonObject("progression").addProperty("timeUnitSeconds", 1);
        var next = NomadeConfig.fromJson(document);
        long revision = active.revision();
        plugin.applyConfig(original, next);
        active.tick(0, store, plugin.config);
        check(active.revision() > revision && active.config == next && active.forecast().stationary(), "rota aplicada ao vivo");
        near(active.nextBlock(0), 7, "intervalo novo aplicado ao vivo");
        var point = active.beacon();
        var player = new Vector3d(point.x(), point.y(), point.z());
        set(active, "players", List.of(new Expedition.Participant(null, null, player, 0, 0)));
        check(active.factors(player, false).health() > 1, "pressão nova aplicada ao vivo");
        check(NomadeConfig.load(plugin.getDataDirectory()).equals(next), "configuração do menu persistida");
        try {
            plugin.applyConfig(original, original);
            throw new AssertionError("edição concorrente obsoleta foi aceita");
        } catch (IllegalStateException expected) {
            check(plugin.config == next, "configuração recente preservada");
        }
        document.add("worlds", new com.google.gson.JsonArray());
        plugin.applyConfig(next, NomadeConfig.fromJson(document));
        active.tick(0, store, plugin.config);
        check(!active.enabled() && active.players().isEmpty(), "desativação do mundo ao vivo");
    }

    private static void checkRoutes(NomadeConfig.Beacon settings) {
        var spawn = new NomadeConfig.Origin(10, 240, 20);
        for (var kind : NomadeConfig.Route.values()) {
            var configured = new NomadeConfig.Beacon(kind, settings.speed(), settings.legSeconds(), 0, settings.turnDegrees(),
                settings.safeRadius(), settings.distanceUnit(), null, settings.orbit());
            var route = new BeaconRoute(configured, spawn, 1234);
            var initial = route.initial(0);
            var next = route.advance(initial, 3, 3);
            switch (kind) {
                case STRAIGHT -> {
                    near(next.distance(spawn.x(), spawn.z()), settings.speed() * 3, "linha reta");
                    near(next.x(), spawn.x(), "norte");
                    near(route.forecast(next, 3).inSeconds(), 0, "rumo constante");
                }
                case ZIGZAG, RANDOM_LEGS -> {
                    near(next.distance(spawn.x(), spawn.z()), settings.speed() * 3, "velocidade de " + kind);
                    double length = settings.legSeconds();
                    var turned = route.advance(initial, length + 1, length + 1);
                    check(turned.leg() == 1, "mudança de trecho " + kind);
                    near(turned.phase(), 1, "fase após a virada");
                    near(route.forecast(turned, length + 1).inSeconds(), length - 1, "previsão da virada");
                }
                case STATIONARY -> check(initial.equals(next) && route.forecast(next, 3).stationary(), "rota parada");
                case COMET -> {
                    double period = settings.orbit().periodSeconds();
                    var firstNear = route.initial(0);
                    var nextNear = route.advance(initial, period, period);
                    var laterNear = route.advance(initial, period * 2, period * 2);
                    var firstFar = route.advance(initial, period / 2, period / 2);
                    var laterFar = route.advance(initial, period * 1.5, period * 1.5);
                    near(firstNear.distance(spawn.x(), spawn.z()), settings.orbit().periapsis(), "início do cometa");
                    check(nextNear.distance(spawn.x(), spawn.z()) < laterNear.distance(spawn.x(), spawn.z()),
                        "aproximações do cometa afastam-se do spawn");
                    check(firstFar.distance(spawn.x(), spawn.z()) < laterFar.distance(spawn.x(), spawn.z()),
                        "órbita do cometa se expande");
                    var before = route.advance(initial, 0, period - .01);
                    var after = route.advance(initial, 0, period + .01);
                    check(after.distance(before.x(), before.z()) < .1, "curva contínua entre voltas");
                    near(route.forecast(next, 3).inSeconds(), settings.orbit().previewSeconds() - 3, "previsão do cometa");
                }
            }
        }
        var custom = new NomadeConfig.Beacon(NomadeConfig.Route.STRAIGHT, settings.speed(), settings.legSeconds(),
            0, settings.turnDegrees(), settings.safeRadius(), settings.distanceUnit(), new NomadeConfig.Origin(20, 240, 20),
            settings.orbit());
        var outward = new BeaconRoute(custom, spawn, 1234);
        near(outward.advance(outward.initial(0), 3, 3).distance(spawn.x(), spawn.z()), 10 + settings.speed() * 3,
            "rota reta sai para o lado oposto ao spawn");
    }

    private static void checkProgression(Expedition active) throws Exception {
        var point = active.beacon();
        var nearBeacon = new Vector3d(point.x(), point.y(), point.z());
        var sheltered = new Expedition.Participant(null, null, nearBeacon, active.outside(nearBeacon, point), 0);
        var distant = new Expedition.Participant(null, null, nearBeacon, 0, 2000);
        set(active, "players", List.of(sheltered));
        near(active.factors(nearBeacon, false).health(), 1, "tempo de graça");
        check(!active.hunterEngages(sheltered), "caçador não persegue dentro das duas zonas no início");
        set(active, "players", List.of(distant));
        var distance = active.factors(nearBeacon, false);
        check(distance.health() > 1 && distance.spawn() > 1, "pressão de distância do spawn junto ao beacon");
        check(active.hunterExpected(distant) > active.config.hunter().baseAppearances(), "caçador progride com distância");
        active.setTimeFactors(active.config.progression().timeGraceSeconds() + 3600);
        set(active, "players", List.of(sheltered));
        var age = active.factors(nearBeacon, false);
        check(age.health() > 1 && age.cadence() > 1, "pressão por tempo junto ao beacon");
        check(active.hunterEngages(sheltered), "caçador progride com tempo");
        set(active, "players", List.of(sheltered, distant));
        near(active.factors(nearBeacon, false).health(), age.health() + distance.health() - 1,
            "tempo conta uma vez e distância soma na interseção");
        var odds = BlockPressure.at(active.config.blocks(), active.players(), BlockPressure.Cell.at(nearBeacon));
        for (double chance : odds) near(chance, 0, "tempo e distância do spawn não alteram blocos");
        active.setTimeFactors(active.activeSeconds());
    }

    private static void verifyMarker(Expedition active) {
        var collected = new java.util.ArrayList<MapMarker>();
        active.world.getWorldMapManager().getMarkerProviders().get("nomade").update(active.world, null, new MarkersCollector() {
            @Override public void add(MapMarker marker) { collected.add(marker); }
            @Override public void addIgnoreViewDistance(MapMarker marker) { collected.add(marker); }
            @Override public Predicate<PlayerRef> getPlayerMapFilter() { return player -> true; }
            @Override public boolean isInViewDistance(double x, double z) { return true; }
        });
        check(collected.size() == 1 && "nomade-beacon".equals(collected.getFirst().id), "marcador registrado");
    }

    private static void set(Object owner, String name, Object value) throws ReflectiveOperationException {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private static void near(double got, double expected, String label) {
        check(Math.abs(got - expected) < .0001, label + " esperado " + expected + ", recebido " + got);
    }

    private static void check(boolean success, String label) {
        if (!success) throw new AssertionError(label);
    }

    private static void fail(Throwable problem) {
        try (var writer = new PrintWriter(Files.newBufferedWriter(Path.of("failure")))) {
            problem.printStackTrace(writer);
        } catch (Exception unavailable) {
            throw new IllegalStateException("falha gravando resultado", problem);
        }
    }
}
