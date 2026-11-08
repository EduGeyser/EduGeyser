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

import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * serverlist_config.yml: how the server appears in the Education Edition server list, shared by
 * every account.
 *
 * @param serverIp   the configured public IP or host name, empty to detect the public IP
 * @param serverPort the configured port, or -1 to use the HTTP signaling port
 */
record ServerListConfig(String serverName, String serverIp, int serverPort, int maxPlayers) {

    static final String FILE_NAME = "serverlist_config.yml";
    private static final String DEFAULT_SERVER_NAME = "Server Name";
    private static final int DEFAULT_MAX_PLAYERS = 40;
    static final ServerListConfig DEFAULTS = new ServerListConfig(DEFAULT_SERVER_NAME, "", -1, DEFAULT_MAX_PLAYERS);

    private static final String TEMPLATE = """
        # EduGeyser Server List Configuration

        # Display name shown in the Education Edition server list.
        server-name: "%s"

        # Public IP or hostname (e.g. "mc.example.com").
        # Leave empty to auto-detect.
        server-ip: ""

        # TCP port of HTTP signaling, which players joining from the server list connect to.
        # Leave empty to use Geyser's HTTP signaling port. Only set this if players reach
        # that port through a different external port.
        server-port: ""

        # Maximum players shown in the server list. The shown player count is
        # capped just below this so the server always stays joinable; enforce
        # real player limits in the backend server software.
        max-players: %d
        """.formatted(DEFAULT_SERVER_NAME, DEFAULT_MAX_PLAYERS);

    boolean serverIpConfigured() {
        return !serverIp.isEmpty();
    }

    boolean serverPortConfigured() {
        return serverPort > 0;
    }

    /**
     * Reads the file, or writes the template and returns the defaults when it is missing.
     *
     * @param warnings takes a warning about a value that was corrected
     * @throws IllegalArgumentException when server-port holds no valid port, which leaves the
     *                                  server list without an address to register
     */
    static ServerListConfig load(Path file, Consumer<String> warnings) throws IOException {
        if (Files.notExists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, TEMPLATE);
            return DEFAULTS;
        }
        var node = YamlConfigurationLoader.builder().path(file).build().load();
        String configuredServerName = node.node("server-name").getString(DEFAULT_SERVER_NAME);
        String serverName = configuredServerName == null || configuredServerName.isBlank()
            ? DEFAULT_SERVER_NAME : configuredServerName;
        String configuredIp = node.node("server-ip").getString("");
        String serverIp = configuredIp == null ? "" : configuredIp.trim();
        int serverPort = parseServerPort(node.node("server-port").getString(""));
        int maxPlayers = node.node("max-players").getInt(DEFAULT_MAX_PLAYERS);
        if (maxPlayers < 1) {
            warnings.accept("max-players must be at least 1; using 1 instead of " + maxPlayers + ".");
            maxPlayers = 1;
        }
        return new ServerListConfig(serverName, serverIp, serverPort, maxPlayers);
    }

    /** @return the port, or -1 for an empty value */
    static int parseServerPort(@Nullable String configuredPort) {
        String value = configuredPort == null ? "" : configuredPort.trim();
        if (value.isEmpty()) {
            return -1;
        }

        final int port;
        try {
            port = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("expected a whole number from 1 through 65535, but got \"" + value + "\"", e);
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("expected a value from 1 through 65535, but got " + port);
        }
        return port;
    }

    static String formatIpPort(String ip, int port) {
        String host = ip;
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (host.contains(":")) {
            // IPv6 requires exactly one bracket pair when followed by a port.
            return "[" + host + "]:" + port;
        }
        return host + ":" + port;
    }
}
