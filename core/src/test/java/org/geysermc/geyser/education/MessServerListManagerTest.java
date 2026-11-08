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

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessServerListManagerTest {

    @Test
    void acceptsTokensFromTheSameTenant() {
        String tenantId = "03b5e7a1-cb09-4417-9e1a-c686b440b2c5";

        assertDoesNotThrow(() -> MessServerListManager.validateMatchingTenants(
                tokenWithTenant(tenantId), tokenWithTenant(tenantId.toUpperCase())));
    }

    @Test
    void rejectsTokensFromDifferentTenants() {
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> MessServerListManager.validateMatchingTenants(
                        tokenWithTenant("03b5e7a1-cb09-4417-9e1a-c686b440b2c5"),
                        tokenWithTenant("947c132d-8d16-4f4e-a05b-183892904149")));

        assertTrue(exception.getMessage().contains("different tenants"));
    }

    @Test
    void rejectsTokenWithoutTenantClaim() {
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> MessServerListManager.validateMatchingTenants(
                        tokenWithPayload("{}"),
                        tokenWithTenant("03b5e7a1-cb09-4417-9e1a-c686b440b2c5")));

        assertTrue(exception.getMessage().contains("tooling sign-in token"));
    }

    @Test
    void rejectsMalformedToken() {
        assertThrows(IllegalStateException.class,
                () -> MessServerListManager.validateMatchingTenants(
                        "not-a-jwt",
                        tokenWithTenant("03b5e7a1-cb09-4417-9e1a-c686b440b2c5")));
    }

    @Test
    void reportedPlayerCountStaysBelowTheMaximum() {
        assertEquals(0, MessServerListManager.reportedPlayerCount(0, 40));
        assertEquals(12, MessServerListManager.reportedPlayerCount(12, 40));
        assertEquals(39, MessServerListManager.reportedPlayerCount(40, 40));
        assertEquals(39, MessServerListManager.reportedPlayerCount(250, 40));
        assertEquals(0, MessServerListManager.reportedPlayerCount(5, 1));
    }

    private static String tokenWithTenant(String tenantId) {
        return tokenWithPayload("{\"tid\":\"" + tenantId + "\"}");
    }

    private static String tokenWithPayload(String payload) {
        String encodedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return "header." + encodedPayload + ".signature";
    }
}
