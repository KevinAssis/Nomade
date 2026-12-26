package dev.nomade;

import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.entity.entities.player.hud.CustomUIHud;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.ui.Anchor;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

final class NomadeHud extends CustomUIHud {
    static final String KEY = "dev.nomade.hud";
    private static final String[] CARDINAL = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    private static final String[] RELATIVE = {
        "ahead", "aheadRight", "right", "behindRight", "behind", "behindLeft", "left", "aheadLeft"
    };
    private static final String LAYOUT = layout();
    private final NomadeConfig.Hud settings;
    private List<String> last = List.of();

    NomadeHud(PlayerRef player, NomadeConfig.Hud settings) {
        super(player, KEY);
        this.settings = settings;
    }

    boolean matches(NomadeConfig.Hud current) { return settings.equals(current); }

    @Override
    protected void build(UICommandBuilder builder) {
        last = List.of();
        builder.appendInline(null, LAYOUT);
        var anchor = new Anchor();
        anchor.setWidth(Value.of(settings.width()));
        anchor.setHeight(Value.of(219));
        switch (settings.corner()) {
            case TOP_LEFT, TOP_RIGHT -> anchor.setTop(Value.of(settings.offsetY()));
            case BOTTOM_LEFT, BOTTOM_RIGHT -> anchor.setBottom(Value.of(settings.offsetY()));
        }
        switch (settings.corner()) {
            case TOP_LEFT, BOTTOM_LEFT -> anchor.setLeft(Value.of(settings.offsetX()));
            case TOP_RIGHT, BOTTOM_RIGHT -> anchor.setRight(Value.of(settings.offsetX()));
        }
        builder.setObject("#NomadePanel.Anchor", anchor);
    }

    static void refresh(Expedition expedition, Store<EntityStore> store, Expedition.Participant viewer) {
        var player = viewer.ref();
        var manager = viewer.player().getHudManager();
        var hud = manager.getCustomHud(KEY);
        if (!(hud instanceof NomadeHud)) {
            hud = new NomadeHud(player, expedition.config.hud());
            manager.addCustomHud(player, hud);
        }
        var point = expedition.beacon();
        double dx = point.x() - viewer.position().x(), dz = point.z() - viewer.position().z();
        double distance = Math.hypot(dx, dz);
        double angle = Math.atan2(dx, -dz);
        var rotation = store.getComponent(player.getReference(), HeadRotation.getComponentType());
        var text = new NomadeText(player.getLanguage());
        String cardinal = text.get("hud." + CARDINAL[sector(angle)]);
        String relative = rotation == null ? ""
            : text.get("hud.relative." + RELATIVE[sector(angle + rotation.getRotation().yaw())]) + " · ";
        String bearing = distance < 1 ? text.get("hud.arrived")
            : text.get("hud.distance", relative + cardinal, Math.round(distance));
        var ordinary = expedition.factors(viewer.position(), false);
        var hunter = expedition.factors(viewer.position(), true);
        var odds = BlockPressure.at(expedition.config.blocks(), expedition.players(), BlockPressure.Cell.at(viewer.position()));
        var state = expedition.config.hunter();
        double expected = expedition.hunterExpected(viewer.position());
        var forecast = expedition.forecast();
        String direction = text.get("hud." + CARDINAL[sector(Math.toRadians(forecast.heading()))]);
        String course = forecast.stationary() ? text.get("hud.stationary")
            : forecast.inSeconds() == 0 ? text.get("hud.constant", direction)
                : text.get("hud.next", direction, seconds(forecast.inSeconds()));
        var rows = List.of(text.get("hud.beacon", bearing), course,
            text.get("hud.timeSpawn", duration(text, expedition.activeSeconds()), Math.round(viewer.spawnDistance())),
            text.get("hud.creatures", factors(text, ordinary)),
            text.get("hud.spawn", ordinary.spawn()),
            state.enabled() ? text.get("hud.hunter", factors(text, hunter)) : text.get("hud.hunterOff"),
            state.enabled() ? text.get("hud.hunterWave", expected, seconds(expedition.nextHunter())) : "",
            blockLine(text, "air", 0, expedition, odds), blockLine(text, "water", 1, expedition, odds),
            blockLine(text, "lava", 2, expedition, odds));
        ((NomadeHud) hud).write(rows);
    }

    private static String factors(NomadeText text, Expedition.Factors value) {
        return text.get("hud.factors", value.health(), value.damage(), value.cadence(), value.walk(), value.run());
    }

    private static String blockLine(NomadeText text, String block, int index, Expedition expedition, double[] odds) {
        String name = text.get("field." + block);
        if (expedition.config.blocks().conversions().get(index).probability() == 0) return text.get("hud.conversionOff", name);
        return text.get("hud.conversion", name, seconds(expedition.nextBlock(index)),
            odds[BlockPressure.index(index, BlockPressure.Target.COMMON)] * 100,
            odds[BlockPressure.index(index, BlockPressure.Target.CHEST)] * 100,
            odds[BlockPressure.index(index, BlockPressure.Target.BENCH)] * 100);
    }

    private void write(List<String> rows) {
        if (rows.equals(last)) return;
        var commands = new UICommandBuilder();
        for (int i = 0; i < rows.size(); i++) {
            if (last.isEmpty() || !rows.get(i).equals(last.get(i))) commands.set("#NomadeRow" + i + ".Text", rows.get(i));
        }
        update(false, commands);
        last = rows;
    }

    private static String duration(NomadeText text, double elapsed) {
        long minutes = (long) (elapsed / 60);
        return minutes < 60 ? text.get("hud.min", minutes) : text.get("hud.hourMin", minutes / 60, minutes % 60);
    }

    private static int seconds(double seconds) { return (int) Math.ceil(seconds); }
    private static int sector(double radians) { return Math.floorMod((int) Math.round(radians / (Math.PI / 4)), 8); }

    private static String layout() {
        try (var stream = Objects.requireNonNull(NomadeHud.class.getResourceAsStream("/Common/UI/Custom/NomadeHud.ui"))) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
