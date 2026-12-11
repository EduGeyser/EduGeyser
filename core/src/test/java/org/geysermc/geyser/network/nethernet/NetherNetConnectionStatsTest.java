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

package org.geysermc.geyser.network.nethernet;

import io.github.sendablemetatype.netty.channel.nethernet.engine.TransportMetrics;
import io.github.sendablemetatype.netty.channel.nethernet.engine.TransportPath;
import io.github.sendablemetatype.netty.channel.nethernet.engine.TransportPath.CandidateType;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Upstream Geyser's tests of its stats messages, with the metrics NetworkM holds. */
class NetherNetConnectionStatsTest {
    private static final TransportMetrics.Sctp SCTP = new TransportMetrics.Sctp(
        Duration.ofMillis(55), 122_880, 12, 262_144, 9_000, 3_000, 15, 18_022, 8_000, 2_500);
    private static final NetherNetConnectionStats STATS =
        new NetherNetConnectionStats("host -> srflx", Duration.ofMillis(42), SCTP);
    private static final NetherNetConnectionStats BEFORE_ICE_MEASURED = new NetherNetConnectionStats(null, null, SCTP);

    @Test
    void summary() {
        assertEquals("Steve: round trip 42 ms, 12 chunks in flight, retransmitted 15 of 9000 packets", STATS.summary("Steve"));
        assertEquals("Steve: round trip 55 ms, 12 chunks in flight, retransmitted 15 of 9000 packets",
            BEFORE_ICE_MEASURED.summary("Steve"));
    }

    @Test
    void details() {
        assertEquals("""
            Steve (host -> srflx)
              Round trip: 42 ms by ICE, 55 ms by SCTP
              Windows: congestion 120.0 KiB, client receive 256.0 KiB
              In flight: 12 chunks
              Sent: 9000 packets (3000 messages), retransmitted 15 packets (17.6 KiB)
              Received: 8000 packets (2500 messages)""", STATS.details("Steve"));
        assertEquals("""
            Steve
              Round trip: 55 ms by SCTP
              Windows: congestion 120.0 KiB, client receive 256.0 KiB
              In flight: 12 chunks
              Sent: 9000 packets (3000 messages), retransmitted 15 packets (17.6 KiB)
              Received: 8000 packets (2500 messages)""", BEFORE_ICE_MEASURED.details("Steve"));
    }

    @Test
    void pathNamesTheCandidateTypes() {
        assertEquals("host -> srflx", NetherNetConnectionStats.path(
            new TransportPath(null, CandidateType.HOST, null, CandidateType.SERVER_REFLEXIVE)));
        assertEquals("relay -> unknown", NetherNetConnectionStats.path(
            new TransportPath(null, CandidateType.RELAY, null, CandidateType.UNKNOWN)));
    }

    @Test
    void bytes() {
        assertEquals("1023 B", NetherNetConnectionStats.bytes(1023));
        assertEquals("1.0 KiB", NetherNetConnectionStats.bytes(1024));
        assertEquals("1.5 MiB", NetherNetConnectionStats.bytes(1024 * 1536));
    }
}
