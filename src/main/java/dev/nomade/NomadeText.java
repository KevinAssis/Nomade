package dev.nomade;

import com.hypixel.hytale.server.core.modules.i18n.I18nModule;

import java.util.Locale;

final class NomadeText {
    private final Locale locale;
    private final String language;

    NomadeText(String language) {
        String tag = language == null ? "" : language.replace('_', '-');
        this.locale = Locale.forLanguageTag(tag).getLanguage().equals("pt")
            ? Locale.forLanguageTag("pt-BR") : Locale.US;
        this.language = locale.toLanguageTag();
    }

    String get(String key, Object... args) {
        var i18n = I18nModule.get();
        String fullKey = "server.nomade." + key;
        String pattern = i18n.getMessage(language, fullKey);
        if (pattern == null && !locale.equals(Locale.US)) pattern = i18n.getMessage("en-US", fullKey);
        if (pattern == null) return fullKey;
        return args.length == 0 ? pattern : format(pattern, args);
    }

    String format(String pattern, Object... args) { return String.format(locale, pattern, args); }

    String error(IllegalArgumentException failure) {
        return failure instanceof Invalid invalid ? get(invalid.key, invalid.args) : get("error.invalidSettings");
    }

    static final class Invalid extends IllegalArgumentException {
        private final String key;
        private final Object[] args;

        Invalid(String key, Object... args) {
            this(null, key, args);
        }

        Invalid(Throwable cause, String key, Object... args) {
            super(cause == null ? key + " " + java.util.Arrays.toString(args) : key, cause);
            this.key = key;
            this.args = args;
        }
    }
}
