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

import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * joincode_config.yml: what Discovery shows players who join with a code. Older files may still
 * hold max-players, which is ignored: Discovery always gets the value DiscoveryClient defines.
 */
record JoinCodeConfig(String worldName, String hostName) {

    static final String FILE_NAME = "joincode_config.yml";
    static final JoinCodeConfig DEFAULTS = new JoinCodeConfig("World Name", "Server Name");

    private static final String TEMPLATE = """
        # EduGeyser Join Code Configuration

        # World name shown to joining clients.
        world-name: "%s"

        # Host name shown to joining clients.
        host-name: "%s"
        """.formatted(DEFAULTS.worldName(), DEFAULTS.hostName());

    /** Reads the file, or writes the template and returns the defaults when it is missing. */
    static JoinCodeConfig load(Path file) throws IOException {
        if (Files.notExists(file)) {
            Files.writeString(file, TEMPLATE);
            return DEFAULTS;
        }
        var node = YamlConfigurationLoader.builder().path(file).build().load();
        return new JoinCodeConfig(node.node("world-name").getString(DEFAULTS.worldName()),
            node.node("host-name").getString(DEFAULTS.hostName()));
    }
}
