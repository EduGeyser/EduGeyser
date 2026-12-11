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

import io.github.sendablemetatype.netty.channel.nethernet.NetherNetChannel;
import io.github.sendablemetatype.netty.channel.nethernet.engine.TransportMetrics;
import io.github.sendablemetatype.netty.channel.nethernet.engine.TransportPath;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CompletionStage;

/**
 * How a NetherNet connection is doing, for {@code geyser nethernet stats}. The counters are totals since the
 * connection opened. Upstream Geyser's command also lists the retransmission timeout, the queue sizes, and fast
 * retransmits, timeouts and gap reports, which NetworkM's metrics do not hold.
 *
 * @param path ICE candidate types of the selected path, such as {@code host -> srflx}, or null before one is selected
 * @param iceRoundTrip the network round trip time ICE measured, which {@code ping} reports, or null before the first
 * @param sctp the SCTP association's metrics; its round trip time includes the client's delayed acknowledgements
 */
public record NetherNetConnectionStats(@Nullable String path, @Nullable Duration iceRoundTrip, TransportMetrics.Sctp sctp) {

    /**
     * The engine answers on its own thread, so actions on the result must not block.
     *
     * @return completes with the channel's stats, or with null while it has no SCTP association; fails with the
     *         engine's reason if it could not read them
     */
    public static CompletionStage<@Nullable NetherNetConnectionStats> of(NetherNetChannel channel) {
        String path = channel.selectedPath().map(NetherNetConnectionStats::path).orElse(null);
        return channel.transportMetrics().thenApply(metrics -> metrics.sctp()
            .map(sctp -> new NetherNetConnectionStats(path, metrics.iceRoundTripTime().orElse(null), sctp))
            .orElse(null));
    }

    /**
     * @return one line for a list of players
     */
    public String summary(String player) {
        Duration roundTrip = iceRoundTrip != null ? iceRoundTrip : sctp.smoothedRoundTripTime();
        return player + ": round trip " + roundTrip.toMillis() + " ms, " + sctp.unackedDataCount()
            + " chunks in flight, retransmitted " + sctp.packetsRetransmitted() + " of " + sctp.packetsSent() + " packets";
    }

    /**
     * @return everything about one player, a line each
     */
    public String details(String player) {
        return String.join("\n",
            player + (path == null ? "" : " (" + path + ")"),
            "  Round trip: " + (iceRoundTrip == null ? "" : iceRoundTrip.toMillis() + " ms by ICE, ")
                + sctp.smoothedRoundTripTime().toMillis() + " ms by SCTP",
            "  Windows: congestion " + bytes(sctp.congestionWindowBytes()) + ", client receive "
                + bytes(sctp.peerReceiveWindowBytes()),
            "  In flight: " + sctp.unackedDataCount() + " chunks",
            "  Sent: " + sctp.packetsSent() + " packets (" + sctp.messagesSent() + " messages), retransmitted "
                + sctp.packetsRetransmitted() + " packets (" + bytes(sctp.bytesRetransmitted()) + ")",
            "  Received: " + sctp.packetsReceived() + " packets (" + sctp.messagesReceived() + " messages)");
    }

    static String path(TransportPath path) {
        return type(path.localType()) + " -> " + type(path.remoteType());
    }

    private static String type(TransportPath.CandidateType type) {
        return type == TransportPath.CandidateType.UNKNOWN ? "unknown" : type.sdpName();
    }

    static String bytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024));
    }
}
