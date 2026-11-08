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

/** sessions_joincode.yml: the sign ins and registrations of the join code accounts. */
final class JoinCodeSessions {

    static final String FILE_NAME = "sessions_joincode.yml";

    private JoinCodeSessions() {
    }

    /** Reads every account; a malformed one goes to the handler, with its position counted from 1. */
    static List<JoinCodeAccount> read(Path file, BiConsumer<Integer, Exception> malformedEntryHandler) throws IOException {
        var accountsNode = YamlConfigurationLoader.builder().path(file).build().load().node("accounts");
        List<JoinCodeAccount> loadedAccounts = new ArrayList<>();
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
                JoinCodeAccount account = new JoinCodeAccount();
                account.refreshToken = node.node("refresh-token").getString();
                account.accessToken = node.node("access-token").getString();
                account.accessTokenExpires = node.node("access-token-expires").getLong(0);
                account.passcode = node.node("passcode").getString();
                account.serverToken = node.node("server-token").getString();
                account.connectionId = node.node("connection-id").getString();
                account.pmid = node.node("pmid").getString();
                account.extractTenantId();
                account.extractTokenClaims();
                if (account.passcode != null) {
                    account.humanReadableCode = DiscoveryClient.parseJoinCode(account.passcode);
                }
                loadedAccounts.add(account);
            } catch (Exception e) {
                malformedEntryHandler.accept(entry, e);
            }
        }
        return loadedAccounts;
    }

    static void write(Path file, List<JoinCodeAccount> accounts) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("# EduGeyser Join Code Sessions\n");
        sb.append("# Managed automatically. Do not edit.\n\n");
        sb.append("accounts:\n");
        for (JoinCodeAccount a : accounts) {
            if (a.awaitingFirstSignIn) {
                continue;
            }
            sb.append("  - refresh-token: ").append(quoted(a.refreshToken)).append("\n");
            sb.append("    access-token: ").append(quoted(a.accessToken)).append("\n");
            sb.append("    access-token-expires: ").append(a.accessTokenExpires).append("\n");
            sb.append("    passcode: ").append(quoted(a.passcode)).append("\n");
            sb.append("    server-token: ").append(quoted(a.serverToken)).append("\n");
            sb.append("    connection-id: ").append(quoted(a.connectionId)).append("\n");
            sb.append("    pmid: ").append(quoted(a.pmid)).append("\n");
        }
        AtomicFileWriter.writeString(file, sb.toString());
    }
}
