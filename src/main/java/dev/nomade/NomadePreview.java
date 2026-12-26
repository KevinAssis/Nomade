package dev.nomade;

import java.util.ArrayList;
import java.util.List;

final class NomadePreview {
    static final List<Integer> SAMPLES = List.of(0, 10, 100, 200, 300, 500, 750, 1000, 1500, 2000, 3000, 4000, 5000, 10000);

    private NomadePreview() {}

    static List<String> lines(NomadeConfig config, NomadeText text, int beacon, int spawn, int minutes) {
        var progression = config.progression();
        double outside = Math.max(0, (beacon - config.beacon().safeRadius()) / config.beacon().distanceUnit());
        double elapsed = minutes * 60.0;
        var natural = factors(config, outside, spawn, elapsed, false);
        var hunter = factors(config, outside, spawn, elapsed, true);
        boolean exposed = outside > 0 || !hunter.equals(Expedition.Factors.BASE);
        double pressure = Expedition.pressure(config, outside, spawn, elapsed);
        double hunt = config.hunter().pursuit().pressure(beacon, config.beacon());

        var rows = new ArrayList<String>();
        rows.addAll(NomadeHud.statLines(text, "creatures", natural));
        if (config.hunter().enabled()) {
            rows.addAll(NomadeHud.statLines(text, "hunter", hunter));
            rows.add(text.get("hud.hunterRound", NomadeHud.number(text, exposed && config.hunter().maxNearby() != 0 ? config.hunter().baseAppearances() * hunter.spawn() : 0),
                text.format("%.1f", config.hunter().roundSeconds(pressure))));
            rows.add(text.get("preview.pursuit", config.hunter().pursuit().coordinateChance(hunt) * 100,
                config.hunter().pursuit().breakChance(hunt) * 100));
        } else {
            rows.add(text.get("hud.hunterOff"));
            rows.addAll(List.of("", "", "", ""));
        }
        rows.add(text.get("preview.terrain", config.blocks().air().chance(outside, 1) * 100,
            config.blocks().water().chance(outside, 1) * 100, config.blocks().lava().chance(outside, 1) * 100));
        rows.add(text.get("hud.chestSeal", config.blocks().chestSeal().chance(outside) * 100));
        return rows;
    }

    private static Expedition.Factors factors(NomadeConfig config, double outside, double spawn, double elapsed, boolean hunter) {
        var source = config.progression().time();
        var spatial = Expedition.spatialFactors(config, outside, spawn, hunter);
        return source.enabled()
            ? spatial.plus(Expedition.evaluate(hunter ? source.hunter() : source.creatures(), config.progression().age(elapsed)))
            : spatial;
    }
}
