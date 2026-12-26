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
    private static final String PROFILES = "NomadeProfiles.ui";

    private record Overwrite(NomadeProfiles.Existing existing, String name, NomadeConfig config) {}

    static final class Action {
        static final BuilderCodec<Action> CODEC = codec();
        String action;
        String view;
        String section;
        String profileName;
        String profile;
        String beacon;
        String spawn;
        String elapsed;
        final String[] values = new String[ROWS];

        private static BuilderCodec<Action> codec() {
            var builder = BuilderCodec.builder(Action.class, Action::new);
            builder.append(new KeyedCodec<>("Action", Codec.STRING), (data, value) -> data.action = value, data -> data.action).add();
            builder.append(new KeyedCodec<>("View", Codec.STRING), (data, value) -> data.view = value, data -> data.view).add();
            builder.append(new KeyedCodec<>("@Section", Codec.STRING), (data, value) -> data.section = value, data -> data.section).add();
            builder.append(new KeyedCodec<>("@ProfileName", Codec.STRING),
                (data, value) -> data.profileName = value, data -> data.profileName).add();
            builder.append(new KeyedCodec<>("@Profile", Codec.STRING), (data, value) -> data.profile = value, data -> data.profile).add();
            builder.append(new KeyedCodec<>("@Beacon", Codec.STRING), (d, v) -> d.beacon = v, d -> d.beacon).add();
            builder.append(new KeyedCodec<>("@Spawn", Codec.STRING), (d, v) -> d.spawn = v, d -> d.spawn).add();
            builder.append(new KeyedCodec<>("@Elapsed", Codec.STRING), (d, v) -> d.elapsed = v, d -> d.elapsed).add();
            for (int i = 0; i < ROWS; i++) {
                int row = i;
                builder.append(new KeyedCodec<>("@Field" + row, Codec.STRING),
                    (data, value) -> data.values[row] = value, data -> data.values[row]).add();
            }
            return builder.build();
        }
    }

    private final NomadePlugin plugin;
    private final NomadeText text;
    private NomadeConfig opened;
    private List<SettingsForm.Section> sections;
    private final HashMap<String, String> edits = new HashMap<>();
    private int section;
    private int page;
    private String status = "";
    private boolean viewingProfiles;
    private boolean viewingPreview;
    private int previewBeacon = 100;
    private int previewSpawn = 100;
    private int previewElapsed = 10;
    private String profileName = "";
    private String profileStatus = "";
    private List<String> profiles = List.of();
    private Overwrite pendingOverwrite;

    NomadeSettingsPage(PlayerRef player, NomadePlugin plugin) {
        super(player, CustomPageLifetime.CanDismiss, Action.CODEC);
        this.plugin = plugin;
        this.text = new NomadeText(player.getLanguage());
        reload();
    }

    private void reload() {
        opened = plugin.config;
        sections = SettingsForm.sections(opened.toJson(), text);
        edits.clear();
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder commands, UIEventBuilder events, Store<EntityStore> store) {
        if (viewingProfiles) {
            buildProfiles(commands, events);
            return;
        }
        if (viewingPreview) {
            buildPreview(commands, events);
            return;
        }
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
                    field.choices().stream().map(value -> option(text.get("choice." + value), value)).toList());
            }
            commands.set(input(i, field), edits.getOrDefault(field.path(), field.read(document)));
        }
        var switchSection = binding("section").put("@Section", "#Section.Value");
        events.addEventBinding(CustomUIEventBindingType.ValueChanged, "#Section", switchSection, false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Previous", binding("previous"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Next", binding("next"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Save", binding("save"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Profiles", binding("profiles"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Preview", binding("preview"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Reload", EventData.of("Action", "reload"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Close", EventData.of("Action", "close"));
    }

    private void buildPreview(UICommandBuilder commands, UIEventBuilder events) {
        commands.append("NomadePreview.ui");
        var entries = NomadePreview.SAMPLES.stream().map(value -> option(value.toString(), value.toString())).toList();
        previewDropdown(commands, events, "#Beacon", previewBeacon, entries);
        previewDropdown(commands, events, "#Spawn", previewSpawn, entries);
        previewDropdown(commands, events, "#Elapsed", previewElapsed, entries);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#PreviewBack", EventData.of("Action", "preview-back"));
        try {
            commands.set("#PreviewStatus.Text", text.get("preview.draft"));
            var rows = NomadePreview.lines(draft(), text, previewBeacon, previewSpawn, previewElapsed);
            for (int i = 0; i < rows.size(); i++) commands.set("#Result" + i + ".Text", rows.get(i));
        } catch (IllegalArgumentException invalid) {
            commands.set("#PreviewStatus.Text", text.error(invalid));
        }
    }

    private static void previewDropdown(UICommandBuilder commands, UIEventBuilder events, String selector, int value,
                                        List<DropdownEntryInfo> entries) {
        commands.set(selector + ".Entries", entries);
        commands.set(selector + ".Value", Integer.toString(value));
        events.addEventBinding(CustomUIEventBindingType.ValueChanged, selector,
            EventData.of("Action", "preview-change").put("@" + selector.substring(1), selector + ".Value"), false);
    }

    private static int sample(String value, int fallback) {
        if (value == null) return fallback;
        for (int candidate : NomadePreview.SAMPLES) if (Integer.toString(candidate).equals(value)) return candidate;
        return fallback;
    }

    private void buildProfiles(UICommandBuilder commands, UIEventBuilder events) {
        commands.append(PROFILES);
        var entries = new java.util.ArrayList<DropdownEntryInfo>();
        entries.add(option(text.get("status.selectProfile"), "__none"));
        for (var name : profiles) entries.add(option(name, name));
        commands.set("#ProfileList.Entries", entries);
        commands.set("#ProfileList.Value", profiles.contains(profileName) ? profileName : "__none");
        commands.set("#ProfileName.Value", profileName);
        commands.set("#Folder.Text", plugin.profiles().folderLabel());
        commands.set("#ProfileStatus.Text", profileStatus);
        commands.set("#Actions.Visible", pendingOverwrite == null);
        commands.set("#ConfirmActions.Visible", pendingOverwrite != null);
        commands.set("#InputGroup.Visible", pendingOverwrite == null);
        events.addEventBinding(CustomUIEventBindingType.ValueChanged, "#ProfileList",
            EventData.of("Action", "choose-profile").put("@Profile", "#ProfileList.Value"), false);
        profileButton(events, "#Export", "export");
        profileButton(events, "#Import", "import");
        profileButton(events, "#RefreshProfiles", "refresh-profiles");
        profileButton(events, "#Back", "back");
        events.addEventBinding(CustomUIEventBindingType.Activating, "#ConfirmOverwrite", EventData.of("Action", "confirm-overwrite"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#CancelOverwrite", EventData.of("Action", "cancel-overwrite"));
    }

    private static void profileButton(UIEventBuilder events, String selector, String action) {
        events.addEventBinding(CustomUIEventBindingType.Activating, selector,
            EventData.of("Action", action).put("@ProfileName", "#ProfileName.Value"));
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
        if (viewingProfiles) {
            handleProfile(data);
        } else if (viewingPreview) {
            if ("preview-back".equals(data.action)) viewingPreview = false;
            else if ("preview-change".equals(data.action)) {
                previewBeacon = sample(data.beacon, previewBeacon);
                previewSpawn = sample(data.spawn, previewSpawn);
                previewElapsed = sample(data.elapsed, previewElapsed);
            }
        } else if ("reload".equals(data.action)) {
            reload();
            status = text.get("status.reloaded");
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
                case "preview" -> viewingPreview = true;
                case "profiles" -> {
                    viewingProfiles = true;
                    refreshProfiles();
                }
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

    private NomadeConfig draft() {
        var document = opened.toJson();
        for (var group : sections) {
            for (var field : group.fields()) {
                if (edits.containsKey(field.path())) field.write(document, edits.get(field.path()));
            }
        }
        return NomadeConfig.fromJson(document);
    }

    private void save() {
        try {
            plugin.applyConfig(opened, draft());
            reload();
            status = text.get("status.saved");
        } catch (NomadePlugin.StaleSettings stale) {
            status = text.get("error.stale");
        } catch (IllegalArgumentException invalid) {
            status = text.error(invalid);
        } catch (IOException failure) {
            plugin.getLogger().atWarning().withCause(failure).log("Falha ao salvar as configurações do Nômade");
            status = text.get("error.save");
        }
    }

    private void refreshProfiles() {
        try {
            var archive = plugin.profiles();
            archive.ensurePresets();
            profiles = archive.names();
        } catch (IOException failure) {
            profileStatus = text.get("error.list");
        }
    }

    private void handleProfile(Action data) {
        if (data.action == null) return;
        if (pendingOverwrite != null) {
            if ("confirm-overwrite".equals(data.action)) {
                var pending = pendingOverwrite;
                pendingOverwrite = null;
                export(pending.name, pending.config, pending.existing);
            } else if ("cancel-overwrite".equals(data.action)) {
                pendingOverwrite = null;
                profileStatus = text.get("status.cancelled");
            }
            return;
        }
        if (data.profileName != null) {
            if (data.profileName.length() > 64) {
                profileStatus = text.get("error.profileName");
                return;
            }
            profileName = data.profileName.strip();
        }
        try {
            switch (data.action) {
                case "choose-profile" -> {
                    if (profiles.contains(data.profile)) profileName = data.profile;
                }
                case "export" -> export(profileName, draft(), null);
                case "import" -> {
                    var imported = plugin.profiles().load(profileName);
                    plugin.applyConfig(opened, imported);
                    reload();
                    status = profileStatus = text.get("status.imported", profileName);
                }
                case "refresh-profiles" -> {
                    profileStatus = text.get("status.refreshed");
                    refreshProfiles();
                }
                case "back" -> viewingProfiles = false;
                default -> { }
            }
        } catch (NomadePlugin.StaleSettings stale) {
            profileStatus = text.get("error.stale");
        } catch (IllegalArgumentException invalid) {
            profileStatus = text.error(invalid);
        } catch (IOException failure) {
            profileStatus = text.get("error.profileRead");
        }
    }

    private void export(String name, NomadeConfig config, NomadeProfiles.Existing confirmed) {
        try {
            var file = plugin.profiles().export(name, config, confirmed);
            profileStatus = text.get("status.exported", file.getFileName());
            refreshProfiles();
        } catch (NomadeProfiles.AlreadyExists exists) {
            pendingOverwrite = new Overwrite(exists.profile, name, config);
            profileStatus = text.get("status.overwrite", exists.profile.name());
        } catch (IllegalArgumentException invalid) {
            profileStatus = text.error(invalid);
        } catch (IOException failure) {
            profileStatus = text.get("error.profileWrite");
        }
    }

    private static DropdownEntryInfo option(String label, String value) {
        return new DropdownEntryInfo(LocalizableString.fromString(label), value);
    }

}
