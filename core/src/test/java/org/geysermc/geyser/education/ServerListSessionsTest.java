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
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ServerListSessionsTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void malformedAccountDoesNotPreventLaterAccountsFromLoading() throws IOException {
        Path sessions = temporaryDirectory.resolve("sessions_serverlist.yml");
        Files.writeString(sessions, """
                accounts:
                  - server-id: first
                    refresh-token: first-refresh
                  - this-entry-is-not-a-mapping
                  - server-id: third
                    refresh-token: third-refresh
                """);
        List<Integer> malformedEntries = new ArrayList<>();

        List<ServerListAccount> accounts = ServerListSessions.read(sessions,
                (entry, error) -> malformedEntries.add(entry));

        assertEquals(List.of(2), malformedEntries);
        assertEquals(2, accounts.size());
        assertEquals("first", accounts.get(0).serverId);
        assertEquals("first-refresh", accounts.get(0).refreshToken);
        assertEquals("third", accounts.get(1).serverId);
        assertEquals("third-refresh", accounts.get(1).refreshToken);
    }

    @Test
    void leavesOutAnAccountWhoseFirstSignInHasNotCompleted() throws IOException {
        Path sessions = temporaryDirectory.resolve("sessions.yml");
        ServerListAccount signedIn = new ServerListAccount();
        signedIn.refreshToken = "signed-in";
        ServerListAccount pending = new ServerListAccount();
        pending.awaitingFirstSignIn = true;

        ServerListSessions.write(sessions, List.of(signedIn, pending));
        List<ServerListAccount> accounts = ServerListSessions.read(sessions, (entry, error) -> { });

        assertEquals(1, accounts.size());
        assertEquals("signed-in", accounts.get(0).refreshToken);
    }
}
