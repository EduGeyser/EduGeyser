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

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Holds the session state for a single MESS server list registration.
 * Each account corresponds to one Global Admin M365 tenant.
 * Global config (server-name, server-ip, server-port, max-players) is NOT stored here -
 * it lives in serverlist_config.yml and is read by MessServerListManager.
 */
class ServerListAccount {
    // Auth state
    volatile @Nullable String serverId;
    volatile @Nullable String refreshToken;
    volatile @Nullable String accessToken;
    volatile long accessTokenExpires;
    volatile @Nullable String eduRefreshToken;
    volatile @Nullable String eduAccessToken;
    volatile long eduAccessTokenExpires;
    volatile @Nullable String serverToken;
    volatile @Nullable String serverTokenJwt;
    volatile long serverTokenExpires;

    // Runtime
    volatile @Nullable String tenantId;
    volatile @Nullable String upn;
    volatile boolean active = false;
    /**
     * Added with {@code /edu serverlist add}, and its two sign ins have not completed yet. Such an account is not saved,
     * so a sign in abandoned by a shutdown does not ask for a new one on every later start.
     */
    volatile boolean awaitingFirstSignIn = false;
    /**
     * Removed with {@code /edu serverlist remove}. Registering and hosting stop at their next
     * step, and the removal cleans up what they created. Both hold the account's monitor for
     * their requests to MESS, so the cleanup never runs in the middle of a registration.
     */
    volatile boolean removed = false;

    // Update cadence: the player count last successfully reported to MESS and when.
    // -1 forces a send on the first tick after hosting.
    volatile int lastSentPlayerCount = -1;
    volatile long lastSuccessfulUpdateMillis;

    /**
     * Extract the tenant ID from the server token (first pipe segment).
     */
    void extractTenantId() {
        if (serverToken != null && serverToken.contains("|")) {
            tenantId = serverToken.split("\\|")[0];
        }
    }

    /**
     * Extract UPN and tenant ID from access token JWT payloads.
     * Tries both tooling and edu tokens since either may contain the UPN.
     */
    void extractTokenClaims() {
        extractClaimsFromToken(accessToken);
        extractClaimsFromToken(eduAccessToken);
    }

    private void extractClaimsFromToken(@Nullable String token) {
        JsonObject claims = parseTokenClaims(token);
        if (claims == null) return;
        if (upn == null) {
            if (claims.has("upn")) {
                upn = claims.get("upn").getAsString();
            } else if (claims.has("preferred_username")) {
                upn = claims.get("preferred_username").getAsString();
            }
        }
        if (tenantId == null && claims.has("tid")) {
            tenantId = claims.get("tid").getAsString();
        }
    }

    static @Nullable String extractTenantIdFromToken(@Nullable String token) {
        JsonObject claims = parseTokenClaims(token);
        return claims != null && claims.has("tid") ? claims.get("tid").getAsString() : null;
    }

    private static @Nullable JsonObject parseTokenClaims(@Nullable String token) {
        if (token == null) return null;
        try {
            String[] parts = token.split("\\.");
            if (parts.length < 2) return null;
            String padded = parts[1];
            while (padded.length() % 4 != 0) padded += "=";
            String json = new String(Base64.getUrlDecoder().decode(padded), StandardCharsets.UTF_8);
            return JsonParser.parseString(json).getAsJsonObject();
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * Display label: UPN if available, otherwise tenant ID, otherwise "unknown".
     */
    String displayLabel() {
        if (upn != null) return upn;
        if (tenantId != null) return tenantId;
        return "unknown";
    }
}
