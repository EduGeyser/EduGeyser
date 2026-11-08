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

import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import static org.geysermc.geyser.education.SessionYaml.quoted;

/** sessions_serverlist.yml: the sign ins and registrations of the server list accounts. */
final class ServerListSessions {

    static final String FILE_NAME = "sessions_serverlist.yml";

    private ServerListSessions() {
    }

    /** Reads every account; a malformed one goes to the handler, with its position counted from 1. */
    static List<ServerListAccount> read(Path file, BiConsumer<Integer, Exception> malformedEntryHandler) throws IOException {
        var accountsNode = YamlConfigurationLoader.builder().path(file).build().load().node("accounts");
        List<ServerListAccount> loadedAccounts = new ArrayList<>();
        if (!accountsNode.isList()) {
            return loadedAccounts;
        }

        int entry = 0;
        for (var node : accountsNode.childrenList()) {
            entry++;
            try {
                if (!node.isMap()) {
                    throw new IllegalArgumentException("account entry must be a mapping");
                }
                ServerListAccount account = new ServerListAccount();
                account.serverId = node.node("server-id").getString();
                account.refreshToken = node.node("refresh-token").getString();
                account.accessToken = node.node("access-token").getString();
                account.accessTokenExpires = node.node("access-token-expires").getLong(0);
                account.eduRefreshToken = node.node("edu-refresh-token").getString();
                account.eduAccessToken = node.node("edu-access-token").getString();
                account.eduAccessTokenExpires = node.node("edu-access-token-expires").getLong(0);
                account.serverToken = node.node("server-token").getString();
                account.serverTokenJwt = node.node("server-token-jwt").getString();
                account.serverTokenExpires = node.node("server-token-expires").getLong(0);
                account.extractTenantId();
                account.extractTokenClaims();
                loadedAccounts.add(account);
            } catch (Exception e) {
                malformedEntryHandler.accept(entry, e);
            }
        }
        return loadedAccounts;
    }

    static void write(Path file, List<ServerListAccount> accounts) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("# EduGeyser Server List Sessions\n");
        sb.append("# Managed automatically. Do not edit.\n\n");
        sb.append("accounts:\n");
        for (ServerListAccount a : accounts) {
            if (a.awaitingFirstSignIn) {
                continue;
            }
            sb.append("  - server-id: ").append(quoted(a.serverId)).append("\n");
            sb.append("    refresh-token: ").append(quoted(a.refreshToken)).append("\n");
            sb.append("    access-token: ").append(quoted(a.accessToken)).append("\n");
            sb.append("    access-token-expires: ").append(a.accessTokenExpires).append("\n");
            sb.append("    edu-refresh-token: ").append(quoted(a.eduRefreshToken)).append("\n");
            sb.append("    edu-access-token: ").append(quoted(a.eduAccessToken)).append("\n");
            sb.append("    edu-access-token-expires: ").append(a.eduAccessTokenExpires).append("\n");
            sb.append("    server-token: ").append(quoted(a.serverToken)).append("\n");
            sb.append("    server-token-jwt: ").append(quoted(a.serverTokenJwt)).append("\n");
            sb.append("    server-token-expires: ").append(a.serverTokenExpires).append("\n");
        }
        AtomicFileWriter.writeString(file, sb.toString());
    }
}
