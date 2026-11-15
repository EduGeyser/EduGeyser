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

import org.geysermc.geyser.network.nethernet.NetherNetServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class ServerListAddressTest {

    private static final InetSocketAddress LAN = new InetSocketAddress("192.168.1.5", 19132);
    private static final InetSocketAddress PUBLIC_V4 = new InetSocketAddress("203.0.113.7", 19132);
    private static final InetSocketAddress OTHER_V4 = new InetSocketAddress("198.51.100.9", 19132);
    private static final InetSocketAddress PUBLIC_V6 = new InetSocketAddress("2001:db8::1", 19132);

    @Test
    void takesTheFirstPublicAdvertisedAddressBeforeAnyDiscoveredOne() {
        ServerListAddress.Found found = ServerListAddress.pick(
            announced(List.of(LAN, PUBLIC_V4), List.of(OTHER_V4)), false);

        assertNotNull(found);
        assertEquals("203.0.113.7", found.host());
        assertEquals("from \"advertise-addresses\"", found.source());
    }

    @Test
    void prefersADiscoveredIpv4AddressAndTakesIpv6OnlyOnTheLastTry() {
        NetherNetServer.Announced ipv6Only = announced(List.of(LAN), List.of(PUBLIC_V6));

        assertNull(ServerListAddress.pick(ipv6Only, false));
        assertEquals("2001:db8:0:0:0:0:0:1", ServerListAddress.pick(ipv6Only, true).host());
        assertEquals("203.0.113.7",
            ServerListAddress.pick(announced(List.of(), List.of(PUBLIC_V6, PUBLIC_V4)), false).host());
    }

    @Test
    void skipsAdvertisedAddressesTheInternetCannotReach() {
        List<InetSocketAddress> advertised = List.of(
            new InetSocketAddress("fd00::1", 19132), // IPv6 unique local
            new InetSocketAddress("100.64.0.5", 19132), // carrier-grade NAT
            PUBLIC_V4);

        assertEquals("203.0.113.7", ServerListAddress.pick(announced(advertised, List.of()), false).host());
    }

    private static NetherNetServer.Announced announced(List<InetSocketAddress> advertised, List<InetSocketAddress> discovered) {
        return new NetherNetServer.Announced(19132, advertised, true, discovered);
    }
}
