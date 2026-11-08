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
 * Holds the session state for a single join code registration.
 * Each account corresponds to one education tenant. Join codes are tenant-scoped.
 * All accounts' Discovery registrations point to the same connection ID
 * owned by Geyser's Nethernet server.
 */
class JoinCodeAccount {
    // Auth state (from device code OAuth flow)
    volatile @Nullable String refreshToken;
    volatile @Nullable String accessToken;
    volatile long accessTokenExpires;

    // Discovery state. The registered networkId is the envelope built from
    // connectionId and pmid; they are persisted separately because they have
    // different owners: the connection id number is user editable in
    // connection-id.yml, while the pmid follows Geyser's internal PlayFab
    // account identity. A change in either half invalidates the registration.
    volatile @Nullable String passcode;
    volatile @Nullable String serverToken;
    volatile @Nullable String connectionId;
    volatile @Nullable String pmid;

    // Runtime (not persisted)
    volatile @Nullable String tenantId;
    volatile @Nullable String upn;
    volatile @Nullable String humanReadableCode;
    volatile @Nullable DiscoveryClient discoveryClient;
    volatile boolean active = false;
    volatile boolean rehosting = false;
    /**
     * Added with {@code /edu joincode add}, and its sign in has not completed yet. Such an account is not saved,
     * so a sign in abandoned by a shutdown does not ask for a new one on every later start.
     */
    volatile boolean awaitingFirstSignIn = false;

    /**
     * Extract the tenant ID from the Discovery server token (first pipe segment).
     */
    void extractTenantId() {
        if (serverToken != null && serverToken.contains("|")) {
            tenantId = serverToken.split("\\|")[0];
        }
    }

    /**
     * Extract UPN and tenant ID from the access token JWT payload.
     */
    void extractTokenClaims() {
        if (accessToken == null) return;
        try {
            String[] parts = accessToken.split("\\.");
            if (parts.length < 2) return;
            String padded = parts[1];
            while (padded.length() % 4 != 0) padded += "=";
            String json = new String(Base64.getUrlDecoder().decode(padded), StandardCharsets.UTF_8);
            JsonObject claims = JsonParser.parseString(json).getAsJsonObject();
            if (claims.has("upn")) {
                upn = claims.get("upn").getAsString();
            } else if (claims.has("preferred_username")) {
                upn = claims.get("preferred_username").getAsString();
            }
            if (claims.has("tid")) {
                tenantId = claims.get("tid").getAsString();
            }
        } catch (Exception ignored) {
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
