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
import java.util.Locale;
import java.util.Objects;

final class NomadeHud extends CustomUIHud {
    static final String KEY = "dev.nomade.hud";
    private static final String[] CARDINAL = {"N", "NE", "L", "SE", "S", "SO", "O", "NO"};
    private static final String[] RELATIVE = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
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
        String bearing = distance < 1 ? "Você chegou"
            : (rotation == null ? "" : RELATIVE[sector(angle + rotation.getRotation().yaw())] + " ")
                + CARDINAL[sector(angle)] + " - " + Math.round(distance) + " bl";
        var ordinary = expedition.factors(viewer.position(), false);
        var hunter = expedition.factors(viewer.position(), true);
        var odds = BlockPressure.at(expedition.config.blocks(), expedition.players(), BlockPressure.Cell.at(viewer.position()));
        var state = expedition.config.hunter();
        double expected = expedition.hunterExpected(viewer.position());
        var forecast = expedition.forecast();
        String direction = CARDINAL[sector(Math.toRadians(forecast.heading()))];
        String course = forecast.stationary() ? "Marcador parado"
            : forecast.inSeconds() == 0 ? "Rumo constante  " + direction
                : "Próximo rumo  " + direction + " em " + seconds(forecast.inSeconds());
        var rows = List.of("Ponto atual  " + bearing, course,
            "Tempo  " + duration(expedition.activeSeconds()) + "  -  Distância do spawn  " + Math.round(viewer.spawnDistance()) + " bl",
            "Criaturas  " + factors(ordinary),
            "Aparições naturais  ×" + number(ordinary.spawn()),
            state.enabled() ? "Caçador  " + factors(hunter) : "Caçador desativado",
            state.enabled() ? "Caçadores  " + number(expected) + " por rodada - em " + seconds(expedition.nextHunter()) : "",
            blockLine("Ar", 0, expedition, odds), blockLine("Água", 1, expedition, odds), blockLine("Lava", 2, expedition, odds));
        ((NomadeHud) hud).write(rows);
    }

    private static String factors(Expedition.Factors value) {
        return "HP ×" + number(value.health()) + "  Dano ×" + number(value.damage()) + "  Cad ×" + number(value.cadence())
            + "  And ×" + number(value.walk()) + "  Cor ×" + number(value.run());
    }

    private static String blockLine(String name, int index, Expedition expedition, double[] odds) {
        if (expedition.config.blocks().conversions().get(index).probability() == 0) return name + " desativado";
        return name + " em " + seconds(expedition.nextBlock(index))
            + "  -  bloco " + percent(odds[BlockPressure.index(index, BlockPressure.Target.COMMON)])
            + "  baú " + percent(odds[BlockPressure.index(index, BlockPressure.Target.CHEST)])
            + "  bancada " + percent(odds[BlockPressure.index(index, BlockPressure.Target.BENCH)]);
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

    private static String duration(double elapsed) {
        long minutes = (long) (elapsed / 60);
        return minutes < 60 ? minutes + " min" : minutes / 60 + " h " + minutes % 60 + " min";
    }

    private static String seconds(double seconds) { return (int) Math.ceil(seconds) + " s"; }
    private static String number(double value) { return String.format(Locale.ROOT, "%.2f", value); }
    private static String percent(double value) { return String.format(Locale.ROOT, "%.2f%%", value * 100); }
    private static int sector(double radians) { return Math.floorMod((int) Math.round(radians / (Math.PI / 4)), 8); }

    private static String layout() {
        try (var stream = Objects.requireNonNull(NomadeHud.class.getResourceAsStream("/Common/UI/Custom/NomadeHud.ui"))) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
