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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserLogger;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Client for Education Edition's Discovery API.
 * Handles join code registration, heartbeats, and dehosting.
 */
class DiscoveryClient {

    private static final String DISCOVERY_BASE = "https://discovery.minecrafteduservices.com";
    // The build an Education 26.33 client names in its sign in to Minecraft Education Services,
    // captured 2026-11-20. A 26.32 client's /host request, captured earlier, named 12632000, so
    // the number follows the game version: 1.26.33.0.
    private static final int BUILD_NUMBER = 12633000;
    // Discovery may reject joins when playerCount reaches maxPlayers. EduGeyser
    // deliberately leaves authoritative capacity enforcement to the backend,
    // so keep the initial reported count (1) safely below this protocol value.
    private static final int HOST_MAX_PLAYERS = 40;

    /**
     * Outcome of a heartbeat, classified so callers can tell a dead registration
     * from a transient failure. A registration is dead when the API rejects our
     * credentials (401/403, the serverToken expires 10 days after issue) or no
     * longer knows the host (404). Auth is checked before host existence, so an
     * expired token reports 401 forever and the 404 underneath is never visible.
     * Anything else (timeouts, 5xx) is transient and worth retrying as is.
     */
    public enum HeartbeatResult {
        OK,
        REGISTRATION_DEAD,
        TRANSIENT
    }

    /**
     * A heartbeat's outcome. Callers word the failure themselves: a refused heartbeat is often
     * an expired join code, which is no malfunction.
     *
     * @param failure what the service or the network answered, null after a heartbeat that worked
     */
    record Heartbeat(HeartbeatResult result, @Nullable String failure) {
    }

    /** IOException carrying the HTTP status code so callers can classify failures. */
    public static class HttpStatusException extends IOException {
        final int status;

        HttpStatusException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    // Join code symbol names (index 0-17)
    private static final String[] CODE_SYMBOLS = {
        "Book", "Balloon", "Rail", "Alex", "Cookie", "Fish", "Agent", "Cake", "Pickaxe",
        "WaterBucket", "Steve", "Apple", "Carrot", "Panda", "Sign", "Potion", "Map", "Llama"
    };

    private final Consumer<String> infoLogger;
    private final Consumer<String> warningLogger;
    private final Consumer<String> errorLogger;
    private final String msAccessToken;
    private final Transport transport;

    private volatile @Nullable String serverToken;
    private volatile @Nullable String passcode;

    DiscoveryClient(GeyserLogger logger, String msAccessToken) {
        this(logger::info, logger::warning, logger::error, msAccessToken, DiscoveryClient::post);
    }

    DiscoveryClient(Consumer<String> infoLogger, Consumer<String> warningLogger,
                    Consumer<String> errorLogger, String msAccessToken, Transport transport) {
        this.infoLogger = infoLogger;
        this.warningLogger = warningLogger;
        this.errorLogger = errorLogger;
        this.msAccessToken = msAccessToken;
        this.transport = transport;
    }

    /**
     * Register with Discovery to get a join code.
     * @param nethernetId the Nethernet server ID
     * @param serverName display name for the world
     * @param serverDetails host username
     * @return the parsed join code string (e.g. "Book, Balloon, Rail, Alex"), or null on failure
     */
    public @Nullable String host(String nethernetId, String serverName, String serverDetails) {
        try {
            JsonObject body = new JsonObject();
            body.addProperty("build", BUILD_NUMBER);
            body.addProperty("locale", "en_US");
            body.addProperty("maxPlayers", HOST_MAX_PLAYERS);
            body.addProperty("networkId", nethernetId);
            body.addProperty("playerCount", 1);
            body.addProperty("protocolVersion", 1);
            body.addProperty("serverDetails", serverDetails);
            body.addProperty("serverName", serverName);
            body.addProperty("transportType", 2);

            JsonObject response = transport.post(request(
                    DISCOVERY_BASE + "/host", msAccessToken, body.toString(), true));

            if (response == null || !response.has("serverToken") || !response.has("passcode")) {
                errorLogger.accept("[Discovery] /host response missing serverToken or passcode");
                return null;
            }

            this.serverToken = response.get("serverToken").getAsString();
            this.passcode = response.get("passcode").getAsString();

            return parseJoinCode(passcode);
        } catch (IOException e) {
            errorLogger.accept("[Discovery] Failed to host: " + e.getMessage());
            return null;
        }
    }

    /**
     * Send a heartbeat to keep the join code alive.
     * Should be called every 100 seconds.
     */
    public Heartbeat heartbeat() {
        if (serverToken == null || passcode == null) {
            return new Heartbeat(HeartbeatResult.TRANSIENT, "no registration to keep alive");
        }
        try {
            JsonObject body = new JsonObject();
            body.addProperty("build", BUILD_NUMBER);
            body.addProperty("locale", "en_US");
            body.addProperty("passcode", passcode);
            body.addProperty("protocolVersion", 1);
            body.addProperty("transportType", 2);

            transport.post(request(DISCOVERY_BASE + "/heartbeat", serverToken, body.toString(), false));
            return new Heartbeat(HeartbeatResult.OK, null);
        } catch (HttpStatusException e) {
            boolean dead = e.status == 401 || e.status == 403 || e.status == 404;
            return new Heartbeat(dead ? HeartbeatResult.REGISTRATION_DEAD : HeartbeatResult.TRANSIENT, e.getMessage());
        } catch (IOException e) {
            return new Heartbeat(HeartbeatResult.TRANSIENT, e.getMessage());
        }
    }

    /**
     * Sends the world and host name of a registration again, with the player count and maximum
     * that {@link #host} registers. The request is the one an Education 26.33 client sends right
     * after hosting (captured 2026-11-20).
     */
    public void update(String serverName, String serverDetails) throws IOException {
        if (serverToken == null || passcode == null) {
            throw new IOException("no registration to update");
        }
        JsonObject body = new JsonObject();
        body.addProperty("build", BUILD_NUMBER);
        body.addProperty("locale", "en_US");
        body.addProperty("maxPlayers", HOST_MAX_PLAYERS);
        body.addProperty("passcode", passcode);
        body.addProperty("playerCount", 1);
        body.addProperty("protocolVersion", 1);
        body.addProperty("serverDetails", serverDetails);
        body.addProperty("serverName", serverName);

        transport.post(request(DISCOVERY_BASE + "/update", serverToken, body.toString(), false));
    }

    /**
     * Remove the join code from Discovery.
     */
    public void dehost() {
        if (serverToken == null || passcode == null) return;
        try {
            JsonObject body = new JsonObject();
            body.addProperty("build", BUILD_NUMBER);
            body.addProperty("locale", "en_US");
            body.addProperty("passcode", passcode);
            body.addProperty("protocolVersion", 1);

            transport.post(request(DISCOVERY_BASE + "/dehost", serverToken, body.toString(), false));
            infoLogger.accept("[Discovery] Dehosted successfully");
        } catch (IOException e) {
            warningLogger.accept("[Discovery] Dehost failed: " + e.getMessage());
        }
    }

    public @Nullable String getServerToken() { return serverToken; }
    public @Nullable String getPasscode() { return passcode; }

    public void setServerToken(String token) { this.serverToken = token; }
    public void setPasscode(String passcode) { this.passcode = passcode; }

    // ---- Join Code Parsing ----

    /**
     * Converts a passcode like "10,13,5,1,17" to "Steve, Panda, Fish, Balloon, Llama"
     */
    public static String parseJoinCode(String passcode) {
        String[] parts = passcode.split(",");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            int idx;
            try {
                idx = Integer.parseInt(parts[i].trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid join-code symbol at position " + (i + 1), e);
            }
            if (idx < 0 || idx >= CODE_SYMBOLS.length) {
                throw new IllegalArgumentException("Join-code symbol out of range at position " + (i + 1) + ": " + idx);
            }
            if (i > 0) sb.append(", ");
            sb.append(CODE_SYMBOLS[idx]);
        }
        return sb.toString();
    }

    /**
     * Creates a share link from a passcode.
     * Format: https://education.minecraft.net/joinworld/{base64(passcode)}
     */
    public static String createShareLink(String passcode) {
        String encoded = Base64.getEncoder().encodeToString(passcode.getBytes(StandardCharsets.UTF_8));
        return "https://education.minecraft.net/joinworld/" + encoded;
    }

    // ---- HTTP Transport ----

    /**
     * @param jsonBody the body without the line feed that ends it. The client's JSON writer ends
     *                 every body with one: the Content-Length of an Education 26.33 client's
     *                 /host, /update and /heartbeat is one more than their text (captured 2026-11-20).
     */
    private static DiscoveryRequest request(String url, String bearerToken,
                                            String jsonBody, boolean expectsJsonResponse) {
        return new DiscoveryRequest(url, Map.of(
                "Content-Type", "application/json",
                "Authorization", "Bearer " + bearerToken,
                "api-version", "2.0",
                "User-Agent", "libhttpclient/1.0.0.0"
        ), jsonBody + "\n", expectsJsonResponse);
    }

    private static @Nullable JsonObject post(DiscoveryRequest request) throws IOException {
        HttpRequest.Builder builder = EducationHttp.request(request.url())
            .POST(HttpRequest.BodyPublishers.ofString(request.jsonBody(), StandardCharsets.UTF_8));
        request.headers().forEach(builder::header);
        EducationHttp.Response response = EducationHttp.send(builder.build());
        if (response.failed()) {
            throw new HttpStatusException(response.status(), "HTTP " + response.status() + ": " + response.body());
        }
        return request.expectsJsonResponse() ? JsonParser.parseString(response.body()).getAsJsonObject() : null;
    }

    record DiscoveryRequest(String url, Map<String, String> headers,
                            String jsonBody, boolean expectsJsonResponse) {
    }

    @FunctionalInterface
    interface Transport {
        @Nullable JsonObject post(DiscoveryRequest request) throws IOException;
    }
}
