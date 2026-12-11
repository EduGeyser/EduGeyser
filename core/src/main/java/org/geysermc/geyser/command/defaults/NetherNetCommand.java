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

package org.geysermc.geyser.command.defaults;

import io.github.sendablemetatype.netty.channel.nethernet.NetherNetChannel;
import io.github.sendablemetatype.netty.channel.nethernet.engine.IceEndpoint;
import io.github.sendablemetatype.netty.channel.nethernet.nxs.ProviderClient;
import io.github.sendablemetatype.netty.channel.nethernet.nxs.ServerStatus;
import io.github.sendablemetatype.netty.channel.nethernet.nxs.host.DiagnosticResult;
import io.github.sendablemetatype.netty.channel.nethernet.nxs.transport.AddressFamily;
import io.netty.util.NetUtil;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.util.TriState;
import org.geysermc.geyser.command.GeyserCommand;
import org.geysermc.geyser.command.GeyserCommandSource;
import org.geysermc.geyser.network.nethernet.NetherNetConnectionStats;
import org.geysermc.geyser.network.nethernet.NetherNetNxs;
import org.geysermc.geyser.network.nethernet.NetherNetServer;
import org.geysermc.geyser.network.nethernet.NethernetManagerImpl;
import org.geysermc.geyser.session.GeyserSession;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import static org.incendo.cloud.parser.standard.StringParser.greedyStringParser;
import static org.incendo.cloud.parser.standard.StringParser.stringParser;

/**
 * {@code geyser nethernet}: what NetherNet's signaling does, from the console only, as upstream Geyser's command.
 * {@code status} and {@code action} concern the signaling service (NXS), {@code advertised} every source,
 * {@code diagnostics} the ICE port and NXS, and {@code stats} each player's connection.
 */
public class NetherNetCommand extends GeyserCommand {
    private static final String ARGUMENTS = "arguments";
    private static final String PLAYER = "player";
    private static final String NXS_NOT_RUNNING = "The signaling service (NXS) is not running.";
    /** How long {@code stats} waits for the engine's answer about one connection. */
    private static final long STATS_WAIT_MILLIS = 2000;

    private final GeyserImpl geyser;

    public NetherNetCommand(GeyserImpl geyser, String name, String description, String permission) {
        super(name, description, permission, TriState.NOT_SET);
        this.geyser = geyser;
    }

    @Override
    public void register(CommandManager<GeyserCommandSource> manager) {
        manager.command(baseBuilder(manager).handler(this::execute));
        manager.command(baseBuilder(manager)
            .literal("status")
            .optional(ARGUMENTS, greedyStringParser())
            .handler(this::status));
        manager.command(baseBuilder(manager).literal("action").handler(this::action));
        manager.command(baseBuilder(manager).literal("diagnostics").handler(this::diagnostics));
        manager.command(baseBuilder(manager).literal("advertised").handler(this::advertised));
        manager.command(baseBuilder(manager)
            .literal("stats")
            .optional(PLAYER, stringParser())
            .handler(this::stats));
    }

    @Override
    public void execute(CommandContext<GeyserCommandSource> context) {
        context.sender().sendMessage("Usage: " + rootCommand() + " " + name() + " <status | action | diagnostics | advertised | stats>");
    }

    /**
     * Shows or replaces the listing the signaling service shows for this server
     */
    private void status(CommandContext<GeyserCommandSource> context) {
        GeyserCommandSource source = context.sender();
        NetherNetNxs nxs = nxs(source);
        if (nxs == null) {
            return;
        }

        String[] args = context.<String>optional(ARGUMENTS).map(value -> value.trim().split("\\s+")).orElse(new String[0]);
        try {
            if (args.length == 0) {
                source.sendMessage(GeyserImpl.GSON.toJson(nxs.serverStatus()));
            } else if (args.length == 1 && args[0].equals("automatic")) {
                nxs.restoreAutomaticServerStatus();
                source.sendMessage("Automatic Geyser status restored.");
            } else if (args.length == 2 && args[0].equals("set") && args[1].length() <= 4096) {
                String json = new String(Base64.getUrlDecoder().decode(args[1]), StandardCharsets.UTF_8);
                nxs.setServerStatus(GeyserImpl.GSON.fromJson(json, ServerStatus.class));
                source.sendMessage("Complete provider status queued.");
            } else {
                source.sendMessage("Usage: " + rootCommand() + " " + name() + " status [automatic | set <base64url JSON snapshot>]");
            }
        } catch (RuntimeException invalid) {
            source.sendMessage("Invalid complete server status snapshot.");
        }
    }

    /**
     * Fetches the signaling service's current link for the operator, such as one to claim this server, into its file
     */
    private void action(CommandContext<GeyserCommandSource> context) {
        GeyserCommandSource source = context.sender();
        NetherNetNxs nxs = nxs(source);
        if (nxs == null) {
            return;
        }
        ProviderClient client = nxs.client();
        if (client == null) {
            source.sendMessage(NXS_NOT_RUNNING);
            return;
        }
        client.operatorAction().whenComplete((action, failure) -> {
            if (failure != null) {
                source.sendMessage("Could not get a link from the signaling service: " + NetherNetNxs.failure(failure));
                return;
            }
            try {
                String message = nxs.storeOperatorAction(action);
                source.sendMessage(message != null ? message : "The signaling service has no link for you right now.");
            } catch (IOException e) {
                source.sendMessage("Could not keep the link in a file: " + e.getMessage());
            }
        });
    }

    /**
     * Shows which local addresses the ICE port is open on and which it could not be opened on. With NXS, also where
     * NXS takes its players, what it could not report, the connectivity checks the service ran, and whether the
     * service routes players here
     */
    private void diagnostics(CommandContext<GeyserCommandSource> context) {
        GeyserCommandSource source = context.sender();
        NethernetManagerImpl manager = manager(source);
        if (manager == null) {
            return;
        }
        // The engine answers on its own thread, which must not block, and the command may run on the server thread,
        // which must not wait. The other lines follow the ICE port's, to keep their order.
        manager.iceSockets().whenCompleteAsync((sockets, failure) -> {
            source.sendMessage(failure == null ? iceSockets(sockets)
                : "Could not ask the ICE port which addresses it is open on: " + engineFailure(failure) + ".");
            nxsDiagnostics(source, manager);
        }, geyser.getScheduledThread());
    }

    private void nxsDiagnostics(GeyserCommandSource source, NethernetManagerImpl manager) {
        NetherNetNxs nxs = manager.nxs();
        ProviderClient client = nxs == null ? null : nxs.client();
        if (client == null) {
            if (geyser.config().bedrock().signaling().mode().nxs()) {
                source.sendMessage(NXS_NOT_RUNNING);
            }
            return;
        }

        InetSocketAddress ice = manager.iceAddress();
        if (ice != null) {
            source.sendMessage("NXS players connect to UDP " + NetUtil.toSocketAddressString(ice) + ".");
        }
        source.sendMessage("Game outcomes the signaling service did not take: " + nxs.gameOutcomes().droppedEvents() + ".");
        source.sendMessage(connectivityChecks(nxs.pollDiagnosticResults()));
        client.readiness().whenComplete((ready, failure) -> source.sendMessage(failure != null
            ? "Could not ask the signaling service whether it routes players here: " + NetherNetNxs.failure(failure)
            : ready.routable() ? "The signaling service routes players to this server."
            : "The signaling service does not route players to this server: " + String.join(", ", ready.reasons()) + "."));
    }

    /**
     * Prints the addresses each running signaling source sends to joining players
     */
    private void advertised(CommandContext<GeyserCommandSource> context) {
        GeyserCommandSource source = context.sender();
        NethernetManagerImpl manager = manager(source);
        if (manager == null) {
            return;
        }

        NetherNetServer.Announced announced = manager.announced();
        if (announced != null) {
            source.sendMessage(announced(announced, manager.httpSignalingAddress() != null));
        }

        NetherNetNxs nxs = manager.nxs();
        NetherNetNxs.Published published = nxs == null ? null : nxs.published();
        if (published != null) {
            source.sendMessage(nxsPublished(published.endpoints()));
        } else if (geyser.config().bedrock().signaling().mode().nxs()) {
            source.sendMessage(NXS_NOT_RUNNING);
        }
    }

    /**
     * Show how the connection of each NetherNet player is doing: a line each, or everything for one player
     */
    private void stats(CommandContext<GeyserCommandSource> context) {
        GeyserCommandSource source = context.sender();
        if (manager(source) == null) {
            return;
        }

        String player = context.<String>optional(PLAYER).orElse(null);
        List<CompletableFuture<@Nullable String>> lines = new ArrayList<>();
        for (GeyserSession session : geyser.getSessionManager().getAllSessions()) {
            String name = session.bedrockUsername();
            if (player != null && !player.equalsIgnoreCase(name)) {
                continue;
            }
            if (!(session.getUpstream().getSession().getPeer().getChannel() instanceof NetherNetChannel channel)) {
                continue;
            }
            lines.add(NetherNetConnectionStats.of(channel).toCompletableFuture()
                .orTimeout(STATS_WAIT_MILLIS, TimeUnit.MILLISECONDS)
                .handle((stats, failure) -> {
                    if (failure != null) {
                        return name + ": could not read the connection's metrics: " + engineFailure(failure) + ".";
                    }
                    // No line while the connection has no SCTP association
                    return stats == null ? null : player == null ? stats.summary(name) : stats.details(name);
                }));
        }

        // The engine answers on its own thread, which must not block, and the command may run on the server thread,
        // which must not wait.
        CompletableFuture.allOf(lines.toArray(CompletableFuture[]::new)).thenRunAsync(() -> {
            List<String> known = lines.stream().map(CompletableFuture::join).filter(Objects::nonNull).toList();
            if (known.isEmpty()) {
                source.sendMessage(player == null ? "No players are connected over NetherNet." : player + " is not connected over NetherNet.");
            }
            known.forEach(source::sendMessage);
        }, geyser.getScheduledThread());
    }

    /** What this server's own answers announce, over HTTP signaling when it runs, and over Xbox signaling. */
    static String announced(NetherNetServer.Announced announced, boolean httpSignaling) {
        String subject = httpSignaling ? "HTTP and Xbox signaling advertise" : "Xbox signaling advertises";
        if (!announced.advertised().isEmpty()) {
            return subject + " " + join(announced.advertised()) + ".";
        }
        String own = subject + " this machine's own addresses";
        if (!announced.stunDiscovery()) {
            return own + ". STUN discovery is off.";
        }
        return announced.discovered().isEmpty()
            ? own + ". STUN discovery has not found a public address yet."
            : own + ", and " + join(announced.discovered()) + " found with STUN.";
    }

    static String nxsPublished(ProviderClient.@Nullable PublishedEndpoints published) {
        if (published == null) {
            return "The signaling service has confirmed no addresses right now.";
        }
        String message = published.endpoints().isEmpty()
            ? "The signaling service publishes no addresses."
            : "The signaling service publishes " + join(published.endpoints()) + ".";
        if (published.assistedFamilies().isEmpty()) {
            return message;
        }
        return message + " Assisted joins are offered over "
            + published.assistedFamilies().stream().sorted(Comparator.comparingInt(AddressFamily::number))
                .map(family -> "IPv" + family.number()).collect(Collectors.joining(" and ")) + ".";
    }

    private static String engineFailure(Throwable failure) {
        return failure instanceof TimeoutException ? "the engine did not answer in time" : NetherNetNxs.failure(failure);
    }

    /**
     * Which local addresses the ICE port is open on, and which it could not be opened on and why. The port opens on
     * an address the first time a connection, or STUN discovery, uses it.
     */
    static String iceSockets(IceEndpoint.Sockets sockets) {
        if (sockets.bound().isEmpty() && sockets.failed().isEmpty()) {
            return "The ICE port is not open on any address yet: it opens on an address the first time a connection or STUN "
                + "discovery uses it.";
        }
        String open = sockets.bound().isEmpty()
            ? "The ICE port is not open on any address."
            : "The ICE port is open on UDP " + join(sockets.bound()) + ".";
        if (sockets.failed().isEmpty()) {
            return open;
        }
        return open + " It could not be opened on " + sockets.failed().stream()
            .map(failure -> NetUtil.toSocketAddressString(failure.address()) + " (" + failure.reason() + ")")
            .collect(Collectors.joining(", ")) + ".";
    }

    /** The connectivity checks the service ran since the last look, by how they ended. */
    static String connectivityChecks(List<DiagnosticResult> results) {
        if (results.isEmpty()) {
            return "No connectivity checks since the last look.";
        }
        Map<DiagnosticResult.Outcome, Long> outcomes = results.stream()
            .collect(Collectors.groupingBy(DiagnosticResult::outcome, TreeMap::new, Collectors.counting()));
        return "Connectivity checks since the last look: " + outcomes.entrySet().stream()
            .map(entry -> entry.getValue() + " " + entry.getKey())
            .collect(Collectors.joining(", ")) + ".";
    }

    private static String join(List<InetSocketAddress> addresses) {
        return addresses.stream().map(NetUtil::toSocketAddressString).collect(Collectors.joining(", "));
    }

    /**
     * @return the running NetherNet manager, or null (after telling the source) if unavailable to this source
     */
    private @Nullable NethernetManagerImpl manager(GeyserCommandSource source) {
        if (!source.isConsole()) {
            source.sendMessage("This operation requires the server console.");
            return null;
        }
        if (!(geyser.nethernetManager() instanceof NethernetManagerImpl manager) || !manager.isRunning()) {
            source.sendMessage("NetherNet is not running.");
            return null;
        }
        return manager;
    }

    /**
     * @return NXS, or null (after telling the source) if unavailable to this source
     */
    private @Nullable NetherNetNxs nxs(GeyserCommandSource source) {
        NethernetManagerImpl manager = manager(source);
        if (manager == null) {
            return null;
        }
        NetherNetNxs nxs = manager.nxs();
        if (nxs == null) {
            source.sendMessage(NXS_NOT_RUNNING);
        }
        return nxs;
    }
}
