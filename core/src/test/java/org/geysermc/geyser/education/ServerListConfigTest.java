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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServerListConfigTest {

    @Test
    void acceptsBlankAndValidServerPorts() {
        assertEquals(-1, ServerListConfig.parseServerPort(null));
        assertEquals(-1, ServerListConfig.parseServerPort("  "));
        assertEquals(1, ServerListConfig.parseServerPort("1"));
        assertEquals(65535, ServerListConfig.parseServerPort("65535"));
    }

    @Test
    void rejectsInvalidServerPorts() {
        assertThrows(IllegalArgumentException.class, () -> ServerListConfig.parseServerPort("0"));
        assertThrows(IllegalArgumentException.class, () -> ServerListConfig.parseServerPort("-1"));
        assertThrows(IllegalArgumentException.class, () -> ServerListConfig.parseServerPort("65536"));
        assertThrows(IllegalArgumentException.class, () -> ServerListConfig.parseServerPort("not-a-port"));
    }

    @Test
    void formatsRawAndBracketedIpv6WithOneBracketPair() {
        assertEquals("[2001:db8::1]:19132",
                ServerListConfig.formatIpPort("2001:db8::1", 19132));
        assertEquals("[2001:db8::1]:19132",
                ServerListConfig.formatIpPort("[2001:db8::1]", 19132));
    }

    @Test
    void leavesIpv4AndHostnamesUnbracketed() {
        assertEquals("192.0.2.1:19132",
                ServerListConfig.formatIpPort("192.0.2.1", 19132));
        assertEquals("mc.example.com:19132",
                ServerListConfig.formatIpPort("mc.example.com", 19132));
    }
}
