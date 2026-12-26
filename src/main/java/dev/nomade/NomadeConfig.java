package dev.nomade;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;

record NomadeConfig(List<String> worlds, Beacon beacon, Creatures creatures, Hunter hunter,
                    Progression progression, Blocks blocks, Hud hud) {
    enum Shape { CONSTANT, AFFINE, EXPONENTIAL, QUADRATIC, LOGARITHMIC, SATURATING }

    private static final double MAX_MULTIPLIER = Float.MAX_VALUE;

    record Curve(Shape type, double rate, double cap) {
        double at(double distance) {
            if (rate == 0 || distance <= 0) return 1;
            double x = rate * distance;
            return Math.min(cap == 0 ? MAX_MULTIPLIER : cap, switch (type) {
                case CONSTANT -> 1;
                case AFFINE -> 1 + x;
                case EXPONENTIAL -> Math.exp(x);
                case QUADRATIC -> 1 + x * x;
                case LOGARITHMIC -> 1 + Math.log1p(x);
                case SATURATING -> 1 + ((cap == 0 ? 2 : cap) - 1) * -Math.expm1(-x);
            });
        }

        void validate() {
            Objects.requireNonNull(type, "Tipo de curva inválido.");
            range("rate", rate, 0, 100);
            if (cap != 0) range("cap", cap, 1, MAX_MULTIPLIER);
        }
    }

    record Origin(double x, double y, double z) {
        void validate(String name) {
            range(name + ".x", x, -30000000, 30000000);
            range(name + ".y", y, -30000000, 30000000);
            range(name + ".z", z, -30000000, 30000000);
        }

        double distance(double otherX, double otherZ) { return Math.hypot(x - otherX, z - otherZ); }
    }

    enum Route { STRAIGHT, COMET, ZIGZAG, RANDOM_LEGS, STATIONARY }

    record Orbit(double periodSeconds, double periapsis, double apoapsis, double growthPerOrbit, double maxApoapsis,
                 double periapsisGrowthFraction, double previewSeconds) {}

    record Beacon(Route route, double speed, double legSeconds, double initialHeading, double turnDegrees, double safeRadius,
                  double distanceUnit, Origin origin, Orbit orbit) {}

    interface Curves {
        Curve health();
        Curve damage();
        Curve cadence();
        Curve walk();
        Curve run();
        Curve spawn();
        Curve vision();

        default void validateCurves() {
            List.of(health(), damage(), cadence(), walk(), run(), spawn(), vision()).forEach(Curve::validate);
        }
    }

    record Creatures(int radius, Curve health, Curve damage, Curve cadence, Curve walk, Curve run, Curve spawn, Curve vision,
                     int maxExtrasPerSpawn, int maxExtrasNearby) implements Curves {}
    record Hunter(boolean enabled, Curve health, Curve damage, Curve cadence, Curve walk, Curve run, Curve spawn,
                  Curve vision, double intervalSeconds, double minimumIntervalSeconds, Curve intervalScale,
                  double baseAppearances, int maxNearby, HunterEquipment.Rules equipment, Pursuit pursuit) implements Curves {
        double roundSeconds(double pressure) {
            return Math.max(minimumIntervalSeconds, intervalSeconds / intervalScale.at(pressure));
        }
    }

    record Pursuit(double minimumBeaconDistance, HunterEquipment.Chance coordinates, HunterEquipment.Chance breakBlocks) {
        double pressure(double beaconDistance, Beacon beacon) {
            return beaconDistance <= Math.max(minimumBeaconDistance, beacon.safeRadius) ? -1
                : (beaconDistance - Math.max(minimumBeaconDistance, beacon.safeRadius)) / beacon.distanceUnit;
        }

        double coordinateChance(double pressure) { return pressure < 0 ? 0 : coordinates.at(pressure); }
        double breakChance(double pressure) { return pressure < 0 ? 0 : breakBlocks.at(pressure); }
    }

    record Profile(Curve health, Curve damage, Curve cadence, Curve walk, Curve run, Curve spawn, Curve vision) implements Curves {}
    record Source(boolean enabled, Profile creatures, Profile hunter) {}
    record Progression(double timeGraceSeconds, double timeUnitSeconds, double spawnSafeRadius, double spawnDistanceUnit,
                       Origin spawnOrigin, Source time, Source fromSpawn) {
        double age(double elapsed) { return Math.max(0, elapsed - timeGraceSeconds) / timeUnitSeconds; }
        double distance(double blocks) { return Math.max(0, blocks - spawnSafeRadius) / spawnDistanceUnit; }

        void validate() {
            range("progression.timeGraceSeconds", timeGraceSeconds, 0, 31536000);
            range("progression.timeUnitSeconds", timeUnitSeconds, 1, 31536000);
            range("progression.spawnSafeRadius", spawnSafeRadius, 0, 30000000);
            range("progression.spawnDistanceUnit", spawnDistanceUnit, 1, 30000000);
            if (spawnOrigin != null) spawnOrigin.validate("progression.spawnOrigin");
            for (var source : List.of(time, fromSpawn)) {
                source.creatures.validateCurves();
                source.hunter.validateCurves();
            }
        }
    }

    record Conversion(double intervalSeconds, double probability, Curve distance) {
        double chance(double outside, double bias) {
            return outside <= 0 ? 0 : Math.min(1, probability * distance.at(outside) * bias);
        }
    }
    record ChestSeal(int intervalSeconds, double probability, Curve distance, int warningSeconds, int sealSeconds,
                     int unlockSeconds, int cooldownSeconds) {
        double chance(double outside) {
            return outside <= 0 ? 0 : Math.min(1, probability * distance.at(outside));
        }

        void validate() {
            range("chestSeal.intervalSeconds", intervalSeconds, 1, 86400);
            range("chestSeal.probability", probability, 0, 1);
            range("chestSeal.warningSeconds", warningSeconds, 1, 86400);
            range("chestSeal.sealSeconds", sealSeconds, 1, 86400);
            range("chestSeal.unlockSeconds", unlockSeconds, 1, 86400);
            range("chestSeal.cooldownSeconds", cooldownSeconds, 1, 86400);
            distance.validate();
        }
    }

    record Blocks(int radius, Curve workbenchBias, Conversion air, Conversion water, Conversion lava,
                  ChestSeal chestSeal) {
        List<Conversion> conversions() { return List.of(air, water, lava); }
    }
    enum Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }
    record Hud(boolean enabled, Corner corner, int offsetX, int offsetY, int width) {}

    private static final Gson GSON = new GsonBuilder().serializeNulls().setPrettyPrinting().create();

    static NomadeConfig load(Path directory) throws IOException {
        Files.createDirectories(directory);
        var path = directory.resolve("nomade.json");
        String defaults = defaults();
        if (Files.notExists(path)) Files.writeString(path, defaults);
        return mergeWithDefaults(defaults, JsonParser.parseString(Files.readString(path)).getAsJsonObject());
    }

    static NomadeConfig readProfile(String json) throws IOException {
        try {
            var document = JsonParser.parseString(json).getAsJsonObject();
            var baseline = JsonParser.parseString(defaults()).getAsJsonObject();
            if (document.keySet().stream().noneMatch(baseline::has)) {
                throw new NomadeText.Invalid("error.empty");
            }
            merge(baseline, document);
            return fromJson(baseline);
        } catch (JsonParseException | IllegalStateException | NullPointerException invalid) {
            throw new NomadeText.Invalid(invalid, "error.invalidJson");
        }
    }

    private static NomadeConfig mergeWithDefaults(String defaults, JsonObject overrides) {
        var baseline = JsonParser.parseString(defaults).getAsJsonObject();
        merge(baseline, overrides);
        return fromJson(baseline);
    }

    private static String defaults() throws IOException {
        try (var stream = Objects.requireNonNull(NomadeConfig.class.getResourceAsStream("/nomade-defaults.json"))) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    JsonObject toJson() {
        return GSON.toJsonTree(this).getAsJsonObject();
    }

    static NomadeConfig fromJson(JsonObject json) {
        var result = GSON.fromJson(json, NomadeConfig.class);
        result.validate();
        return result;
    }

    String asFile() { return GSON.toJson(this) + System.lineSeparator(); }

    void save(Path directory) throws IOException {
        var temp = Files.createTempFile(directory, "nomade-", ".tmp");
        try {
            Files.writeString(temp, asFile());
            Files.move(temp, directory.resolve("nomade.json"), StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void merge(JsonObject defaults, JsonObject overrides) {
        for (var entry : overrides.entrySet()) {
            JsonElement base = defaults.get(entry.getKey());
            if (base != null && base.isJsonObject() && entry.getValue().isJsonObject()) {
                merge(base.getAsJsonObject(), entry.getValue().getAsJsonObject());
            } else {
                defaults.add(entry.getKey(), entry.getValue());
            }
        }
    }

    private void validate() {
        if (worlds == null || worlds.stream().anyMatch(name -> name == null || name.isBlank())) {
            throw new NomadeText.Invalid("error.worlds");
        }
        Objects.requireNonNull(beacon.route, "Modo de rota inválido.");
        range("beacon.speed", beacon.speed, 0, 50);
        range("beacon.legSeconds", beacon.legSeconds, 1, 86400);
        range("beacon.initialHeading", beacon.initialHeading, -360, 360);
        range("beacon.turnDegrees", beacon.turnDegrees, 0, 85);
        range("beacon.safeRadius", beacon.safeRadius, 0, 10000);
        range("beacon.distanceUnit", beacon.distanceUnit, 1, 10000);
        if (beacon.origin != null) beacon.origin.validate("beacon.origin");
        var orbit = beacon.orbit;
        range("orbit.periodSeconds", orbit.periodSeconds, 20, 86400);
        range("orbit.apoapsis", orbit.apoapsis, 1, 30000000);
        range("orbit.periapsis", orbit.periapsis, 0, orbit.apoapsis);
        range("orbit.maxApoapsis", orbit.maxApoapsis, orbit.apoapsis, 30000000);
        range("orbit.growthPerOrbit", orbit.growthPerOrbit, 0, 30000000);
        range("orbit.periapsisGrowthFraction", orbit.periapsisGrowthFraction, 0, 1);
        range("orbit.previewSeconds", orbit.previewSeconds, 1, orbit.periodSeconds / 2);
        progression.validate();
        range("creatures.radius", creatures.radius, 1, 128);
        range("creatures.maxExtrasPerSpawn", creatures.maxExtrasPerSpawn, 0, 24);
        range("creatures.maxExtrasNearby", creatures.maxExtrasNearby, 0, 100);
        range("hunter.intervalSeconds", hunter.intervalSeconds, 1, 86400);
        range("hunter.baseAppearances", hunter.baseAppearances, 0, 25);
        range("hunter.maxNearby", hunter.maxNearby, -1, 100);
        range("hunter.minimumIntervalSeconds", hunter.minimumIntervalSeconds, 1, hunter.intervalSeconds);
        hunter.intervalScale.validate();
        range("hunter.pursuit.minimumBeaconDistance", hunter.pursuit.minimumBeaconDistance, 0, 30000000);
        hunter.pursuit.coordinates.validate("hunter.pursuit.coordinates.base");
        hunter.pursuit.breakBlocks.validate("hunter.pursuit.breakBlocks.base");
        range("blocks.radius", blocks.radius, 1, 16);
        creatures.validateCurves();
        hunter.validateCurves();
        hunter.equipment.validate();
        blocks.workbenchBias.validate();
        blocks.chestSeal.validate();
        for (var target : blocks.conversions()) {
            range("intervalSeconds", target.intervalSeconds, 1, 86400);
            range("probability", target.probability, 0, 1);
            target.distance.validate();
        }
        Objects.requireNonNull(hud.corner, "Canto de HUD inválido.");
        range("hud.offsetX", hud.offsetX, 0, 2000);
        range("hud.offsetY", hud.offsetY, 0, 2000);
        range("hud.width", hud.width, 280, 900);
    }

    static void range(String name, double value, double min, double max) {
        if (!Double.isFinite(value) || value < min || value > max) {
            throw new NomadeText.Invalid("error.range", name, min, max);
        }
    }
}
