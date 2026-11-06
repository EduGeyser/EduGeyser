/*
 * Copyright (c) 2026 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/Geyser
 */

package org.geysermc.geyser.education;

import org.geysermc.geyser.scoreboard.network.util.EmptyGeyserLogger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyExtensionMigrationTest {

    @TempDir
    Path configFolder;

    @Test
    void removesTheOldExtensionAndMovesItsData() throws IOException {
        Path extensions = Files.createDirectories(configFolder.resolve("extensions"));
        Path oldJar = writeExtensionJar(extensions.resolve("edu.jar"), "edu");
        Path renamedOldJar = writeExtensionJar(extensions.resolve("EduGeyser-Extension-3.1.0.jar"), "edu");
        Path stagedOldJar = writeExtensionJar(Files.createDirectories(extensions.resolve("update")).resolve("edu.jar"), "edu");
        Path otherJar = writeExtensionJar(extensions.resolve("MCXboxBroadcastExtension.jar"), "mcxboxbroadcast");
        Files.writeString(Files.createDirectories(extensions.resolve("edu")).resolve("sessions_joincode.yml"), "accounts: []\n");

        LegacyExtensionMigration.run(configFolder, new EmptyGeyserLogger());

        assertFalse(Files.exists(oldJar));
        assertFalse(Files.exists(renamedOldJar));
        assertFalse(Files.exists(stagedOldJar));
        assertTrue(Files.exists(otherJar));
        assertFalse(Files.exists(extensions.resolve("edu")));
        assertEquals("accounts: []\n", Files.readString(configFolder.resolve("education").resolve("sessions_joincode.yml")));
    }

    @Test
    void leavesTheOldFolderAloneWhenTheEducationFolderExists() throws IOException {
        Path source = Files.createDirectories(configFolder.resolve("extensions").resolve("edu"));
        Path target = Files.createDirectories(configFolder.resolve("education"));
        Files.writeString(source.resolve("sessions_joincode.yml"), "old");
        Files.writeString(source.resolve("tenant_whitelist.yml"), "old");
        Files.writeString(target.resolve("sessions_joincode.yml"), "current");

        LegacyExtensionMigration.run(configFolder, new EmptyGeyserLogger());

        assertEquals("current", Files.readString(target.resolve("sessions_joincode.yml")));
        // Nothing is merged, so deleting a file in the education folder can never bring the old one back
        assertFalse(Files.exists(target.resolve("tenant_whitelist.yml")));
        assertEquals("old", Files.readString(source.resolve("tenant_whitelist.yml")));
    }

    @Test
    void replacesAnInterruptedAttemptAndKeepsTheOperatorsOwnFiles() throws IOException {
        Path source = Files.createDirectories(configFolder.resolve("extensions").resolve("edu"));
        Files.writeString(source.resolve("tenant_whitelist.yml"), "tenants");
        Files.writeString(source.resolve("sessions_joincode.yml.123456.tmp"), "partial write");
        Files.writeString(source.resolve("notes.txt"), "mine");
        Path staging = Files.createDirectories(configFolder.resolve("education.migrating"));
        Files.writeString(staging.resolve("sessions_joincode.yml"), "from the interrupted attempt");

        LegacyExtensionMigration.run(configFolder, new EmptyGeyserLogger());

        Path target = configFolder.resolve("education");
        assertEquals("tenants", Files.readString(target.resolve("tenant_whitelist.yml")));
        assertFalse(Files.exists(target.resolve("sessions_joincode.yml")));
        assertFalse(Files.exists(staging));
        assertFalse(Files.exists(source.resolve("tenant_whitelist.yml")));
        assertFalse(Files.exists(source.resolve("sessions_joincode.yml.123456.tmp")));
        assertEquals("mine", Files.readString(source.resolve("notes.txt")));
    }

    private static Path writeExtensionJar(Path jar, String id) throws IOException {
        try (OutputStream output = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry("extension.yml"));
            zip.write(("id: \"" + id + "\"\nname: \"Test\"\nmain: \"test.Main\"\napi: \"2.1.0\"\nversion: \"1.0.0\"\n")
                .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return jar;
    }
}
