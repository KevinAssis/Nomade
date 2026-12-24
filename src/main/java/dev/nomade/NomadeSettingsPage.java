package dev.nomade;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.DropdownEntryInfo;
import com.hypixel.hytale.server.core.ui.LocalizableString;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;

final class NomadeSettingsPage extends InteractiveCustomUIPage<NomadeSettingsPage.Action> {
    private static final int ROWS = 8;
    private static final String LAYOUT = "NomadeSettings.ui";
    private static final String ROW = "NomadeSettingRow.ui";

    static final class Action {
        static final BuilderCodec<Action> CODEC = codec();
        String action;
        String view;
        String section;
        final String[] values = new String[ROWS];

        private static BuilderCodec<Action> codec() {
            var builder = BuilderCodec.builder(Action.class, Action::new);
            builder.append(new KeyedCodec<>("Action", Codec.STRING), (data, value) -> data.action = value, data -> data.action).add();
            builder.append(new KeyedCodec<>("View", Codec.STRING), (data, value) -> data.view = value, data -> data.view).add();
            builder.append(new KeyedCodec<>("@Section", Codec.STRING), (data, value) -> data.section = value, data -> data.section).add();
            for (int i = 0; i < ROWS; i++) {
                int row = i;
                builder.append(new KeyedCodec<>("@Field" + row, Codec.STRING),
                    (data, value) -> data.values[row] = value, data -> data.values[row]).add();
            }
            return builder.build();
        }
    }

    private final NomadePlugin plugin;
    private NomadeConfig opened;
    private List<SettingsForm.Section> sections;
    private final HashMap<String, String> edits = new HashMap<>();
    private int section;
    private int page;
    private String status = "";

    NomadeSettingsPage(PlayerRef player, NomadePlugin plugin) {
        super(player, CustomPageLifetime.CanDismiss, Action.CODEC);
        this.plugin = plugin;
        reload();
    }

    private void reload() {
        opened = plugin.config;
        sections = SettingsForm.sections(opened.toJson());
        edits.clear();
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder commands, UIEventBuilder events, Store<EntityStore> store) {
        commands.append(LAYOUT);
        var entries = new java.util.ArrayList<DropdownEntryInfo>();
        for (int i = 0; i < sections.size(); i++) entries.add(option(sections.get(i).title(), Integer.toString(i)));
        commands.set("#Section.Entries", entries);
        commands.set("#Section.Value", Integer.toString(section));
        commands.set("#Heading.Text", sections.get(section).title());
        commands.set("#Page.Text", (page + 1) + " / " + pageCount());
        commands.set("#Previous.Visible", page > 0);
        commands.set("#Next.Visible", page + 1 < pageCount());
        commands.set("#Status.Text", status);

        var document = opened.toJson();
        var fields = visibleFields();
        for (int i = 0; i < fields.size(); i++) {
            var field = fields.get(i);
            var selector = row(i);
            commands.append("#Fields", ROW);
            commands.set(selector + " #Title.Text", field.label());
            commands.set(selector + " #Help.Text", field.help());
            boolean select = !field.choices().isEmpty();
            commands.set(selector + " #Text.Visible", !select);
            commands.set(selector + " #Choice.Visible", select);
            if (select) {
                commands.set(selector + " #Choice.Entries",
                    field.choices().stream().map(value -> option(choiceName(value), value)).toList());
            }
            commands.set(input(i, field), edits.getOrDefault(field.path(), field.read(document)));
        }
        var switchSection = binding("section").put("@Section", "#Section.Value");
        events.addEventBinding(CustomUIEventBindingType.ValueChanged, "#Section", switchSection, false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Previous", binding("previous"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Next", binding("next"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Save", binding("save"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Reload", EventData.of("Action", "reload"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Close", EventData.of("Action", "close"));
    }

    private static String row(int index) { return "#Fields[" + index + "]"; }

    private static String input(int index, SettingsForm.Field field) {
        return row(index) + (field.choices().isEmpty() ? " #Text.Value" : " #Choice.Value");
    }

    private EventData binding(String action) {
        var data = EventData.of("Action", action).put("View", view());
        var fields = visibleFields();
        for (int i = 0; i < fields.size(); i++) data.put("@Field" + i, input(i, fields.get(i)));
        return data;
    }

    private String view() { return section + "/" + page; }

    private int pageCount() { return Math.ceilDiv(sections.get(section).fields().size(), ROWS); }

    private List<SettingsForm.Field> visibleFields() {
        var fields = sections.get(section).fields();
        return fields.subList(page * ROWS, Math.min(fields.size(), (page + 1) * ROWS));
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Action data) {
        if (!NomadeCommand.isOperator(playerRef.getUuid()) || "close".equals(data.action)) {
            close();
            return;
        }
        if ("reload".equals(data.action)) {
            reload();
            status = "Valores atuais recarregados.";
        } else if (view().equals(data.view) && data.action != null) {
            var fields = visibleFields();
            for (int i = 0; i < fields.size(); i++) {
                if (data.values[i] != null && data.values[i].length() <= 1024) edits.put(fields.get(i).path(), data.values[i]);
            }
            switch (data.action) {
                case "section" -> select(data.section);
                case "previous" -> page = Math.max(0, page - 1);
                case "next" -> page = Math.min(pageCount() - 1, page + 1);
                case "save" -> save();
                default -> { }
            }
        }
        rebuild();
    }

    private void select(String value) {
        try {
            int next = Integer.parseInt(value);
            if (next >= 0 && next < sections.size() && next != section) {
                section = next;
                page = 0;
            }
        } catch (NumberFormatException ignored) {
            // Ignore an invalid category sent by the client.
        }
    }

    private void save() {
        var document = opened.toJson();
        try {
            for (var group : sections) {
                for (var field : group.fields()) {
                    if (edits.containsKey(field.path())) field.write(document, edits.get(field.path()));
                }
            }
            plugin.applyConfig(opened, NomadeConfig.fromJson(document));
            reload();
            status = "Configurações salvas e aplicadas.";
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            status = invalid.getMessage();
        } catch (IOException failure) {
            plugin.getLogger().atWarning().withCause(failure).log("Falha ao salvar as configurações do Nômade");
            status = "Não foi possível gravar nomade.json. As configurações em uso foram preservadas.";
        }
    }

    private static DropdownEntryInfo option(String label, String value) {
        return new DropdownEntryInfo(LocalizableString.fromString(label), value);
    }

    private static String choiceName(String value) {
        return switch (value) {
            case "true" -> "Sim";
            case "false" -> "Não";
            case "STRAIGHT" -> "Linha reta";
            case "COMET" -> "Cometa";
            case "ZIGZAG" -> "Zigue-zague";
            case "RANDOM_LEGS" -> "Trechos sorteados";
            case "STATIONARY" -> "Ponto fixo";
            case "TOP_LEFT" -> "Superior esquerdo";
            case "TOP_RIGHT" -> "Superior direito";
            case "BOTTOM_LEFT" -> "Inferior esquerdo";
            case "BOTTOM_RIGHT" -> "Inferior direito";
            case "CONSTANT" -> "Constante";
            case "AFFINE" -> "Afim";
            case "EXPONENTIAL" -> "Exponencial";
            case "QUADRATIC" -> "Quadrática";
            case "LOGARITHMIC" -> "Logarítmica";
            case "SATURATING" -> "Saturante";
            default -> value;
        };
    }
}
