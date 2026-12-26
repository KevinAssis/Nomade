package dev.nomade;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

final class SettingsForm {
    private static final int MAX_INPUT = 1024;

    record Section(String title, List<Field> fields) {}
    record Field(String path, String label, String help, List<String> choices) {
        String read(JsonObject document) {
            var value = get(document, path);
            if (value.isJsonNull()) return "";
            if (path.equals("worlds")) {
                var names = new ArrayList<String>();
                for (var name : value.getAsJsonArray()) names.add(name.getAsString());
                return String.join(", ", names);
            }
            if (isOrigin(path)) {
                var point = value.getAsJsonObject();
                return point.get("x") + ", " + point.get("y") + ", " + point.get("z");
            }
            return value.getAsString();
        }

        void write(JsonObject document, String raw) {
            if (raw == null || raw.length() > MAX_INPUT) throw invalid();
            String value = raw.strip();
            try {
                JsonElement converted;
                if (path.equals("worlds")) {
                    var names = new JsonArray();
                    if (!value.isEmpty()) {
                        for (var name : value.split(",", -1)) {
                            if (name.isBlank()) throw invalid();
                            names.add(name.strip());
                        }
                    }
                    converted = names;
                } else if (isOrigin(path)) {
                    converted = origin(value);
                } else if (!choices.isEmpty()) {
                    if (!choices.contains(value)) throw invalid();
                    converted = choices.equals(BOOLEAN) ? new JsonPrimitive(Boolean.parseBoolean(value)) : new JsonPrimitive(value);
                } else {
                    var number = new BigDecimal(asciiMinus(value).replace(',', '.'));
                    if (!Double.isFinite(number.doubleValue())) throw invalid();
                    if (INTEGER_FIELDS.contains(key(path)) || path.equals("blocks.chestSeal.intervalSeconds")) number.intValueExact();
                    converted = new JsonPrimitive(number);
                }
                put(document, path, converted);
            } catch (ArithmeticException | IllegalArgumentException invalid) {
                throw invalid();
            }
        }

        private IllegalArgumentException invalid() { return new NomadeText.Invalid("error.invalidField", label); }
    }

    private static final List<String> BOOLEAN = List.of("true", "false");
    private static final List<String> INTEGER_FIELDS = List.of("radius", "maxExtrasPerSpawn", "maxExtrasNearby", "maxNearby",
        "offsetX", "offsetY", "width", "warningSeconds", "sealSeconds", "unlockSeconds", "cooldownSeconds");

    private SettingsForm() {}

    static List<Section> sections(JsonObject document, NomadeText text) {
        return List.of(section(document, text, "section.worlds", "worlds", "hud"),
            section(document, text, "section.beacon", "beacon.route", "beacon.speed", "beacon.legSeconds", "beacon.initialHeading",
                "beacon.turnDegrees", "beacon.safeRadius", "beacon.distanceUnit", "beacon.origin"),
            section(document, text, "section.orbit", "beacon.orbit"),
            section(document, text, "section.creatures", "creatures"),
            section(document, text, "section.hunter", "hunter.enabled", "hunter.health", "hunter.damage",
                "hunter.cadence", "hunter.walk", "hunter.run", "hunter.spawn", "hunter.vision",
                "hunter.intervalSeconds", "hunter.minimumIntervalSeconds", "hunter.intervalScale",
                "hunter.baseAppearances", "hunter.maxNearby"),
            section(document, text, "section.pursuit", "hunter.pursuit"),
            section(document, text, "section.chances", "hunter.equipment.beaconWeight", "hunter.equipment.timeWeight",
                "hunter.equipment.spawnDistanceWeight", "hunter.equipment.daggers", "hunter.equipment.bow",
                "hunter.equipment.shield", "hunter.equipment.helmet", "hunter.equipment.chestplate",
                "hunter.equipment.gloves", "hunter.equipment.leggings"),
            section(document, text, "section.crudeCopper", "hunter.equipment.tiers.CRUDE", "hunter.equipment.tiers.COPPER"),
            section(document, text, "section.bronzeIron", "hunter.equipment.tiers.BRONZE", "hunter.equipment.tiers.IRON"),
            section(document, text, "section.thoriumCobalt", "hunter.equipment.tiers.THORIUM", "hunter.equipment.tiers.COBALT"),
            section(document, text, "section.adamantiteMithril", "hunter.equipment.tiers.ADAMANTITE", "hunter.equipment.tiers.MITHRIL"),
            section(document, text, "section.blocks", "blocks.radius", "blocks.workbenchBias",
                "blocks.air", "blocks.water", "blocks.lava"),
            section(document, text, "section.chestSeal", "blocks.chestSeal"),
            section(document, text, "section.progression", "progression.timeGraceSeconds", "progression.timeUnitSeconds",
                "progression.time.enabled", "progression.spawnSafeRadius", "progression.spawnDistanceUnit",
                "progression.spawnOrigin", "progression.fromSpawn.enabled"),
            section(document, text, "section.timeCreatures", "progression.time.creatures"),
            section(document, text, "section.timeHunter", "progression.time.hunter"),
            section(document, text, "section.distanceCreatures", "progression.fromSpawn.creatures"),
            section(document, text, "section.distanceHunter", "progression.fromSpawn.hunter"));
    }

    private static Section section(JsonObject document, NomadeText text, String title, String... paths) {
        var fields = new ArrayList<Field>();
        for (var path : paths) collect(text, fields, get(document, path), path, null);
        return new Section(text.get(title), List.copyOf(fields));
    }

    private static void collect(NomadeText text, List<Field> fields, JsonElement value, String path, String prefix) {
        String key = key(path);
        String name = value.isJsonObject() && !isOrigin(path) && !labelsGroup(key, value.getAsJsonObject())
            ? key : text.get("field." + key);
        String label = prefix == null ? name : prefix + " - " + name;
        if (value.isJsonObject() && !isOrigin(path)) {
            var object = value.getAsJsonObject();
            String group = labelsGroup(key, object) ? label : prefix;
            object.entrySet().forEach(entry ->
                collect(text, fields, entry.getValue(), path + "." + entry.getKey(), group));
            return;
        }
        var choices = switch (key) {
            case "enabled" -> BOOLEAN;
            case "route" -> names(NomadeConfig.Route.values());
            case "corner" -> names(NomadeConfig.Corner.values());
            case "type" -> names(NomadeConfig.Shape.values());
            default -> List.<String>of();
        };
        if (path.equals("hud.enabled")) label = text.get("field.showHud");
        if (path.equals("progression.time.enabled")) label = text.get("field.timeEnabled");
        if (path.equals("progression.fromSpawn.enabled")) label = text.get("field.spawnEnabled");
        String help = switch (key) {
            case "worlds" -> text.get("help.worlds");
            case "origin", "spawnOrigin" -> text.get("help.origin");
            case "legSeconds" -> text.get("help.legSeconds");
            case "speed" -> text.get("help.speed");
            case "maxNearby" -> text.get("help.maxNearby");
            case "minimumBeaconDistance" -> text.get("help.minimumBeaconDistance");
            case "intervalSeconds" -> text.get(path.equals("hunter.intervalSeconds") ? "help.hunterInterval" : "help.intervalSeconds");
            case "minimumIntervalSeconds" -> text.get("help.minimumIntervalSeconds");
            case "safeRadius", "distanceUnit", "radius", "initialHeading", "turnDegrees", "warningSeconds",
                "sealSeconds", "unlockSeconds", "cooldownSeconds", "baseAppearances", "timeGraceSeconds",
                "timeUnitSeconds", "spawnSafeRadius", "spawnDistanceUnit", "periodSeconds", "periapsis", "apoapsis",
                "growthPerOrbit", "maxApoapsis", "previewSeconds", "maxExtrasPerSpawn", "maxExtrasNearby",
                "beaconWeight", "timeWeight", "spawnDistanceWeight", "damageMultiplier" -> text.get("help." + key);
            case "route", "corner", "enabled" -> text.get("help." + key);
            case "probability" -> text.get(path.equals("blocks.chestSeal.probability") ? "help.chestSealProbability" : "help.fraction");
            case "base" -> text.get(switch (path) {
                case "hunter.pursuit.coordinates.base" -> "help.huntCoordinates";
                case "hunter.pursuit.breakBlocks.base" -> "help.huntBreakBlocks";
                default -> "help.fraction";
            });
            case "periapsisGrowthFraction" -> text.get("help.fraction");
            case "minimumPressure" -> text.get("help.minimumPressure");
            case "swordWeight", "daggerWeight", "bowWeight", "shieldWeight", "armorWeight" ->
                text.get("help.weight");
            case "offsetX", "offsetY", "width" -> text.get("help.pixels");
            case "type" -> text.get("help.type");
            case "rate" -> text.get("help.rate");
            case "cap" -> text.get("help.cap");
            default -> "";
        };
        fields.add(new Field(path, label, help, choices));
    }

    private static boolean labelsGroup(String key, JsonObject object) {
        return key.equals("air") || key.equals("water") || key.equals("lava") || key.equals("distance")
            || object.has("base") || object.has("minimumPressure") || object.has("rate") && !key.equals("curve");
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).collect(Collectors.toUnmodifiableList());
    }

    private static String key(String path) { return path.substring(path.lastIndexOf('.') + 1); }

    private static boolean isOrigin(String path) { return path.equals("beacon.origin") || path.equals("progression.spawnOrigin"); }

    private static String asciiMinus(String value) {
        return value.replace('−', '-').replace('–', '-').replace('—', '-');
    }

    private static JsonElement origin(String value) {
        if (value.isEmpty()) return JsonNull.INSTANCE;
        var coordinates = value.split(",", -1);
        if (coordinates.length != 3) throw new IllegalArgumentException();
        var result = new JsonObject();
        var axes = List.of("x", "y", "z");
        for (int i = 0; i < coordinates.length; i++) {
            double coordinate = Double.parseDouble(asciiMinus(coordinates[i].strip()));
            if (!Double.isFinite(coordinate)) throw new IllegalArgumentException();
            result.addProperty(axes.get(i), coordinate);
        }
        return result;
    }

    private static JsonElement get(JsonObject document, String path) {
        JsonElement value = document;
        for (var part : path.split("\\.")) value = value.getAsJsonObject().get(part);
        return value;
    }

    private static void put(JsonObject document, String path, JsonElement value) {
        int last = path.lastIndexOf('.');
        var target = last == -1 ? document : get(document, path.substring(0, last)).getAsJsonObject();
        target.add(key(path), value);
    }
}
