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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessagesTest {
    @Test
    void createsMessagesFiles(@TempDir Path directory) throws IOException {
        Messages.load(directory);

        assertTrue(Files.exists(directory.resolve("messages.yml")));
        assertTrue(Files.exists(directory.resolve("messages_ru.yml")));
        assertTrue(Messages.get("worldguard.reload.success").contains("reloaded"));
        assertTrue(Messages.get("worldguard.reload.success").contains("messages.yml"));
        assertFalse(Messages.get("protection.wand.yes").contains("Missing message"));
        assertFalse(Messages.get("protection.wand.no").contains("Missing message"));
    }

    @Test
    void colorizesLegacyCodes() {
        assertEquals("\u00a7cHello \u00a7lworld", Messages.colorize("&cHello &lworld"));
    }

    @Test
    void colorizesHexCodes() {
        assertEquals("\u00a7x\u00a7f\u00a7f\u00a7a\u00a7a\u00a70\u00a70",
            Messages.colorize("&#ffaa00"));
        assertEquals("\u00a7x\u00a7f\u00a7f\u00a7a\u00a7a\u00a70\u00a70",
            Messages.colorize("&x&f&f&a&a&0&0"));
    }

    @Test
    void keepsAlreadySerializedCodes() {
        assertEquals("\u00a7x\u00a7f\u00a7f\u00a7a\u00a7a\u00a70\u00a70Text",
            Messages.colorize("\u00a7x\u00a7f\u00a7f\u00a7a\u00a7a\u00a70\u00a70Text"));
    }

    @Test
    void demotesHexToNearestLegacyColor() {
        assertEquals(
            "\u00a76Text", Messages.demoteHex(Messages.colorize("&#ffaa00Text")));
    }

    @Test
    void stripsColors() {
        assertEquals("Text", Messages.stripColors("&x&f&f&a&a&0&0&lText"));
        assertEquals("Text",
            Messages.stripColors(
                "\u00a7x\u00a7f\u00a7f\u00a7a\u00a7a\u00a70\u00a70\u00a7lText"));
    }

    @Test
    void replacesPlaceholdersInOnePass() {
        assertEquals("Hello {other}!",
            Messages.format("Hello {name}!",
                new Object[] {"name", "{other}", "other", "unused"}, ""));
    }

    @Test
    void loadsBundledDefaults() {
        String message = Messages.get("protection.chest.protected");
        assertFalse(message.contains("Missing message"));
        assertTrue(message.contains("\u00a7"));
    }
}
