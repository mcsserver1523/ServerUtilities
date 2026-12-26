package de.serverutilities;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Properties;

final class Messages {
    private static final Properties GERMAN = load("de");
    private static final Properties ENGLISH = load("en");
    private static final Properties ITEMS = load("items_de");
    private static Properties active = GERMAN;

    private Messages() {}

    private static Properties load(String name) {
        Properties data = new Properties();
        try (var reader = new InputStreamReader(Messages.class.getResourceAsStream("/lang/" + name + ".properties"),
                StandardCharsets.UTF_8)) {
            data.load(reader);
            return data;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void select(String language) {
        active = switch (language.toLowerCase(Locale.ROOT)) {
            case "en", "english" -> ENGLISH;
            default -> GERMAN;
        };
    }

    static Locale locale() {
        return active == ENGLISH ? Locale.US : Locale.GERMANY;
    }

    static String language() {
        return active == ENGLISH ? "en" : "de";
    }

    static String text(String key, Object... args) {
        String template = active.getProperty(key);
        if (template == null) {
            throw new IllegalArgumentException("Unknown translation: " + key);
        }
        return args.length == 0 ? template : template.formatted(args);
    }

    static String itemName(String material) {
        String id = material.toLowerCase(Locale.ROOT);
        if (active == GERMAN && ITEMS.containsKey(id)) {
            return ITEMS.getProperty(id);
        }
        String[] parts = id.split("_");
        for (int i = 0; i < parts.length; i++) {
            parts[i] = Character.toUpperCase(parts[i].charAt(0)) + parts[i].substring(1);
        }
        return String.join(" ", parts);
    }
}
