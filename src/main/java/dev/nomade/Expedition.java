package dev.nomade;

import com.google.gson.Gson;
import com.hypixel.hytale.math.vector.Transform;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.packets.worldmap.MapMarkerIconSize;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.universe.world.worldmap.markers.MapMarkerBuilder;
import com.hypixel.hytale.component.Store;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.UUID;

final class Expedition {
    record Participant(PlayerRef ref, Player player, Vector3dc position, double outside, double spawnDistance) {}
    private record Saved(BeaconRoute.Point point, double activeSeconds, NomadeConfig.Origin worldSpawn) {}
    record Factors(double health, double damage, double cadence, double walk, double run, double spawn, double vision) {
        static final Factors BASE = new Factors(1, 1, 1, 1, 1, 1, 1);

        Factors plus(Factors individual) {
            return new Factors(health + individual.health - 1, damage + individual.damage - 1,
                cadence + individual.cadence - 1, walk + individual.walk - 1, run + individual.run - 1,
                spawn + individual.spawn - 1, vision + individual.vision - 1);
        }
    }
    private static final Gson GSON = new Gson();
    final World world;
    final NomadePlugin plugin;
    NomadeConfig config;
    private volatile boolean enabled;
    private boolean routeChanged;
    private final Path stateFile;
    private final double[] nextBlocks;
    private double time;
    private double nextHud;
    private final HashMap<UUID, Double> hunterAttempts = new HashMap<>();
    private double nextChestSeal;
    private double nextSave = 15;
    private double sampledAt;
    private List<Participant> players = List.of();
    private volatile Saved saved;
    private BeaconRoute route;
    private Factors creatureTime = Factors.BASE;
    private Factors hunterTime = Factors.BASE;
    private long revision;

    Expedition(World world, NomadePlugin plugin) {
        this.world = world;
        this.plugin = plugin;
        config = plugin.config;
        enabled = config.worlds().contains(world.getName());
        stateFile = world.getSavePath().resolve("Nomade-beacon.json");
        nextBlocks = config.blocks().conversions().stream().mapToDouble(NomadeConfig.Conversion::intervalSeconds).toArray();
        nextChestSeal = config.blocks().chestSeal().intervalSeconds();
        saved = load();
        world.getWorldMapManager().addMarkerProvider("nomade", (current, player, collector) -> {
            var point = beacon();
            if (!enabled || point == null) return;
            collector.addIgnoreViewDistance(new MapMarkerBuilder("nomade-beacon", "Coordinate.png",
                new Transform(point.x(), point.y(), point.z())).withIconSize(MapMarkerIconSize.Major)
                .withName(Message.translation("server.nomade.beacon.marker")).build());
        });
    }

    void tick(float dt, Store<EntityStore> store, NomadeConfig next) {
        boolean changed = config != next;
        if (changed) reconfigure(next);
        if (!enabled && !changed) return;
        var online = new ArrayList<Participant>();
        for (var ref : world.getPlayerRefs()) {
            var entity = ref.getReference();
            if (entity == null || !entity.isValid() || entity.getStore() != store) continue;
            var player = store.getComponent(entity, Player.getComponentType());
            var transform = store.getComponent(entity, TransformComponent.getComponentType());
            if (player == null || transform == null || !transform.getPosition().isFinite()) continue;
            if (!enabled || !config.hud().enabled() || player.getGameMode() != GameMode.Adventure
                || hudSettingsChanged(player)) {
                var hud = player.getHudManager();
                if (hud.getCustomHud(NomadeHud.KEY) != null) hud.removeCustomHud(ref, NomadeHud.KEY);
            }
            if (!enabled || player.getGameMode() != GameMode.Adventure
                || store.getComponent(entity, DeathComponent.getComponentType()) != null) continue;
            online.add(new Participant(ref, player, new Vector3d(transform.getPosition()), 0, 0));
        }
        if (online.isEmpty()) {
            if (!players.isEmpty()) revision++;
            players = List.of();
            hunterAttempts.clear();
            return;
        }
        time += dt;
        // Sample positions and advance the route together, including when applying pressure to existing NPCs.
        if (!changed && sampledAt != 0 && time - sampledAt < .25) return;
        double delta = time - sampledAt;
        sampledAt = time;
        advanceRoute(delta, online.getFirst().position);
        var configuredSpawn = config.progression().spawnOrigin();
        var reference = configuredSpawn == null ? saved.worldSpawn : configuredSpawn;
        var point = saved.point;
        players = online.stream().map(player -> new Participant(player.ref, player.player, player.position,
            outside(player.position, point), reference.distance(player.position.x(), player.position.z()))).toList();
        revision++;

        boolean[] due = new boolean[nextBlocks.length];
        boolean any = false;
        var conversions = config.blocks().conversions();
        for (int i = 0; i < due.length; i++) {
            if (time < nextBlocks[i]) continue;
            nextBlocks[i] = time + conversions.get(i).intervalSeconds();
            due[i] = conversions.get(i).probability() > 0;
            any |= due[i];
        }
        if (any) {
            var snapshot = players;
            world.execute(() -> {
                if (plugin.config == next) BlockPressure.apply(world, next.blocks(), snapshot, due);
            });
        }
        var chestSeal = next.blocks().chestSeal();
        if (chestSeal.probability() > 0 && time >= nextChestSeal) {
            nextChestSeal = time + chestSeal.intervalSeconds();
            var snapshot = players;
            world.execute(() -> {
                if (plugin.config == next) plugin.chestSeals.scan(world, snapshot, next.blocks(), System.currentTimeMillis());
            });
        }
        scheduleHunter(store, next);
        if (config.hud().enabled() && time >= nextHud) {
            nextHud = time + .5;
            for (var player : players) NomadeHud.refresh(this, store, player);
        }
        if (time >= nextSave) {
            nextSave = time + 15;
            save();
        }
    }

    boolean enabled() { return enabled; }

    private boolean hudSettingsChanged(Player player) {
        return player.getHudManager().getCustomHud(NomadeHud.KEY) instanceof NomadeHud hud
            && !hud.matches(config.hud());
    }

    private void reconfigure(NomadeConfig next) {
        var previous = config;
        config = next;
        boolean wasEnabled = enabled;
        enabled = next.worlds().contains(world.getName());
        for (int i = 0; i < nextBlocks.length; i++) {
            var oldRule = previous.blocks().conversions().get(i);
            var newRule = next.blocks().conversions().get(i);
            if (!wasEnabled || oldRule.intervalSeconds() != newRule.intervalSeconds()
                || oldRule.probability() == 0 && newRule.probability() > 0) {
                nextBlocks[i] = time + newRule.intervalSeconds();
            }
        }
        var oldSeal = previous.blocks().chestSeal();
        var newSeal = next.blocks().chestSeal();
        if (!wasEnabled || oldSeal.intervalSeconds() != newSeal.intervalSeconds()
            || oldSeal.probability() == 0 && newSeal.probability() > 0) {
            nextChestSeal = time + newSeal.intervalSeconds();
        }
        if (!wasEnabled || !previous.hunter().equals(next.hunter())) hunterAttempts.clear();
        if (!previous.beacon().equals(next.beacon())) route = null;
        routeChanged |= previous.beacon().route() != next.beacon().route()
            || !java.util.Objects.equals(previous.beacon().origin(), next.beacon().origin());
        if (saved != null && saved.worldSpawn != null && routeChanged) {
            var updated = new BeaconRoute(next.beacon(), saved.worldSpawn, world.getWorldConfig().getSeed());
            var point = saved.point;
            var relocated = java.util.Objects.equals(previous.beacon().origin(), next.beacon().origin())
                && next.beacon().route() != NomadeConfig.Route.COMET
                ? new BeaconRoute.Point(point.x(), point.y(), point.z(), 0, 0)
                : updated.initial(saved.activeSeconds);
            saved = new Saved(relocated, saved.activeSeconds, saved.worldSpawn);
            route = updated;
            routeChanged = false;
            save();
        }
        setTimeFactors(activeSeconds());
        nextHud = 0;
        revision++;
        if (wasEnabled && !enabled) save();
    }

    void advanceRoute(double delta, Vector3dc spawnFallback) {
        var current = saved;
        var spawn = current != null && current.worldSpawn != null ? current.worldSpawn : worldSpawn(spawnFallback);
        if (route == null) route = new BeaconRoute(config.beacon(), spawn, world.getWorldConfig().getSeed());
        double elapsed = current == null ? 0 : current.activeSeconds;
        var previous = current == null || routeChanged ? route.initial(elapsed) : current.point;
        routeChanged = false;
        var point = route.advance(previous, delta, elapsed + delta);
        saved = new Saved(point, elapsed + delta, spawn);
        setTimeFactors(elapsed + delta);
    }

    private NomadeConfig.Origin worldSpawn(Vector3dc fallback) {
        var provider = world.getWorldConfig().getSpawnProvider();
        var points = provider == null ? null : provider.getSpawnPoints();
        var start = points == null || points.length == 0 ? fallback : points[0].getPosition();
        return new NomadeConfig.Origin(start.x(), start.y(), start.z());
    }

    double outside(Vector3dc position, BeaconRoute.Point point) {
        return Math.max(0, (point.distance(position.x(), position.z()) - config.beacon().safeRadius())
            / config.beacon().distanceUnit());
    }

    void setTimeFactors(double elapsed) {
        var source = config.progression().time();
        double age = config.progression().age(elapsed);
        creatureTime = source.enabled() ? evaluate(source.creatures(), age) : Factors.BASE;
        hunterTime = source.enabled() ? evaluate(source.hunter(), age) : Factors.BASE;
    }

    Factors factors(Vector3dc center, boolean hunter) {
        var total = Factors.BASE;
        boolean affected = false;
        for (var player : players) {
            if (!inCreatureRange(center, player.position)) continue;
            affected = true;
            total = total.plus(spatialFactors(player, hunter));
        }
        return affected ? total.plus(hunter ? hunterTime : creatureTime) : total;
    }

    private boolean inCreatureRange(Vector3dc center, Vector3dc player) {
        int radius = config.creatures().radius();
        return horizontalSquared(center, player) <= radius * radius;
    }

    Factors spatialFactors(Participant player, boolean hunter) {
        return spatialFactors(config, player.outside, player.spawnDistance, hunter);
    }

    static Factors spatialFactors(NomadeConfig config, double outside, double spawnDistance, boolean hunter) {
        var local = evaluate(hunter ? config.hunter() : config.creatures(), outside);
        var source = config.progression().fromSpawn();
        double distance = config.progression().distance(spawnDistance);
        return source.enabled() ? local.plus(evaluate(hunter ? source.hunter() : source.creatures(), distance)) : local;
    }

    static Factors evaluate(NomadeConfig.Curves profile, double x) {
        if (x <= 0) return Factors.BASE;
        return new Factors(profile.health().at(x), profile.damage().at(x), profile.cadence().at(x),
            profile.walk().at(x), profile.run().at(x), profile.spawn().at(x), profile.vision().at(x));
    }

    static double horizontalSquared(Vector3dc left, Vector3dc right) {
        double x = left.x() - right.x(), z = left.z() - right.z();
        return x * x + z * z;
    }

    boolean hunterEngages(Participant player) {
        return config.hunter().enabled() && (player.outside > 0 || !hunterTime.equals(Factors.BASE)
            || !spatialFactors(player, true).equals(Factors.BASE));
    }

    double hunterExpected(Participant player) {
        if (!hunterEngages(player)) return 0;
        return config.hunter().baseAppearances() * spatialFactors(player, true).plus(hunterTime).spawn;
    }

    double hunterRound(Participant player) {
        return config.hunter().roundSeconds(pressure(config, player.outside, player.spawnDistance, activeSeconds()));
    }

    static double pressure(NomadeConfig config, double outside, double fromSpawn, double elapsed) {
        var progression = config.progression();
        return outside + (progression.fromSpawn().enabled() ? progression.distance(fromSpawn) : 0)
            + (progression.time().enabled() ? progression.age(elapsed) : 0);
    }

    private void scheduleHunter(Store<EntityStore> store, NomadeConfig settings) {
        if (!settings.hunter().enabled() || settings.hunter().maxNearby() == 0) return;
        Participant due = null;
        double oldest = Double.POSITIVE_INFINITY;
        var exposed = new java.util.HashSet<UUID>();
        for (var player : players) {
            double expected = hunterExpected(player);
            if (expected <= 0) continue;
            UUID id = player.ref.getUuid();
            exposed.add(id);
            double interval = hunterAttemptInterval(player, expected);
            double scheduled = hunterAttempts.computeIfAbsent(id, unused -> time + interval);
            scheduled = Math.min(scheduled, time + interval);
            hunterAttempts.put(id, scheduled);
            if (scheduled <= time && scheduled < oldest) {
                oldest = scheduled;
                due = player;
            }
        }
        hunterAttempts.keySet().retainAll(exposed);
        if (due != null) {
            var player = due;
            double expected = hunterExpected(player);
            hunterAttempts.put(player.ref.getUuid(), time + hunterAttemptInterval(player, expected));
            world.execute(() -> {
                if (plugin.config == settings) CreatureSystems.spawnHunter(this, store, player, Math.min(1, expected));
            });
        }
    }

    private double hunterAttemptInterval(Participant player, double expected) {
        return Math.max(.25, hunterRound(player) / Math.max(1, expected));
    }

    List<Participant> players() { return players; }
    BeaconRoute.Point beacon() {
        var state = saved;
        return state == null ? null : state.point;
    }

    double activeSeconds() {
        var state = saved;
        return state == null ? 0 : state.activeSeconds;
    }
    BeaconRoute.Forecast forecast() { return route.forecast(beacon(), activeSeconds()); }
    long revision() { return revision; }
    double nextBlock(int index) { return Math.max(0, nextBlocks[index] - time); }
    double nextHunter(Participant player) {
        return Math.max(0, hunterAttempts.getOrDefault(player.ref.getUuid(), time + hunterAttemptInterval(player, hunterExpected(player))) - time);
    }

    private Saved load() {
        if (!Files.exists(stateFile)) return null;
        try {
            String contents = Files.readString(stateFile);
            var state = GSON.fromJson(contents, Saved.class);
            if (state != null && state.point == null) {
                state = new Saved(GSON.fromJson(contents, BeaconRoute.Point.class), 0, null);
            }
            if (state == null || state.point == null || !state.point.valid()
                || !Double.isFinite(state.activeSeconds) || state.activeSeconds < 0) {
                throw new IllegalArgumentException("Estado inválido");
            }
            if (state.worldSpawn != null) state.worldSpawn.validate("worldSpawn");
            return state;
        } catch (IOException | RuntimeException failure) {
            plugin.getLogger().atWarning().withCause(failure).log("Nômade não conseguiu ler %s", stateFile);
            return null;
        }
    }

    synchronized void save() {
        var state = saved;
        if (state == null) return;
        var temp = stateFile.resolveSibling("Nomade-beacon.tmp");
        try {
            Files.writeString(temp, GSON.toJson(state));
            Files.move(temp, stateFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failure) {
            plugin.getLogger().atWarning().withCause(failure).log("Nômade não conseguiu salvar %s", stateFile);
        }
    }
}
