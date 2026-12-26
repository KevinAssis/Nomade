package dev.nomade;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

final class NomadeProfiles {
    private static final int MAX_BYTES = 256 * 1024;
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{Nd}][\\p{L}\\p{Nd}_-]{0,31}");
    private static final String SHARED_FOLDER = "NomadeProfiles";
    private static final String EXTENSION = ".json";

    record Existing(String name, long size, FileTime modified, Object fileKey) {}

    static final class AlreadyExists extends IOException {
        final Existing profile;

        AlreadyExists(Existing profile) {
            super("Já existe um perfil com esse nome.");
            this.profile = profile;
        }
    }

    private final Path directory;

    NomadeProfiles(Path directory) {
        this.directory = directory;
    }

    static Path directory(Path universe, Path dataDirectory) {
        var save = universe.toAbsolutePath().normalize().getParent();
        var shared = sharedPath(save);
        if (shared != null) return shared;
        var mods = dataDirectory.toAbsolutePath().normalize().getParent();
        if (mods != null && mods.getFileName() != null && mods.getFileName().toString().equalsIgnoreCase("mods")) {
            shared = sharedPath(mods.getParent());
        }
        return shared == null ? dataDirectory.toAbsolutePath().normalize().resolve("profiles") : shared;
    }

    private static Path sharedPath(Path save) {
        if (save == null) return null;
        var saves = save.getParent();
        if (saves == null || saves.getFileName() == null || !saves.getFileName().toString().equalsIgnoreCase("Saves")) return null;
        return saves.resolveSibling(SHARED_FOLDER);
    }

    void ensurePresets() throws IOException {
        for (String name : List.of("Nomade-Easy", "Nomade-Standard", "Nomade-Hard")) {
            if (!Files.notExists(file(name))) continue;
            try (var source = NomadeProfiles.class.getResourceAsStream("/presets/" + name + EXTENSION)) {
                if (source == null) throw new IOException("Missing built-in Nomad profile " + name);
                var config = NomadeConfig.readProfile(new String(source.readAllBytes(), StandardCharsets.UTF_8));
                try {
                    export(name, config, null);
                } catch (AlreadyExists ignored) {
                    // Another world may share the profile directory.
                }
            }
        }
    }

    String folderLabel() {
        return directory.getFileName().toString().equals(SHARED_FOLDER)
            ? "UserData/" + SHARED_FOLDER : "mods/KevinAssis_Nomade/profiles";
    }

    List<String> names() throws IOException {
        if (Files.notExists(directory)) return List.of();
        try (var files = Files.list(directory)) {
            return files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                .map(path -> path.getFileName().toString())
                .filter(name -> name.endsWith(EXTENSION))
                .map(name -> name.substring(0, name.length() - EXTENSION.length()))
                .filter(name -> NAME.matcher(name).matches() && Normalizer.isNormalized(name, Normalizer.Form.NFC))
                .sorted(String.CASE_INSENSITIVE_ORDER.thenComparing(String::compareTo))
                .limit(128)
                .toList();
        }
    }

    NomadeConfig load(String requestedName) throws IOException {
        var target = file(requestedName);
        try {
            var attributes = existing(target);
            if (attributes.size > MAX_BYTES) throw new NomadeText.Invalid("error.tooLarge");
            try (var input = Files.newInputStream(target, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = input.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) throw new NomadeText.Invalid("error.tooLarge");
                return NomadeConfig.readProfile(new String(bytes, StandardCharsets.UTF_8));
            }
        } catch (NoSuchFileException missing) {
            throw new NomadeText.Invalid(missing, "error.missing", target.getFileName());
        }
    }

    synchronized Path export(String requestedName, NomadeConfig config, Existing confirmed) throws IOException {
        var target = file(requestedName);
        var bytes = config.asFile().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new NomadeText.Invalid("error.tooLarge");
        Files.createDirectories(directory);
        var temporary = Files.createTempFile(directory, ".nomade-", ".tmp");
        try {
            Files.write(temporary, bytes);
            if (confirmed != null) {
                if (!confirmed.equals(existing(target))) {
                    throw new NomadeText.Invalid("error.changed");
                }
                return Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                return Files.move(temporary, target);
            } catch (FileAlreadyExistsException exists) {
                throw new AlreadyExists(existing(target));
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Existing existing(Path target) throws IOException {
        var attributes = Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile()) throw new NomadeText.Invalid("error.notRegular");
        return new Existing(target.getFileName().toString(), attributes.size(), attributes.lastModifiedTime(), attributes.fileKey());
    }

    private Path file(String requestedName) {
        String name = Normalizer.normalize(requestedName == null ? "" : requestedName.strip(), Normalizer.Form.NFC);
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Use até 32 caracteres: letras, números, hífen ou sublinhado.");
        }
        return directory.resolve(name + EXTENSION);
    }
}
