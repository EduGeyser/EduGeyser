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
import org.geysermc.geyser.network.nethernet.NetherNetServer;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * Finds the public address this server registers in the server list when server-ip is empty.
 * It takes what NetherNet already knows before it asks anyone else:
 * <ol>
 *     <li>the first public address in "advertise-addresses", which the operator stated,</li>
 *     <li>the address STUN discovery finds from the ICE port,</li>
 *     <li>a public IP web service, for servers with neither.</li>
 * </ol>
 * None of them shows that the HTTP signaling port can be reached from outside.
 */
final class ServerListAddress {

    /** STUN discovery starts with NetherNet and takes a second or two to answer. */
    static final Duration STUN_WAIT = Duration.ofSeconds(10);
    /** Advertised names are looked up when the endpoint binds, which can end after NetherNet reported its start. */
    static final Duration ADVERTISED_WAIT = Duration.ofSeconds(2);
    private static final long POLL_MILLIS = 250;

    private ServerListAddress() {
    }

    /**
     * @param host   an IP address
     * @param source where it came from, worded to follow "address" in a log line
     */
    record Found(String host, String source) {
    }

    /**
     * Blocks while it waits for NetherNet and then, if needed, for the web services, so it runs
     * off the startup thread.
     *
     * @param announced what NetherNet announces now, null when it is not running
     * @return the address, or null when no source knows one
     */
    static @Nullable Found find(Supplier<NetherNetServer.@Nullable Announced> announced) throws InterruptedException {
        long start = System.nanoTime();
        while (true) {
            NetherNetServer.Announced now = announced.get();
            if (now == null) {
                break;
            }
            Duration wait = now.stunDiscovery() ? STUN_WAIT : ADVERTISED_WAIT;
            boolean lastTry = System.nanoTime() - start >= wait.toNanos();
            Found found = pick(now, lastTry);
            if (found != null) {
                return found;
            }
            if (lastTry) {
                break;
            }
            Thread.sleep(POLL_MILLIS);
        }
        String detected = PublicIpDetector.detect();
        return detected == null ? null : new Found(detected, "found by a public IP service");
    }

    /**
     * Picks from what NetherNet announces. An IPv4 address from STUN discovery wins over an IPv6
     * one, as the web lookup this replaced gave IPv4; IPv6 only counts on the last try, so an
     * IPv4 answer that is still on its way is not missed.
     */
    static @Nullable Found pick(NetherNetServer.Announced announced, boolean lastTry) {
        for (InetSocketAddress advertised : announced.advertised()) {
            if (isPublic(advertised)) {
                return new Found(advertised.getAddress().getHostAddress(), "from \"advertise-addresses\"");
            }
        }
        InetSocketAddress ipv6 = null;
        for (InetSocketAddress discovered : announced.discovered()) {
            if (!isPublic(discovered)) {
                continue;
            }
            if (discovered.getAddress() instanceof Inet4Address) {
                return found(discovered);
            }
            if (ipv6 == null) {
                ipv6 = discovered;
            }
        }
        return lastTry && ipv6 != null ? found(ipv6) : null;
    }

    private static Found found(InetSocketAddress discovered) {
        return new Found(discovered.getAddress().getHostAddress(), "found by STUN discovery");
    }

    private static boolean isPublic(InetSocketAddress address) {
        InetAddress ip = address.getAddress();
        return ip != null && PublicIpDetector.isPublicAddress(ip);
    }
}
