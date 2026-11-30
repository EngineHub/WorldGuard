/*
 * WorldGuard, a suite of tools for Minecraft
 * Copyright (C) sk89q <http://www.sk89q.com>
 * Copyright (C) WorldGuard team and contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package com.sk89q.worldguard.util;

import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.util.formatting.text.TextComponent;
import com.sk89q.worldedit.util.formatting.text.serializer.legacy.LegacyComponentSerializer;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads and formats the configurable plugin messages.
 *
 * <p>Messages are stored in {@code messages.yml} inside the WorldGuard
 * configuration directory. The file is created on first startup and can be
 * reloaded with {@code /wg reload}. The default file is English; an optional
 * Russian translation is created as {@code messages_ru.yml}.</p>
 *
 * <p>The following color formats are supported in every message:</p>
 * <ul>
 *     <li>{@code &a}, {@code &l}, ... — legacy ampersand codes;</li>
 *     <li>{@code &#ffaa00} — HEX colors;</li>
 *     <li>{@code &x&f&f&a&a&0&0} — Spigot-style HEX colors;</li>
 *     <li>{@code §a}, {@code §x§f§f§a§a§0§0} — already serialized legacy colors.</li>
 * </ul>
 *
 * <p>Placeholders use the {@code {name}} syntax. The {@code {prefix}}
 * placeholder is always available.</p>
 */
public final class Messages {
    private static final Logger LOGGER =
        Logger.getLogger(Messages.class.getCanonicalName());

    private static final String MESSAGES_FILE = "messages.yml";
    private static final String RUSSIAN_FILE = "messages_ru.yml";
    private static final String DEFAULT_RESOURCE = "messages.yml";
    private static final String RUSSIAN_RESOURCE = "messages_ru.yml";

    private static final Object LOCK = new Object();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-zA-Z0-9_.-]+)}");
    private static final char SECTION = '\u00a7';

    private static final Map<Character, Integer> LEGACY_COLORS = createLegacyColors();
    private static final String LEGACY_CODES = "0123456789abcdefklmnor";

    private static volatile MessageStore store = MessageStore.loadDefaults();
    private static volatile Path configDirectory;

    private Messages() {
    }

    /**
     * Load (or create) the messages file.
     *
     * @param directory the plugin configuration directory
     */
    public static void load(Path directory) {
        synchronized (LOCK) {
            configDirectory = directory;
            try {
                store = MessageStore.load(directory);
            } catch (Throwable t) {
                LOGGER.log(Level.WARNING,
                    "Failed to load messages.yml; using built-in defaults", t);
                store = MessageStore.empty();
            }
        }
    }

    /**
     * Reload the messages file.
     */
    public static void reload() {
        Path directory = configDirectory;
        if (directory == null) {
            return;
        }
        load(directory);
    }

    /**
     * Get a formatted message.
     *
     * @param key the message key
     * @param placeholders alternating placeholder names and values
     * @return the formatted message with legacy section color codes
     */
    public static String get(String key, Object... placeholders) {
        MessageStore current = store;
        String raw = current.get(key);
        if (raw == null) {
            LOGGER.warning("Missing message key '" + key + "' in " + MESSAGES_FILE);
            return colorize("&c[WorldGuard] Missing message: " + key);
        }
        return colorize(format(raw, placeholders, current.prefix()));
    }

    /**
     * Get a formatted message without applying color codes.
     *
     * @param key the message key
     * @param placeholders alternating placeholder names and values
     * @return the formatted message as written in the configuration
     */
    public static String getRaw(String key, Object... placeholders) {
        MessageStore current = store;
        String raw = current.get(key);
        if (raw == null) {
            LOGGER.warning("Missing message key '" + key + "' in " + MESSAGES_FILE);
            return "[WorldGuard] Missing message: " + key;
        }
        return format(raw, placeholders, current.prefix());
    }

    /**
     * Get a formatted message with all color codes stripped.
     *
     * @param key the message key
     * @param placeholders alternating placeholder names and values
     * @return the plain message
     */
    public static String getPlain(String key, Object... placeholders) {
        return stripColors(get(key, placeholders));
    }

    /**
     * Get a message as a list of lines.
     *
     * @param key the message key
     * @param placeholders alternating placeholder names and values
     * @return the lines, never {@code null}
     */
    public static List<String> getList(String key, Object... placeholders) {
        MessageStore current = store;
        List<String> rawLines = current.getList(key);
        if (rawLines.isEmpty()) {
            LOGGER.warning("Missing message list key '" + key + "' in " + MESSAGES_FILE);
            return Collections.singletonList(
                colorize("&c[WorldGuard] Missing message: " + key));
        }

        List<String> lines = new ArrayList<>(rawLines.size());
        for (String line : rawLines) {
            lines.add(colorize(format(line, placeholders, current.prefix())));
        }
        return lines;
    }

    /**
     * Get a message as a WorldEdit text component.
     *
     * <p>WorldEdit 7.x uses an older text API that does not support RGB
     * colors, so HEX colors are approximated with the closest legacy
     * color here. Messages printed as plain text keep exact HEX colors.</p>
     *
     * @param key the message key
     * @param placeholders alternating placeholder names and values
     * @return the component
     */
    public static TextComponent component(String key, Object... placeholders) {
        return componentFromLegacy(get(key, placeholders));
    }

    /**
     * Convert a colorized legacy string into a WorldEdit component.
     *
     * @param legacy the legacy string
     * @return the component
     */
    public static TextComponent componentFromLegacy(String legacy) {
        String safe = demoteHex(legacy);
        String[] lines = safe.split("\\n", -1);
        TextComponent.Builder builder = TextComponent.builder("");
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                builder.append(TextComponent.newline());
            }
            builder.append(LegacyComponentSerializer.INSTANCE.deserialize(lines[i]));
        }
        return builder.build();
    }

    /**
     * Send a message to an actor.
     *
     * @param sender the recipient
     * @param key the message key
     * @param placeholders alternating placeholder names and values
     */
    public static void send(Actor sender, String key, Object... placeholders) {
        String message = get(key, placeholders);
        if (!message.isEmpty()) {
            sender.printRaw(message);
        }
    }

    /**
     * Format a raw string with placeholders.
     *
     * @param raw the raw string
     * @param placeholders alternating placeholder names and values
     * @return the formatted string (colors are not applied)
     */
    public static String format(String raw, Object... placeholders) {
        return format(raw, placeholders, store.prefix());
    }

    /**
     * Format a raw string with placeholders and a prefix.
     *
     * @param raw the raw string
     * @param placeholders alternating placeholder names and values
     * @param prefix the prefix value
     * @return the formatted string (colors are not applied)
     */
    public static String format(String raw, Object[] placeholders, String prefix) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("prefix", prefix == null ? "" : prefix);

        if (placeholders != null) {
            if (placeholders.length == 1 && placeholders[0] instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    values.put(String.valueOf(entry.getKey()),
                        entry.getValue() == null ? ""
                                                 : String.valueOf(entry.getValue()));
                }
            } else {
                if (placeholders.length % 2 != 0) {
                    throw new IllegalArgumentException(
                        "Placeholders must be pairs of name and value");
                }
                for (int i = 0; i < placeholders.length; i += 2) {
                    if (placeholders[i] == null) {
                        continue;
                    }
                    Object value = placeholders[i + 1];
                    values.put(String.valueOf(placeholders[i]),
                        value == null ? "" : String.valueOf(value));
                }
            }
        }

        Matcher matcher = PLACEHOLDER.matcher(raw);
        StringBuilder result = new StringBuilder(raw.length() + 32);
        while (matcher.find()) {
            String name = matcher.group(1);
            String value = values.get(name);
            matcher.appendReplacement(result,
                Matcher.quoteReplacement(value == null ? matcher.group() : value));
        }
        matcher.appendTail(result);
        return result.toString().replace("\\n", "\n");
    }

    /**
     * Convert ampersand colors and HEX colors to legacy section codes.
     *
     * @param input the input string
     * @return the converted string
     */
    public static String colorize(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }

        StringBuilder output = new StringBuilder(input.length() + 16);
        for (int i = 0; i < input.length(); i++) {
            char current = input.charAt(i);

            if (current != '&' || i + 1 >= input.length()) {
                output.append(current);
                continue;
            }

            char next = input.charAt(i + 1);

            if (next == '&') {
                output.append('&');
                i++;
                continue;
            }

            if (next == '#' && i + 7 < input.length() && isHex(input, i + 2, i + 8)) {
                output.append(SECTION).append('x');
                for (int j = i + 2; j < i + 8; j++) {
                    output.append(SECTION).append(
                        Character.toLowerCase(input.charAt(j)));
                }
                i += 7;
                continue;
            }

            if ((next == 'x' || next == 'X') && isSpigotHex(input, i)) {
                output.append(SECTION).append('x');
                for (int j = 0; j < 6; j++) {
                    output.append(SECTION).append(
                        Character.toLowerCase(input.charAt(i + 3 + j * 2)));
                }
                i += 13;
                continue;
            }

            char code = Character.toLowerCase(next);
            if (LEGACY_CODES.indexOf(code) >= 0) {
                output.append(SECTION).append(code);
                i++;
                continue;
            }

            output.append(current);
        }
        return output.toString();
    }

    /**
     * Remove all legacy color and formatting codes from a string.
     *
     * @param input the input string
     * @return the plain string
     */
    public static String stripColors(String input) {
        String legacy = colorize(input);
        return legacy.replaceAll("(?i)\u00a7x(\u00a7[0-9a-f]){6}", "")
            .replaceAll("(?i)\u00a7[0-9a-fk-or]", "");
    }

    /**
     * Convert HEX section codes to the closest legacy color for the old
     * WorldEdit text API. Non-HEX text is left untouched.
     *
     * @param input the input string
     * @return the string without RGB color codes
     */
    public static String demoteHex(String input) {
        if (input == null || input.indexOf(SECTION) < 0) {
            return input == null ? "" : input;
        }

        StringBuilder output = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char current = input.charAt(i);
            if (current == SECTION && i + 13 < input.length()
                && (input.charAt(i + 1) == 'x' || input.charAt(i + 1) == 'X')
                && isSectionHex(input, i)) {
                int red =
                    hexValue(input.charAt(i + 3)) * 16 + hexValue(input.charAt(i + 5));
                int green =
                    hexValue(input.charAt(i + 7)) * 16 + hexValue(input.charAt(i + 9));
                int blue =
                    hexValue(input.charAt(i + 11)) * 16 + hexValue(input.charAt(i + 13));
                output.append(SECTION).append(nearestLegacyColor(red, green, blue));
                i += 13;
                continue;
            }
            output.append(current);
        }
        return output.toString();
    }

    private static boolean isHex(String input, int start, int end) {
        if (end > input.length()) {
            return false;
        }
        for (int i = start; i < end; i++) {
            if (hexValue(input.charAt(i)) < 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSpigotHex(String input, int start) {
        if (start + 13 >= input.length()) {
            return false;
        }
        if (input.charAt(start) != '&'
            || (input.charAt(start + 1) != 'x' && input.charAt(start + 1) != 'X')) {
            return false;
        }
        for (int i = 0; i < 6; i++) {
            if (input.charAt(start + 2 + i * 2) != '&'
                || hexValue(input.charAt(start + 3 + i * 2)) < 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSectionHex(String input, int start) {
        for (int i = 0; i < 6; i++) {
            if (input.charAt(start + 2 + i * 2) != SECTION
                || hexValue(input.charAt(start + 3 + i * 2)) < 0) {
                return false;
            }
        }
        return true;
    }

    private static int hexValue(char character) {
        if (character >= '0' && character <= '9') {
            return character - '0';
        }
        if (character >= 'a' && character <= 'f') {
            return character - 'a' + 10;
        }
        if (character >= 'A' && character <= 'F') {
            return character - 'A' + 10;
        }
        return -1;
    }

    private static char nearestLegacyColor(int red, int green, int blue) {
        char best = 'f';
        int bestDistance = Integer.MAX_VALUE;
        for (Map.Entry<Character, Integer> entry : LEGACY_COLORS.entrySet()) {
            int rgb = entry.getValue();
            int colorRed = (rgb >> 16) & 0xFF;
            int colorGreen = (rgb >> 8) & 0xFF;
            int colorBlue = rgb & 0xFF;
            int distance = (red - colorRed) * (red - colorRed)
                + (green - colorGreen) * (green - colorGreen)
                + (blue - colorBlue) * (blue - colorBlue);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = entry.getKey();
            }
        }
        return best;
    }

    private static Map<Character, Integer> createLegacyColors() {
        Map<Character, Integer> colors = new LinkedHashMap<>();
        colors.put('0', 0x000000);
        colors.put('1', 0x0000AA);
        colors.put('2', 0x00AA00);
        colors.put('3', 0x00AAAA);
        colors.put('4', 0xAA0000);
        colors.put('5', 0xAA00AA);
        colors.put('6', 0xFFAA00);
        colors.put('7', 0xAAAAAA);
        colors.put('8', 0x555555);
        colors.put('9', 0x5555FF);
        colors.put('a', 0x55FF55);
        colors.put('b', 0x55FFFF);
        colors.put('c', 0xFF5555);
        colors.put('d', 0xFF55FF);
        colors.put('e', 0xFFFF55);
        colors.put('f', 0xFFFFFF);
        return Collections.unmodifiableMap(colors);
    }

    private static final class MessageStore {
        private static final MessageStore EMPTY =
            new MessageStore(Collections.emptyMap(), "");

        private final Map<String, Object> values;
        private final String prefix;

        private MessageStore(Map<String, Object> values, String prefix) {
            this.values = values;
            this.prefix = prefix;
        }

        private static MessageStore empty() {
            return EMPTY;
        }

        private static MessageStore loadDefaults() {
            Map<String, Object> defaults = readResource(DEFAULT_RESOURCE);
            return new MessageStore(defaults, getString(defaults, "prefix", ""));
        }

        private static MessageStore load(Path directory) {
            if (directory == null) {
                return EMPTY;
            }

            try {
                Files.createDirectories(directory);
                ensureFile(directory.resolve(MESSAGES_FILE), DEFAULT_RESOURCE);
                ensureFile(directory.resolve(RUSSIAN_FILE), RUSSIAN_RESOURCE);

                Map<String, Object> user;
                try {
                    user = readFile(directory.resolve(MESSAGES_FILE));
                } catch (Throwable t) {
                    LOGGER.log(Level.WARNING,
                        "Failed to read " + MESSAGES_FILE + "; using built-in defaults",
                        t);
                    user = Collections.emptyMap();
                }

                String language = getString(user, "language", "en");
                String defaultsResource = "ru".equalsIgnoreCase(language)
                    ? RUSSIAN_RESOURCE
                    : DEFAULT_RESOURCE;
                Map<String, Object> defaults = readResource(defaultsResource);

                Map<String, Object> merged = deepMerge(defaults, user);
                String prefix = getString(merged, "prefix", "");
                return new MessageStore(merged, prefix);
            } catch (IOException e) {
                LOGGER.log(
                    Level.WARNING, "Failed to read messages file from " + directory, e);
                return EMPTY;
            }
        }

        private static void ensureFile(Path file, String resource) {
            if (Files.exists(file)) {
                return;
            }

            try (
                InputStream input = Messages.class.getResourceAsStream("/" + resource)) {
                if (input == null) {
                    LOGGER.warning("Unable to find bundled resource /" + resource);
                    return;
                }
                Files.copy(input, file);
                LOGGER.info("Default messages file written: " + file.getFileName());
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Failed to create " + file.getFileName(), e);
            }
        }

        private static Map<String, Object> readFile(Path file) throws IOException {
            if (!Files.exists(file)) {
                return Collections.emptyMap();
            }
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                return readYaml(reader);
            }
        }

        private static Map<String, Object> readResource(String resource) {
            try (
                InputStream input = Messages.class.getResourceAsStream("/" + resource)) {
                if (input == null) {
                    return Collections.emptyMap();
                }
                try (Reader reader =
                         new java.io.InputStreamReader(input, StandardCharsets.UTF_8)) {
                    return readYaml(reader);
                }
            } catch (IOException e) {
                LOGGER.log(Level.WARNING,
                    "Failed to read bundled messages resource /" + resource, e);
                return Collections.emptyMap();
            }
        }

        private static Map<String, Object> readYaml(Reader reader) {
            LoaderOptions options = new LoaderOptions();
            Yaml yaml = new Yaml(new SafeConstructor(options));
            Object loaded = yaml.load(reader);
            if (!(loaded instanceof Map<?, ?> map)) {
                return Collections.emptyMap();
            }
            return toStringMap(map);
        }

        private static Map<String, Object> toStringMap(Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Object value = entry.getValue();
                if (value instanceof Map<?, ?> nested) {
                    value = toStringMap(nested);
                }
                result.put(String.valueOf(entry.getKey()), value);
            }
            return result;
        }

        private static Map<String, Object> deepMerge(
            Map<String, Object> defaults, Map<String, Object> overrides) {
            Map<String, Object> result = new LinkedHashMap<>(defaults);
            for (Map.Entry<String, Object> entry : overrides.entrySet()) {
                Object defaultValue = result.get(entry.getKey());
                Object value = entry.getValue();
                if (defaultValue instanceof Map<?, ?> defaultMap
                        && value instanceof Map<?, ?> valueMap) {
                    result.put(entry.getKey(),
                        deepMerge(toStringMap(defaultMap), toStringMap(valueMap)));
                } else {
                    result.put(entry.getKey(), value);
                }
            }
            return result;
        }

        @SuppressWarnings("unchecked")
        private static String getString(
            Map<String, Object> values, String path, String fallback) {
            Object value = getProperty(values, path);
            return value == null ? fallback : String.valueOf(value);
        }

        private static Object getProperty(Map<String, Object> values, String path) {
            String[] parts = path.split("\\.");
            Object current = values;
            for (String part : parts) {
                if (!(current instanceof Map<?, ?> map)) {
                    return null;
                }
                current = map.get(part);
                if (current == null) {
                    return null;
                }
            }
            return current;
        }

        private String get(String key) {
            Object value = getProperty(values, key);
            if (value == null) {
                return null;
            }
            if (value instanceof List<?> list) {
                List<String> lines = new ArrayList<>(list.size());
                for (Object line : list) {
                    lines.add(String.valueOf(line));
                }
                return String.join("\n", lines);
            }
            return String.valueOf(value);
        }

        private List<String> getList(String key) {
            Object value = getProperty(values, key);
            if (value == null) {
                return Collections.emptyList();
            }
            if (value instanceof List<?> list) {
                List<String> lines = new ArrayList<>(list.size());
                for (Object line : list) {
                    lines.add(String.valueOf(line));
                }
                return lines;
            }
            return Collections.singletonList(String.valueOf(value));
        }

        private String prefix() {
            return prefix;
        }
    }
}
