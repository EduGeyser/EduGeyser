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

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

/**
 * The calls the server list makes to the Minecraft Education dedicated server API (MESS). Entra
 * tokens authorize the registration and tooling calls; the server token authorizes the rest.
 */
final class MessClient {

    private static final String BASE = "https://dedicatedserver.minecrafteduservices.com";
    /**
     * The highest health MESS accepts. Its documentation says 0 to 3, but the API rejects 3 and
     * the client shows 2 as full health.
     */
    private static final int HEALTH_OPTIMAL = 2;

    private MessClient() {
    }

    /** A MESS server token, read from the JWT that register and fetch_token answer with. */
    record ServerToken(String jwt, String token, @Nullable String serverId, long expires) {

        static ServerToken parse(String jwtResponse) throws IOException {
            String jwt = jwtResponse.trim();
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) {
                throw new IOException("Invalid JWT response (got " + parts.length + " parts, expected 3)");
            }
            String payloadJson = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            JsonObject payload = JsonParser.parseString(payloadJson).getAsJsonObject();

            if (!payload.has("exp") || !payload.has("payload")) {
                throw new IOException("JWT payload missing required fields. Keys: " + payload.keySet());
            }
            long expires = payload.get("exp").getAsLong();
            JsonObject inner = payload.getAsJsonObject("payload");

            String token;
            if (inner.has("serverToken")) {
                token = inner.get("serverToken").getAsString();
            } else if (inner.has("ServerToken")) {
                token = inner.get("ServerToken").getAsString();
            } else {
                throw new IOException("JWT payload missing serverToken field. Keys: " + inner.keySet());
            }

            String serverId = null;
            if (inner.has("serverId")) {
                serverId = inner.get("serverId").getAsString();
            } else if (inner.has("ServerId")) {
                serverId = inner.get("ServerId").getAsString();
            }
            return new ServerToken(jwt, token, serverId, expires);
        }
    }

    static ServerToken register(String eduAccessToken) throws IOException {
        return ServerToken.parse(send(post(BASE + "/server/register"), eduAccessToken, EducationHttp.DEFAULT_TIMEOUT));
    }

    static ServerToken fetchToken(String eduAccessToken, String serverId) throws IOException {
        String url = BASE + "/server/fetch_token?serverId=" + URLEncoder.encode(serverId, StandardCharsets.UTF_8);
        return ServerToken.parse(send(EducationHttp.request(url).GET(), eduAccessToken, EducationHttp.DEFAULT_TIMEOUT));
    }

    static void editTenantSettings(String toolingAccessToken) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("DedicatedServerEnabled", true);
        body.addProperty("TeachersAllowed", true);
        body.addProperty("CrossTenantAllowed", true);
        send(json(BASE + "/tooling/edit_tenant_settings", body, Map.of()), toolingAccessToken, EducationHttp.DEFAULT_TIMEOUT);
    }

    static void editServerInfo(String toolingAccessToken, String serverId, @Nullable String serverName) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("ServerId", serverId);
        if (serverName != null && !serverName.isEmpty()) {
            body.addProperty("ServerName", serverName);
        }
        body.addProperty("Enabled", true);
        body.addProperty("IsBroadcasted", true);
        body.addProperty("SharingEnabled", true);
        body.addProperty("CrossTenantAllowed", true);
        send(json(BASE + "/tooling/edit_server_info", body, Map.of("api-version", "2.0")),
            toolingAccessToken, EducationHttp.DEFAULT_TIMEOUT);
    }

    /** @param endpoint the address players join at, as host:port */
    static void host(String serverToken, String endpoint) throws IOException {
        JsonObject transportInfo = new JsonObject();
        transportInfo.addProperty("ip", endpoint);
        JsonObject connectionInfo = new JsonObject();
        connectionInfo.addProperty("transportType", 0);
        connectionInfo.add("transportInfo", transportInfo);
        JsonObject body = new JsonObject();
        body.add("connectionInfo", connectionInfo);
        send(json(BASE + "/server/host", body, Map.of()), serverToken, EducationHttp.DEFAULT_TIMEOUT);
    }

    static void dehost(String serverToken, Duration timeout) throws IOException {
        send(post(BASE + "/server/dehost"), serverToken, timeout);
    }

    static void update(String serverToken, int playerCount, int maxPlayers) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("playerCount", playerCount);
        body.addProperty("maxPlayers", maxPlayers);
        body.addProperty("health", HEALTH_OPTIMAL);
        send(json(BASE + "/server/update", body, Map.of()), serverToken, EducationHttp.DEFAULT_TIMEOUT);
    }

    /** Also deletes the guest registrations of other tenants. */
    static void deleteRegistration(String toolingAccessToken, String serverId) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("ServerId", serverId);
        send(json(BASE + "/tooling/delete_server_registration", body, Map.of()), toolingAccessToken, EducationHttp.DEFAULT_TIMEOUT);
    }

    private static HttpRequest.Builder post(String url) {
        return EducationHttp.request(url)
            // HttpURLConnection sent this on empty POSTs by itself, and MESS was proven with it
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.noBody());
    }

    private static HttpRequest.Builder json(String url, JsonObject body, Map<String, String> headers) {
        HttpRequest.Builder builder = EducationHttp.request(url)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        headers.forEach(builder::header);
        return builder;
    }

    private static String send(HttpRequest.Builder builder, String bearerToken, Duration timeout) throws IOException {
        EducationHttp.Response response = EducationHttp.send(builder
            .header("Authorization", "Bearer " + bearerToken)
            .header("x-request-id", UUID.randomUUID().toString())
            .build(), timeout);
        if (response.failed()) {
            throw new IOException("HTTP " + response.status() + ": " + response.body());
        }
        return response.body();
    }
}
