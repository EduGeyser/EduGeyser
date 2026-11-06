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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TenantWhitelistTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void enabledWhitelistAllowsOnlyConfiguredTenants() throws IOException {
        writeConfig("""
                enabled: true
                tenants:
                  - tenant-a
                  - " tenant-b "
                  - ""
                """);
        RecordingLogger logger = new RecordingLogger();
        TenantWhitelist whitelist = whitelist(logger);

        whitelist.load();

        assertTrue(whitelist.isEnabled());
        assertTrue(whitelist.isAllowed("tenant-a"));
        assertTrue(whitelist.isAllowed("tenant-b"));
        assertFalse(whitelist.isAllowed("tenant-c"));
        assertFalse(whitelist.isAllowed(null));
    }

    @Test
    void disabledWhitelistAllowsEveryoneWhileRetainingConfiguredTenants() throws IOException {
        writeConfig("""
                enabled: false
                tenants:
                  - tenant-a
                """);
        RecordingLogger logger = new RecordingLogger();
        TenantWhitelist whitelist = whitelist(logger);

        whitelist.load();

        assertFalse(whitelist.isEnabled());
        assertTrue(whitelist.isAllowed("tenant-a"));
        assertTrue(whitelist.isAllowed("tenant-b"));
        assertTrue(whitelist.isAllowed(null));
    }

    @Test
    void enabledWhitelistWithNoTenantsDoesNotEnforce() throws IOException {
        writeConfig("""
                enabled: true
                tenants: []
                """);
        RecordingLogger logger = new RecordingLogger();
        TenantWhitelist whitelist = whitelist(logger);

        whitelist.load();

        assertFalse(whitelist.isEnabled());
        assertTrue(whitelist.isAllowed("any-tenant"));
        assertTrue(whitelist.isAllowed(null));
    }

    @Test
    void malformedReloadClearsPreviouslyEnforcedStateAndLogsFailOpen() throws IOException {
        writeConfig("""
                enabled: true
                tenants:
                  - tenant-a
                """);
        RecordingLogger logger = new RecordingLogger();
        TenantWhitelist whitelist = whitelist(logger);
        whitelist.load();
        assertTrue(whitelist.isEnabled());

        writeConfig("""
                enabled: true
                tenants: ["unterminated
                """);
        whitelist.load();

        assertFalse(whitelist.isEnabled());
        assertTrue(whitelist.isAllowed("tenant-a"));
        assertTrue(whitelist.isAllowed("any-tenant"));
        assertTrue(logger.errors.stream().anyMatch(message ->
                message.contains("whitelist will NOT be applied")));
    }

    @Test
    void missingEnabledOptionRegeneratesFailOpenDefaults() throws IOException {
        writeConfig("""
                tenants:
                  - tenant-a
                """);
        RecordingLogger logger = new RecordingLogger();
        TenantWhitelist whitelist = whitelist(logger);

        whitelist.load();

        assertFalse(whitelist.isEnabled());
        assertTrue(whitelist.isAllowed("any-tenant"));
        String regenerated = Files.readString(configPath());
        assertTrue(regenerated.contains("enabled: true"));
        assertFalse(regenerated.contains("tenant-a"));
        assertTrue(logger.warnings.stream().anyMatch(message ->
                message.contains("missing the 'enabled' option")));
    }

    @Test
    void missingFileReloadClearsPreviouslyEnforcedState() throws IOException {
        writeConfig("""
                enabled: true
                tenants:
                  - tenant-a
                """);
        RecordingLogger logger = new RecordingLogger();
        TenantWhitelist whitelist = whitelist(logger);
        whitelist.load();
        assertTrue(whitelist.isEnabled());

        Files.delete(configPath());
        whitelist.load();

        assertFalse(whitelist.isEnabled());
        assertTrue(whitelist.isAllowed("any-tenant"));
        assertTrue(Files.exists(configPath()));
        assertTrue(Files.readString(configPath()).contains("enabled: true"));
    }

    private void writeConfig(String contents) throws IOException {
        Files.writeString(configPath(), contents);
    }

    private Path configPath() {
        return temporaryDirectory.resolve("tenant_whitelist.yml");
    }

    private TenantWhitelist whitelist(RecordingLogger logger) {
        return new TenantWhitelist(temporaryDirectory, logger::info, logger::warning, logger::error);
    }

    private static final class RecordingLogger {
        private final List<String> errors = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();

        private void error(String message) {
            errors.add(message);
        }

        private void warning(String message) {
            warnings.add(message);
        }

        private void info(String message) {
        }
    }
}
