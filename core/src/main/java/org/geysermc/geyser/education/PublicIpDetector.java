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

import java.net.InetAddress;
import java.time.Duration;

/**
 * Asks public web services for this server's public IP address. The last source of
 * {@link ServerListAddress}, for servers where NetherNet knows no public address.
 */
final class PublicIpDetector {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String[] SERVICES = {
        "https://checkip.amazonaws.com",
        "https://api.ipify.org",
        "https://icanhazip.com",
        "https://ifconfig.me/ip",
        "https://ipv4.icanhazip.com",
        "https://ipinfo.io/ip"
    };

    private PublicIpDetector() {
    }

    /** Asks each service in turn; blocks for at most a few seconds per service. */
    static @Nullable String detect() {
        for (String service : SERVICES) {
            try {
                EducationHttp.Response response = EducationHttp.send(EducationHttp.request(service).GET().build(), TIMEOUT);
                if (response.status() == 200) {
                    String ip = response.body().trim();
                    if (isPublicAddress(ip)) {
                        return ip;
                    }
                }
            } catch (Exception ignored) {
                // Try the next service
            }
        }
        return null;
    }

    private static boolean isPublicAddress(String ip) {
        if (ip.isEmpty() || ip.length() > 45 || ip.chars().anyMatch(Character::isWhitespace)) {
            return false;
        }
        try {
            return isPublicAddress(InetAddress.getByName(ip));
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isPublicAddress(InetAddress address) {
        byte[] bytes = address.getAddress();
        // Java's site local check misses these two private ranges
        boolean uniqueLocal = bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc; // fc00::/7
        boolean carrierGradeNat = bytes.length == 4 && (bytes[0] & 0xff) == 100 && (bytes[1] & 0xc0) == 64; // 100.64.0.0/10
        return !address.isAnyLocalAddress()
            && !address.isLoopbackAddress()
            && !address.isLinkLocalAddress()
            && !address.isSiteLocalAddress()
            && !address.isMulticastAddress()
            && !uniqueLocal
            && !carrierGradeNat;
    }
}
