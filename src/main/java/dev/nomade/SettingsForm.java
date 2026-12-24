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
import java.util.Map;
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
                    if (INTEGER_FIELDS.contains(key(path))) number.intValueExact();
                    converted = new JsonPrimitive(number);
                }
                put(document, path, converted);
            } catch (ArithmeticException | IllegalArgumentException invalid) {
                throw invalid();
            }
        }

        private IllegalArgumentException invalid() { return new IllegalArgumentException(label + " tem um valor inválido."); }
    }

    private static final List<String> BOOLEAN = List.of("true", "false");
    private static final List<String> INTEGER_FIELDS = List.of("radius", "maxExtrasPerSpawn", "maxExtrasNearby", "maxNearby",
        "offsetX", "offsetY", "width");
    private static final Map<String, String> LABEL = Map.ofEntries(
        Map.entry("worlds", "Mundos ativos"), Map.entry("route", "Rota"), Map.entry("origin", "Origem do marcador"),
        Map.entry("speed", "Velocidade (blocos/s)"), Map.entry("legSeconds", "Duração do trecho (s)"),
        Map.entry("initialHeading", "Rumo inicial (graus)"), Map.entry("turnDegrees", "Desvio do rumo (graus)"),
        Map.entry("safeRadius", "Raio seguro"), Map.entry("distanceUnit", "Unidade de distância (blocos)"),
        Map.entry("periodSeconds", "Duração da volta (s)"), Map.entry("periapsis", "Raio mínimo inicial"),
        Map.entry("apoapsis", "Raio máximo inicial"), Map.entry("growthPerOrbit", "Crescimento da órbita por volta"),
        Map.entry("maxApoapsis", "Limite do raio máximo"), Map.entry("periapsisGrowthFraction", "Fração de crescimento do raio mínimo"),
        Map.entry("previewSeconds", "Intervalo da previsão (s)"), Map.entry("radius", "Raio de influência"),
        Map.entry("health", "HP máximo"), Map.entry("damage", "Dano"), Map.entry("cadence", "Cadência"),
        Map.entry("walk", "Caminhada"), Map.entry("run", "Corrida"), Map.entry("spawn", "Aparições"),
        Map.entry("type", "curva"), Map.entry("rate", "taxa"), Map.entry("cap", "limite"),
        Map.entry("maxExtrasPerSpawn", "Máximo de extras por aparição"), Map.entry("maxExtrasNearby", "Máximo de extras próximos"),
        Map.entry("intervalSeconds", "Intervalo (s)"), Map.entry("baseAppearances", "Média base de aparições"),
        Map.entry("maxNearby", "Limite de caçadores próximos"), Map.entry("enabled", "Ativado"),
        Map.entry("air", "Ar"), Map.entry("water", "Água"), Map.entry("lava", "Lava"),
        Map.entry("chestBias", "Preferência por baús"), Map.entry("workbenchBias", "Preferência por bancadas"),
        Map.entry("probability", "Probabilidade"), Map.entry("distance", "distância"),
        Map.entry("timeGraceSeconds", "Carência de tempo (s)"), Map.entry("timeUnitSeconds", "Unidade de tempo (s)"),
        Map.entry("spawnSafeRadius", "Raio seguro do spawn"), Map.entry("spawnDistanceUnit", "Unidade de distância (blocos)"),
        Map.entry("spawnOrigin", "Referência de spawn"), Map.entry("corner", "Canto do HUD"),
        Map.entry("offsetX", "Margem horizontal do HUD"), Map.entry("offsetY", "Margem vertical do HUD"),
        Map.entry("width", "Largura do HUD"),
        Map.entry("beaconWeight", "Peso da distância ao marcador"), Map.entry("timeWeight", "Peso do tempo ativo"),
        Map.entry("spawnDistanceWeight", "Peso da distância ao spawn"), Map.entry("daggers", "Adagas em vez de espada"),
        Map.entry("bow", "Arco"), Map.entry("shield", "Escudo"), Map.entry("helmet", "Elmo"),
        Map.entry("chestplate", "Peitoral"), Map.entry("gloves", "Luvas"), Map.entry("leggings", "Grevas"),
        Map.entry("base", "chance base"), Map.entry("curve", "curva"), Map.entry("minimumPressure", "Pressão mínima"),
        Map.entry("swordWeight", "Peso para espadas"), Map.entry("daggerWeight", "Peso para adagas"),
        Map.entry("bowWeight", "Peso para arcos"), Map.entry("shieldWeight", "Peso para escudos"),
        Map.entry("armorWeight", "Peso para armaduras"), Map.entry("damageMultiplier", "Multiplicador de dano da arma"),
        Map.entry("CRUDE", "Rústico"), Map.entry("COPPER", "Cobre"), Map.entry("BRONZE", "Bronze"),
        Map.entry("IRON", "Ferro"), Map.entry("THORIUM", "Tório"), Map.entry("COBALT", "Cobalto"),
        Map.entry("ADAMANTITE", "Adamantita"), Map.entry("MITHRIL", "Mithril"));

    private SettingsForm() {}

    static List<Section> sections(JsonObject document) {
        return List.of(section(document, "Mundos e HUD", "worlds", "hud"),
            section(document, "Marcador", "beacon.route", "beacon.speed", "beacon.legSeconds", "beacon.initialHeading",
                "beacon.turnDegrees", "beacon.safeRadius", "beacon.distanceUnit", "beacon.origin"),
            section(document, "Órbita do cometa", "beacon.orbit"),
            section(document, "Criaturas - marcador", "creatures"),
            section(document, "Caçador - marcador", "hunter.enabled", "hunter.health", "hunter.damage",
                "hunter.cadence", "hunter.walk", "hunter.run", "hunter.spawn",
                "hunter.intervalSeconds", "hunter.baseAppearances", "hunter.maxNearby"),
            section(document, "Equipamento - chances", "hunter.equipment.beaconWeight", "hunter.equipment.timeWeight",
                "hunter.equipment.spawnDistanceWeight", "hunter.equipment.daggers", "hunter.equipment.bow",
                "hunter.equipment.shield", "hunter.equipment.helmet", "hunter.equipment.chestplate",
                "hunter.equipment.gloves", "hunter.equipment.leggings"),
            section(document, "Equipamento - rústico e cobre", "hunter.equipment.tiers.CRUDE", "hunter.equipment.tiers.COPPER"),
            section(document, "Equipamento - bronze e ferro", "hunter.equipment.tiers.BRONZE", "hunter.equipment.tiers.IRON"),
            section(document, "Equipamento - tório e cobalto", "hunter.equipment.tiers.THORIUM", "hunter.equipment.tiers.COBALT"),
            section(document, "Equipamento - adamantita e mithril", "hunter.equipment.tiers.ADAMANTITE", "hunter.equipment.tiers.MITHRIL"),
            section(document, "Blocos", "blocks"),
            section(document, "Progressão", "progression.timeGraceSeconds", "progression.timeUnitSeconds",
                "progression.time.enabled", "progression.spawnSafeRadius", "progression.spawnDistanceUnit",
                "progression.spawnOrigin", "progression.fromSpawn.enabled"),
            section(document, "Tempo - criaturas", "progression.time.creatures"),
            section(document, "Tempo - caçador", "progression.time.hunter"),
            section(document, "Distância do spawn - criaturas", "progression.fromSpawn.creatures"),
            section(document, "Distância do spawn - caçador", "progression.fromSpawn.hunter"));
    }

    private static Section section(JsonObject document, String title, String... paths) {
        var fields = new ArrayList<Field>();
        for (var path : paths) collect(fields, get(document, path), path, null);
        return new Section(title, List.copyOf(fields));
    }

    private static void collect(List<Field> fields, JsonElement value, String path, String prefix) {
        String key = key(path);
        String name = LABEL.getOrDefault(key, key);
        String label = prefix == null ? name : prefix + " - " + name;
        if (value.isJsonObject() && !isOrigin(path)) {
            var object = value.getAsJsonObject();
            String group = key.equals("air") || key.equals("water") || key.equals("lava") || key.equals("distance")
                || object.has("base") || object.has("minimumPressure") || object.has("rate") && !key.equals("curve")
                ? label : prefix;
            value.getAsJsonObject().entrySet().forEach(entry ->
                collect(fields, entry.getValue(), path + "." + entry.getKey(), group));
            return;
        }
        var choices = switch (key) {
            case "enabled" -> BOOLEAN;
            case "route" -> names(NomadeConfig.Route.values());
            case "corner" -> names(NomadeConfig.Corner.values());
            case "type" -> names(NomadeConfig.Shape.values());
            default -> List.<String>of();
        };
        if (path.equals("hud.enabled")) label = "Mostrar HUD";
        if (path.equals("progression.time.enabled")) label = "Ativar progressão por tempo";
        if (path.equals("progression.fromSpawn.enabled")) label = "Ativar progressão por distância do spawn";
        String help = switch (key) {
            case "worlds" -> "Separe os nomes internos por vírgula. Vazio desativa o Nômade em todos.";
            case "origin", "spawnOrigin" -> "Use x, y, z. Deixe vazio para seguir o spawn do mundo.";
            case "probability", "periapsisGrowthFraction", "base" -> "Valor entre 0 e 1.";
            case "minimumPressure" -> "Só entra no sorteio quando essa pressão é atingida.";
            case "swordWeight", "daggerWeight", "bowWeight", "shieldWeight", "armorWeight" ->
                "Peso em relação aos outros níveis. Zero retira este nível do sorteio.";
            case "offsetX", "offsetY", "width" -> "Em pixels.";
            case "type" -> "A fórmula define como o efeito cresce.";
            case "rate" -> "Controla a rapidez do crescimento.";
            case "cap" -> "Multiplicador máximo desta fonte.";
            default -> "";
        };
        fields.add(new Field(path, label, help, choices));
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
