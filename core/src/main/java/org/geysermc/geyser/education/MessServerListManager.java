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

import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.GeyserLogger;
import org.geysermc.geyser.api.command.CommandSource;
import org.geysermc.geyser.network.nethernet.NethernetManagerImpl;
import org.geysermc.geyser.ping.GeyserPingInfo;
import org.geysermc.geyser.ping.IGeyserPingPassthrough;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Manages multiple MESS server list registrations.
 * Each account represents a Global Admin M365 tenant whose server list
 * will show this server.
 */
class MessServerListManager {

    private static final String LOG_PREFIX = "[EduServerList] ";
    private static final long TOKEN_EXPIRY_BUFFER_SECONDS = 60;
    private static final long RESTORE_RETRY_INTERVAL_SECONDS = 100;
    // Dehosting at shutdown is a courtesy: MESS drops a server from the list on
    // its own once its updates stop. It therefore never gets more than a moment
    // of the server's shutdown, however slow or hung the remote side is.
    private static final long SHUTDOWN_QUIESCENCE_BUDGET_MILLIS = 1000;
    private static final long SHUTDOWN_DEHOST_BUDGET_MILLIS = 2000;
    private static final Duration SHUTDOWN_HTTP_TIMEOUT = Duration.ofMillis(1500);
    // The server list tile only changes visually with the player count, so updates are
    // sent on change. MESS quietly decays the DISPLAYED health of servers whose last
    // update is stale (Mid after a few minutes, Poor near five, offline at 1 hour), so
    // the keepalive must stay under the first decay step; 2 minutes holds full health.
    private static final long UPDATE_KEEPALIVE_MILLIS = TimeUnit.MINUTES.toMillis(2);
    private final GeyserImpl geyser;
    private final GeyserLogger logger;
    private final Path dataFolder;
    private final ScheduledExecutorService scheduler;
    private final EntraOAuthClient oauthClient;
    private final Object configFileLock = new Object();
    private final List<ServerListAccount> accounts = new CopyOnWriteArrayList<>();
    private final Map<ServerListAccount, List<ScheduledFuture<?>>> accountTasks = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<ServerListAccount, ScheduledFuture<?>> restoreRetryTasks = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<ServerListAccount, ScheduledFuture<?>> deviceCodeRetryTasks = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<CompletableFuture<?>> authenticationFlows = ConcurrentHashMap.newKeySet();
    private final ShutdownBarrier shutdownBarrier = new ShutdownBarrier();
    /** Why this server cannot be registered in the server list until a restart, or null when it can. */
    private volatile @Nullable String unavailableReason;
    private volatile ServerListConfig config = ServerListConfig.DEFAULTS;
    /** The address registered with MESS, as host:port, once resolved. */
    private volatile String serverListEndpoint = "";

    /**
     * @param scheduler shared with the join codes; {@link EducationServices} owns and stops it
     */
    MessServerListManager(GeyserImpl geyser, Path dataFolder, ScheduledExecutorService scheduler) {
        this.geyser = geyser;
        this.logger = geyser.getLogger();
        this.dataFolder = dataFolder;
        this.scheduler = scheduler;
        this.oauthClient = new EntraOAuthClient(scheduler, shutdownBarrier::isShutdownRequested);
    }

    // ---- Lifecycle ----

    public void initialize() {
        loadAllAccounts();
        if (unavailableReason != null) {
            return;
        }

        String signalingDown = httpSignalingDownReason();
        if (signalingDown != null) {
            unavailableReason = signalingDown;
            String message = LOG_PREFIX + "Server list registration is off: " + signalingDown;
            if (accounts.isEmpty()) {
                logger.debug(message);
            } else {
                logger.warning(message + " The " + accounts.size() + " saved account(s) keep their sign ins.");
            }
            return;
        }

        if (config.serverIpConfigured()) {
            useEndpointAndRestore(config.serverIp(), "from server-ip");
        } else {
            // Off the startup thread: STUN discovery answers a moment after NetherNet starts
            scheduler.execute(this::findEndpointThenStart);
        }
    }

    private void findEndpointThenStart() {
        ServerListAddress.Found found;
        try {
            NethernetManagerImpl nethernet = geyser.getNethernetManagerImpl();
            found = ServerListAddress.find(() -> nethernet == null ? null : nethernet.announced());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (shutdownBarrier.isShutdownRequested()) {
            return;
        }
        if (found == null) {
            unavailableReason = "no public IP was detected. Set server-ip in " + ServerListConfig.FILE_NAME
                    + " and restart the server.";
            logger.error(LOG_PREFIX + "Could not auto-detect a public server IP. " +
                    "Server list registration is disabled until server-ip is set in " + ServerListConfig.FILE_NAME + ".");
            return;
        }
        useEndpointAndRestore(found.host(), found.source());
    }

    /**
     * Publishes the address and restores the saved accounts. The saved accounts are listed
     * before the address is published: from then on /edu serverlist add can add accounts, and
     * an added account runs its own sign in, so it must not be restored as well.
     */
    private void useEndpointAndRestore(String host, String source) {
        List<ServerListAccount> saved = List.copyOf(accounts);
        useEndpoint(host, source);
        for (ServerListAccount account : saved) {
            // Its current position, for the log; an account removed meanwhile is skipped
            int index = accounts.indexOf(account);
            if (index >= 0) {
                scheduler.execute(() -> runAuthFlow(account, index));
            }
        }
    }

    public void shutdown() {
        shutdownBarrier.requestShutdown();
        for (CompletableFuture<?> flow : authenticationFlows) {
            flow.cancel(false);
        }
        for (List<ScheduledFuture<?>> tasks : accountTasks.values()) {
            for (ScheduledFuture<?> task : tasks) task.cancel(false);
        }
        for (ScheduledFuture<?> task : restoreRetryTasks.values()) {
            task.cancel(false);
        }
        restoreRetryTasks.clear();
        for (ScheduledFuture<?> task : deviceCodeRetryTasks.values()) {
            task.cancel(false);
        }
        deviceCodeRetryTasks.clear();

        // An authentication/restoration flow may already be inside register or host.
        // Give those a moment to leave the barrier, then dehost exclusively so
        // nothing can advertise the server afterwards. Everything here is bounded:
        // a tile that does not get dehosted expires on its own.
        boolean dehosted = shutdownBarrier.afterQuiescence(this::dehostEverythingBriefly,
                SHUTDOWN_QUIESCENCE_BUDGET_MILLIS, TimeUnit.MILLISECONDS);
        if (!dehosted) {
            logger.debug(LOG_PREFIX + "Remote work was still in flight at shutdown; " +
                    "the server list tiles will expire on their own.");
        }
        saveAllAccounts();
    }

    // ---- Auth Flow (per account) ----

    private void runAuthFlow(ServerListAccount account, int index) {
        ShutdownBarrier.Lease lease = shutdownBarrier.tryEnter();
        if (lease == null) {
            return;
        }
        try (lease) {
            try {
                restoreOrAuthenticate(account, index);
            } catch (InterruptedException e) {
                logger.debug(LOG_PREFIX + e.getMessage());
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                logger.error(LOG_PREFIX + "Auth flow failed for account #" + (index + 1) + ": " + e.getMessage());
            }
        }
    }

    /**
     * Completes the auth flow by registering/hosting the server.
     * Returns false when shutdown or the removal of the account won the race before completion.
     * Throws on other failures so callers can distinguish them from those.
     */
    private boolean completeAuthFlow(ServerListAccount account, int index) throws Exception {
        ShutdownBarrier.Lease lease = shutdownBarrier.tryEnter();
        if (lease == null) {
            return false;
        }
        try (lease) {
            // Held against removeAccount's cleanup, which would otherwise run before the server ID
            // of a registration in flight exists, and leave the server registered and hosted
            synchronized (account) {
                if (stopRequested(account)) return false;
                if (account.serverId != null && !account.serverId.isEmpty()) {
                    fetchServerToken(account);
                } else {
                    registerNewServer(account);
                    logger.debug(LOG_PREFIX + "Account #" + (index + 1) + " registered with server ID: " + account.serverId);
                }

                if (stopRequested(account)) return false;
                tryEditTenantSettings(account);
                if (stopRequested(account)) return false;
                hostServer(account);
                if (stopRequested(account)) return false;
                tryEditServerInfo(account);
                account.extractTenantId();
                account.active = true;
                saveAllAccounts();

                logger.info(LOG_PREFIX + "Account #" + (index + 1) + " hosted at " + serverListEndpoint +
                        " (" + account.displayLabel() + ")");

                if (stopRequested(account)) return false;
                scheduleServerUpdates(account);
                scheduleTokenRefresh(account);
                return true;
            }
        }
    }

    private boolean stopRequested(ServerListAccount account) {
        return shutdownBarrier.isShutdownRequested() || account.removed;
    }

    private void restoreOrAuthenticate(ServerListAccount account, int index) throws IOException, InterruptedException {
        if (shutdownBarrier.isShutdownRequested()) {
            return;
        }
        boolean hasTooling = account.refreshToken != null && !account.refreshToken.isEmpty();
        boolean hasEdu = account.eduRefreshToken != null && !account.eduRefreshToken.isEmpty();

        if (hasTooling && hasEdu) {
            // A complete token pair is worth restoring even without a saved
            // serverId (auth succeeded but registration never completed):
            // completeAuthFlow registers a new server in that case. Sessions
            // are only discarded when Entra definitively rejects a refresh
            // token; transient failures (network, 5xx, the recurring MESS
            // 504s) keep both Global Admin sign ins and retry, since re-auth
            // here costs two device code flows.
            try {
                ensureValidAuthenticationPair(account);
            } catch (Exception e) {
                if (isLoginRejected(e)) {
                    logger.warning(LOG_PREFIX + "The login for account #" + (index + 1) +
                            " was rejected, re-authenticating...");
                    logger.debug(LOG_PREFIX + "Rejection detail: " + e.getMessage());
                    reauthenticate(account, index);
                } else {
                    logger.warning(LOG_PREFIX + "Token refresh failed for account #" + (index + 1) +
                            ": " + e.getMessage() + " (sign in kept; retrying automatically)");
                    scheduleRestoreRetry(account, index);
                }
                return;
            }
            logger.debug(LOG_PREFIX + "Restoring account #" + (index + 1) + " (" + account.displayLabel() + ")");
            try {
                completeAuthFlow(account, index);
            } catch (Exception e) {
                logger.error(LOG_PREFIX + "Failed to restore the server list registration for account #" +
                        (index + 1) + ": " + e.getMessage() + " (sign in kept; retrying automatically)");
                scheduleRestoreRetry(account, index);
            }
            return;
        }

        if (hasTooling || hasEdu) {
            // Unlike a missing serverId, half a token pair is genuinely
            // unusable: both sign ins are required, so a fresh device code
            // flow is the only way forward.
            logger.debug(LOG_PREFIX + "Partial session for account #" + (index + 1) + ", re-authenticating...");
            clearAccountSession(account);
        }

        startDeviceCodeFlows(account, index);
    }

    /**
     * Runs both device code flows for an unattended context (startup restore
     * or forced reauthentication; the /edu serverlist add command has its own
     * handling). Every terminal failure schedules its own recovery, since no
     * other task exists for the account at this point and the alternative is
     * an account that sits idle until a restart.
     */
    private void startDeviceCodeFlows(ServerListAccount account, int index) {
        cancelDeviceCodeRetry(account);
        if (shutdownBarrier.isShutdownRequested() || !accounts.contains(account)) {
            return;
        }
        CompletableFuture<Void> authenticationFlow = trackAuthenticationFlow(doDeviceCodeFlows(account, index));
        authenticationFlow.thenRun(() -> {
            // The sign ins can complete long after they were requested; the
            // account may have been removed or the server stopped since.
            if (shutdownBarrier.isShutdownRequested() || !accounts.contains(account)) {
                return;
            }
            try {
                if (!completeAuthFlow(account, index)) {
                    return;
                }
            } catch (Exception e) {
                // Signed in but hosting failed: infrastructure. The account
                // holds fresh refresh tokens again, so the restore retry loop
                // takes it from here.
                logger.error(LOG_PREFIX + "Failed to host the server list registration for account #" +
                        (index + 1) + ": " + e.getMessage() + " (sign in kept; retrying automatically)");
                scheduleRestoreRetry(account, index);
            }
        }).exceptionally(ex -> {
            // The sign in never completed (typically an expired device code)
            // or the device code request itself failed. Prompt again.
            if (shutdownBarrier.isShutdownRequested()) {
                return null;
            }
            logger.error(LOG_PREFIX + "Auth failed for account #" + (index + 1) + ": " + ex.getMessage());
            scheduleDeviceCodeRetry(account, index);
            return null;
        });
    }

    private void scheduleDeviceCodeRetry(ServerListAccount account, int index) {
        if (shutdownBarrier.isShutdownRequested() || !accounts.contains(account)) {
            return;
        }
        deviceCodeRetryTasks.computeIfAbsent(account, ignored -> scheduler.schedule(() -> {
            deviceCodeRetryTasks.remove(account);
            startDeviceCodeFlows(account, index);
        }, RESTORE_RETRY_INTERVAL_SECONDS, TimeUnit.SECONDS));
        if (shutdownBarrier.isShutdownRequested() || !accounts.contains(account)) {
            cancelDeviceCodeRetry(account);
        }
    }

    private void cancelDeviceCodeRetry(ServerListAccount account) {
        ScheduledFuture<?> task = deviceCodeRetryTasks.remove(account);
        if (task != null) {
            task.cancel(false);
        }
    }

    private void scheduleRestoreRetry(ServerListAccount account, int index) {
        if (shutdownBarrier.isShutdownRequested() || !accounts.contains(account)) {
            return;
        }
        restoreRetryTasks.computeIfAbsent(account, ignored -> scheduler.scheduleWithFixedDelay(
                () -> retryRestore(account, index),
                RESTORE_RETRY_INTERVAL_SECONDS,
                RESTORE_RETRY_INTERVAL_SECONDS,
                TimeUnit.SECONDS));
    }

    private void retryRestore(ServerListAccount account, int index) {
        if (shutdownBarrier.isShutdownRequested() || !accounts.contains(account)) {
            cancelRestoreRetry(account);
            return;
        }
        try {
            try {
                ensureValidAuthenticationPair(account);
            } catch (Exception e) {
                if (isLoginRejected(e)) {
                    logger.warning(LOG_PREFIX + "The login for account #" + (index + 1) +
                            " was rejected, re-authenticating...");
                    logger.debug(LOG_PREFIX + "Rejection detail: " + e.getMessage());
                    reauthenticate(account, index);
                    return;
                }
                throw e;
            }
            if (completeAuthFlow(account, index)) {
                cancelRestoreRetry(account);
            }
        } catch (Exception e) {
            logger.warning(LOG_PREFIX + "Server list restore retry failed for account #" + (index + 1) +
                    ": " + e.getMessage() + " (retrying in " + RESTORE_RETRY_INTERVAL_SECONDS + " seconds)");
        }
    }

    private void cancelRestoreRetry(ServerListAccount account) {
        ScheduledFuture<?> task = restoreRetryTasks.remove(account);
        if (task != null) {
            task.cancel(false);
        }
    }

    /** Whether this account pair requires fresh interactive sign-ins. */
    private static boolean isLoginRejected(Exception e) {
        return e instanceof TenantValidationException
                || EntraOAuthClient.requiresInteractiveLogin(e);
    }

    /**
     * A saved refresh token was definitively rejected; only fresh device code
     * sign ins can revive the account. Cancels the account's scheduled work
     * first so the eventual completeAuthFlow schedules its tasks exactly
     * once. The serverId survives clearAccountSession, so the existing MESS
     * registration is reused after the re-auth.
     */
    private void reauthenticate(ServerListAccount account, int index) {
        cancelRestoreRetry(account);
        cancelDeviceCodeRetry(account);
        cancelAccountTasks(account);
        clearAccountSession(account);
        startDeviceCodeFlows(account, index);
    }

    private void cancelAccountTasks(ServerListAccount account) {
        List<ScheduledFuture<?>> tasks = accountTasks.remove(account);
        if (tasks != null) {
            for (ScheduledFuture<?> task : tasks) task.cancel(false);
        }
    }

    // ---- Add Account (command-triggered) ----

    public void addAccount(CommandSource source) {
        if (shutdownBarrier.isShutdownRequested()) {
            source.sendMessage(LOG_PREFIX + "Server list registration is shutting down.");
            return;
        }
        String unavailable = unavailableReason;
        if (unavailable != null) {
            source.sendMessage(LOG_PREFIX + "Server list registration is off: " + unavailable);
            return;
        }
        if (serverListEndpoint.isEmpty()) {
            source.sendMessage(LOG_PREFIX + "Still looking up this server's public address. Try again in a moment.");
            return;
        }

        ServerListAccount account = new ServerListAccount();
        account.awaitingFirstSignIn = true;
        int index = accounts.size();
        accounts.add(account);
        source.sendMessage(LOG_PREFIX + "Starting device code flow for new account #" + (index + 1) + "...");

        scheduler.execute(() -> {
            if (shutdownBarrier.isShutdownRequested()) {
                accounts.remove(account);
                return;
            }
            CompletableFuture<Void> authenticationFlow = trackAuthenticationFlow(doDeviceCodeFlows(account, index));
            authenticationFlow.thenRun(() -> {
                // Same guard as the unattended flow: the account may have
                // been removed or the server stopped during the sign in.
                if (shutdownBarrier.isShutdownRequested() || !accounts.contains(account)) {
                    return;
                }
                try {
                    if (!completeAuthFlow(account, index)) {
                        return;
                    }
                    source.sendMessage(LOG_PREFIX + "Account #" + (index + 1) + " registered successfully!" +
                            " Tenant: " + account.displayLabel());
                } catch (Exception e) {
                    logger.error(LOG_PREFIX + "Failed to host server: " + e.getMessage());
                    accounts.remove(account);
                    source.sendMessage(LOG_PREFIX + "Failed to host server: " + e.getMessage());
                }
            }).exceptionally(ex -> {
                if (shutdownBarrier.isShutdownRequested()) {
                    return null;
                }
                logger.error(LOG_PREFIX + "Failed to add account: " + ex.getMessage());
                accounts.remove(account);
                source.sendMessage(LOG_PREFIX + "Failed to add account: " + ex.getMessage());
                return null;
            });
        });
    }

    public void removeAccount(CommandSource source, int number) {
        int index = number - 1;
        if (index < 0 || index >= accounts.size()) {
            source.sendMessage(LOG_PREFIX + "Invalid account number. Use '/edu serverlist' to see accounts.");
            return;
        }
        ServerListAccount account = accounts.get(index);

        account.removed = true;
        cancelRestoreRetry(account);
        cancelDeviceCodeRetry(account);
        cancelAccountTasks(account);

        accounts.remove(account);
        saveAllAccounts();
        source.sendMessage(LOG_PREFIX + "Removed account #" + number +
                (" (" + account.displayLabel() + ")"));

        // The remote cleanup can block on network timeouts, so it runs off the command thread.
        scheduler.execute(() -> cleanUpRemoved(account));
    }

    /**
     * Dehosts a removed account and deletes its registration. Waits for a registration or
     * hosting in flight, so it sees the server ID and token that one created.
     */
    private void cleanUpRemoved(ServerListAccount account) {
        synchronized (account) {
            // A flow that finished just before the removal may have scheduled these since
            cancelAccountTasks(account);

            if (account.serverToken != null) {
                try {
                    dehostServer(account);
                } catch (Exception e) {
                    logger.warning(LOG_PREFIX + "Could not dehost: " + e.getMessage());
                }
            }

            // The serverId only exists in our session file, so removing the account would
            // orphan the registration as a dead tile in the tenant's server list forever.
            // Best effort: delete it; the account is already removed locally regardless.
            if (account.serverId != null && !account.serverId.isEmpty()) {
                try {
                    ensureValidAccessToken(account);
                    MessClient.deleteRegistration(account.accessToken, account.serverId);
                    logger.info(LOG_PREFIX + "Deleted server registration " + account.serverId);
                } catch (Exception e) {
                    logger.warning(LOG_PREFIX + "Could not delete server registration "
                            + account.serverId + ": " + e.getMessage());
                }
            }
        }
    }

    // ---- Device Code OAuth ----

    private <T> CompletableFuture<T> trackAuthenticationFlow(CompletableFuture<T> flow) {
        authenticationFlows.add(flow);
        flow.whenComplete((ignored, throwable) -> authenticationFlows.remove(flow));
        if (shutdownBarrier.isShutdownRequested()) {
            flow.cancel(false);
        }
        return flow;
    }

    private CompletableFuture<Void> doDeviceCodeFlows(ServerListAccount account, int index) {
        logger.debug(LOG_PREFIX + "Account #" + (index + 1) + ": Two sign-ins required.");
        return doDeviceCodeFlow(EntraOAuthClient.TOOLING_CLIENT_ID, "tooling authentication")
                .thenCompose(toolingTokens -> {
            account.accessToken = toolingTokens.accessToken();
            account.refreshToken = toolingTokens.refreshToken();
            account.accessTokenExpires = toolingTokens.accessTokenExpires();
            account.extractTokenClaims();

            logger.debug(LOG_PREFIX + "Step 2/2: Sign in for server registration...");
            return doDeviceCodeFlow(EntraOAuthClient.EDUCATION_CLIENT_ID, "server authentication");
        }).thenAccept(eduTokens -> {
            String eduAccessToken = eduTokens.accessToken();
            validateMatchingTenants(account.accessToken, eduAccessToken);
            account.eduAccessToken = eduAccessToken;
            account.eduRefreshToken = eduTokens.refreshToken();
            account.eduAccessTokenExpires = eduTokens.accessTokenExpires();
            account.extractTokenClaims();
            account.awaitingFirstSignIn = false;
            logger.debug(LOG_PREFIX + "Both authentications successful (" + account.displayLabel() + ")!");
        });
    }

    private CompletableFuture<EntraOAuthClient.Tokens> doDeviceCodeFlow(String clientId, String label) {
        try {
            EntraOAuthClient.DeviceAuthorization authorization = oauthClient.requestDeviceCode(clientId);

            logger.info(LOG_PREFIX + "============================================");
            logger.info(LOG_PREFIX + "  Go to: " + authorization.verificationUri());
            logger.info(LOG_PREFIX + "  Enter code: " + authorization.userCode());
            logger.info(LOG_PREFIX + "  (" + label + ")");
            logger.info(LOG_PREFIX + "============================================");
            logger.debug(LOG_PREFIX + "Waiting for sign-in...");

            return oauthClient.poll(authorization).thenApply(tokens -> {
                logger.debug(LOG_PREFIX + "Authentication successful (" + label + ")!");
                return tokens;
            });
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    // ---- Token Refresh ----

    private void refreshAccessToken(ServerListAccount account) throws IOException {
        if (account.refreshToken == null) {
            throw new IOException("No tooling refresh token available");
        }
        EntraOAuthClient.Tokens tokens = oauthClient.refresh(
                EntraOAuthClient.TOOLING_CLIENT_ID, account.refreshToken);
        account.accessToken = tokens.accessToken();
        account.refreshToken = tokens.refreshToken();
        account.accessTokenExpires = tokens.accessTokenExpires();
        account.extractTokenClaims();
        saveAllAccounts();
    }

    private void refreshEduAccessToken(ServerListAccount account) throws IOException {
        if (account.eduRefreshToken == null) {
            throw new IOException("No edu refresh token available");
        }
        EntraOAuthClient.Tokens tokens = oauthClient.refresh(
                EntraOAuthClient.EDUCATION_CLIENT_ID, account.eduRefreshToken);
        account.eduAccessToken = tokens.accessToken();
        account.eduRefreshToken = tokens.refreshToken();
        account.eduAccessTokenExpires = tokens.accessTokenExpires();
        account.extractTokenClaims();
        saveAllAccounts();
    }

    private void ensureValidAccessToken(ServerListAccount account) throws IOException {
        if (account.accessTokenExpires > Instant.now().getEpochSecond() + TOKEN_EXPIRY_BUFFER_SECONDS) return;
        refreshAccessToken(account);
    }

    private void ensureValidEduAccessToken(ServerListAccount account) throws IOException {
        if (account.eduAccessTokenExpires > Instant.now().getEpochSecond() + TOKEN_EXPIRY_BUFFER_SECONDS) return;
        refreshEduAccessToken(account);
    }

    private void ensureValidAuthenticationPair(ServerListAccount account) throws IOException {
        ensureValidAccessToken(account);
        ensureValidEduAccessToken(account);
        validateMatchingTenants(account.accessToken, account.eduAccessToken);
    }

    static void validateMatchingTenants(@Nullable String toolingAccessToken, @Nullable String eduAccessToken) {
        String toolingTenantId = ServerListAccount.extractTenantIdFromToken(toolingAccessToken);
        String eduTenantId = ServerListAccount.extractTenantIdFromToken(eduAccessToken);
        if (toolingTenantId == null) {
            throw new TenantValidationException("The tooling sign-in token does not contain a tenant ID.");
        }
        if (eduTenantId == null) {
            throw new TenantValidationException("The server sign-in token does not contain a tenant ID.");
        }
        if (!toolingTenantId.equalsIgnoreCase(eduTenantId)) {
            throw new TenantValidationException("The two sign-ins belong to different tenants (tooling: "
                    + toolingTenantId + ", server: " + eduTenantId + "). Use accounts from the same tenant.");
        }
    }

    private static final class TenantValidationException extends IllegalStateException {
        private TenantValidationException(String message) {
            super(message);
        }
    }

    // ---- MESS Server Registration ----

    private void registerNewServer(ServerListAccount account) throws IOException {
        applyServerToken(account, MessClient.register(account.eduAccessToken));
    }

    private void fetchServerToken(ServerListAccount account) throws IOException {
        if (account.serverId == null || account.serverId.isEmpty()) {
            throw new IOException("Cannot fetch server token: no serverId available.");
        }
        applyServerToken(account, MessClient.fetchToken(account.eduAccessToken, account.serverId));
    }

    private void applyServerToken(ServerListAccount account, MessClient.ServerToken token) {
        account.serverTokenJwt = token.jwt();
        account.serverTokenExpires = token.expires();
        account.serverToken = token.token();
        if ((account.serverId == null || account.serverId.isEmpty()) && token.serverId() != null) {
            account.serverId = token.serverId();
        }
        account.extractTenantId();
    }

    // ---- Tenant Settings & Server Info ----

    private void tryEditTenantSettings(ServerListAccount account) {
        try {
            MessClient.editTenantSettings(account.accessToken);
            logger.debug(LOG_PREFIX + "Tenant settings configured: dedicated servers enabled, teacher access, cross-tenant.");
        } catch (IOException e) {
            logger.warning(LOG_PREFIX + "Could not update tenant settings (may require Global Admin): " + e.getMessage());
            logger.warning(LOG_PREFIX + "  https://education.minecraft.net/teachertools/en_US/dedicatedservers/");
        }
    }

    private void tryEditServerInfo(ServerListAccount account) {
        if (account.serverId == null || account.serverId.isEmpty()) return;
        try {
            MessClient.editServerInfo(account.accessToken, account.serverId, config.serverName());
            logger.debug(LOG_PREFIX + "Server info configured for " + account.serverId);
        } catch (IOException e) {
            logger.warning(LOG_PREFIX + "Could not update server info: " + e.getMessage());
        }
    }

    // ---- Host / Dehost / Update ----

    private void hostServer(ServerListAccount account) throws IOException {
        if (serverListEndpoint.isEmpty()) {
            throw new IOException("No server list endpoint configured or detected. Set server-ip in "
                    + ServerListConfig.FILE_NAME + ".");
        }
        MessClient.host(account.serverToken, serverListEndpoint);
        // Hosting resets MESS's view of the server, so force a fresh update on the next tick.
        account.lastSentPlayerCount = -1;
    }

    private void dehostServer(ServerListAccount account) throws IOException {
        dehostServer(account, EducationHttp.DEFAULT_TIMEOUT);
    }

    private void dehostServer(ServerListAccount account, Duration timeout) throws IOException {
        MessClient.dehost(account.serverToken, timeout);
        account.active = false;
    }

    /**
     * Best-effort dehost of every hosted account within a fixed budget, for the
     * shutdown path. Accounts left over when the budget runs out keep their
     * registration; MESS stops listing them once their updates stop arriving.
     */
    private void dehostEverythingBriefly() {
        long deadline = System.currentTimeMillis() + SHUTDOWN_DEHOST_BUDGET_MILLIS;
        for (ServerListAccount account : accounts) {
            if (account.serverToken == null) {
                continue;
            }
            if (System.currentTimeMillis() >= deadline) {
                logger.debug(LOG_PREFIX + "Out of time dehosting at shutdown; " +
                        "the remaining server list tiles will expire on their own.");
                return;
            }
            try {
                dehostServer(account, SHUTDOWN_HTTP_TIMEOUT);
            } catch (Exception e) {
                logger.debug(LOG_PREFIX + "Could not dehost account " + account.displayLabel() +
                        " at shutdown: " + e.getMessage());
            }
        }
    }

    private static final java.net.InetSocketAddress INTERNAL_ADDRESS = new java.net.InetSocketAddress("1.1.1.1", 0);

    private int getPlayerCount() {
        try {
            // The ping passthrough counts Java players too, unlike Geyser's own session count
            IGeyserPingPassthrough pingPassthrough = geyser.getBootstrap().getGeyserPingPassthrough();
            if (pingPassthrough != null) {
                GeyserPingInfo pingInfo = pingPassthrough.getPingInformation(INTERNAL_ADDRESS);
                if (pingInfo != null) {
                    return pingInfo.getPlayers().getOnline();
                }
            }
        } catch (Exception ignored) {
            // A platform ping can fail; fall back to the Bedrock session count
        }
        return geyser.onlineConnectionsCount();
    }

    private void sendServerUpdate(ServerListAccount account) {
        ShutdownBarrier.Lease lease = shutdownBarrier.tryEnter();
        if (lease == null) {
            return;
        }
        try (lease) {
            try {
                int maxPlayers = config.maxPlayers();
                int playerCount = reportedPlayerCount(getPlayerCount(), maxPlayers);
                long now = System.currentTimeMillis();
                if (playerCount == account.lastSentPlayerCount
                        && now - account.lastSuccessfulUpdateMillis < UPDATE_KEEPALIVE_MILLIS) {
                    return;
                }
                MessClient.update(account.serverToken, playerCount, maxPlayers);
                account.lastSentPlayerCount = playerCount;
                account.lastSuccessfulUpdateMillis = now;
            } catch (Exception e) {
                logger.error(LOG_PREFIX + "Server update failed: " + e.getMessage());
            }
        }
    }

    // ---- Scheduling (per account) ----

    /**
     * The player count reported to MESS. Unlike join codes the server list
     * actually displays count and max, so the maximum cannot be hardcoded
     * away, but capacity enforcement still belongs to the backend server.
     * The report is therefore clamped to at least one below the maximum, so
     * the tile always stays joinable and the API never sees a count above
     * the max it would reject. The loader guarantees a maximum of at least
     * one, so the result is never negative.
     */
    static int reportedPlayerCount(int actualCount, int maxPlayers) {
        return Math.min(actualCount, maxPlayers - 1);
    }

    private void scheduleServerUpdates(ServerListAccount account) {
        ScheduledFuture<?> task = scheduler.scheduleAtFixedRate(() -> sendServerUpdate(account), 10, 10, TimeUnit.SECONDS);
        accountTasks.computeIfAbsent(account, k -> new CopyOnWriteArrayList<>()).add(task);
    }

    private void scheduleTokenRefresh(ServerListAccount account) {
        ScheduledFuture<?> task = scheduler.scheduleAtFixedRate(() -> {
            ShutdownBarrier.Lease lease = shutdownBarrier.tryEnter();
            if (lease == null) {
                return;
            }
            try (lease) {
                try {
                    try {
                        ensureValidAuthenticationPair(account);
                    } catch (Exception e) {
                        if (isLoginRejected(e)) {
                            int index = accounts.indexOf(account);
                            logger.warning(LOG_PREFIX + "The login for tenant " + account.displayLabel() +
                                    " was rejected, re-authenticating...");
                            logger.debug(LOG_PREFIX + "Rejection detail: " + e.getMessage());
                            if (index >= 0) {
                                reauthenticate(account, index);
                            }
                            return;
                        }
                        throw e;
                    }
                    if (shutdownBarrier.isShutdownRequested()) return;
                    fetchServerToken(account);
                    saveAllAccounts();
                } catch (Exception e) {
                    logger.error(LOG_PREFIX + "Token refresh failed for account " + account.displayLabel() +
                            ": " + e.getMessage() + " (retried on the next cycle)");
                }
            }
        }, 30, 30, TimeUnit.MINUTES);
        accountTasks.computeIfAbsent(account, k -> new CopyOnWriteArrayList<>()).add(task);
    }

    // ---- Commands ----

    void showStatus(CommandSource source) {
        source.sendMessage(LOG_PREFIX + "=== Server List Accounts ===");
        if (accounts.isEmpty()) {
            source.sendMessage("  No accounts registered. Use '/edu serverlist add' to add one.");
            return;
        }
        for (int i = 0; i < accounts.size(); i++) {
            ServerListAccount a = accounts.get(i);
            String tenant = a.displayLabel();
            String status = a.active ? "active" : "inactive";
            String expiry = "";
            if (a.serverTokenExpires > 0) {
                expiry = " (expires: " + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                        .withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochSecond(a.serverTokenExpires)) + ")";
            }
            source.sendMessage("  #" + (i + 1) + " | tenant: " + tenant + " | server: " +
                    (a.serverId != null ? a.serverId : "none") + " | " + status + expiry);
        }
    }

    // ---- Config & Session Persistence ----

    private void loadConfig() {
        try {
            config = ServerListConfig.load(dataFolder.resolve(ServerListConfig.FILE_NAME),
                    warning -> logger.warning(LOG_PREFIX + warning));
        } catch (IllegalArgumentException e) {
            unavailableReason = "server-port in " + ServerListConfig.FILE_NAME + " is invalid. Fix it and restart the server.";
            logger.error(LOG_PREFIX + "Invalid server-port in " + ServerListConfig.FILE_NAME + ": " +
                    e.getMessage() + " Server list registration is disabled until this value is fixed and the server restarted.");
        } catch (Exception e) {
            logger.error(LOG_PREFIX + "Failed to load config: " + e.getMessage());
        }
    }

    private void loadAllAccounts() {
        try {
            Files.createDirectories(dataFolder);
        } catch (IOException e) {
            logger.error(LOG_PREFIX + "Failed to create data folder: " + e.getMessage());
        }

        loadConfig();

        Path sessionPath = dataFolder.resolve(ServerListSessions.FILE_NAME);
        if (!Files.exists(sessionPath)) return;

        synchronized (configFileLock) {
            try {
                accounts.addAll(ServerListSessions.read(sessionPath, (entry, error) ->
                        logger.error(LOG_PREFIX + "Skipping malformed session account #" + entry
                                + ": " + error.getMessage())));
            } catch (Exception e) {
                logger.error(LOG_PREFIX + "Failed to load sessions: " + e.getMessage());
            }
        }
    }

    /**
     * Why no join from the server list could work, or null when HTTP signaling runs. MESS only hands
     * players an address, and they connect to HTTP signaling there. The address a signaling service
     * (NXS) gives out is no substitute: tested 2026-11-15, the default service takes no Education players.
     */
    private @Nullable String httpSignalingDownReason() {
        NethernetManagerImpl nethernet = geyser.getNethernetManagerImpl();
        if (nethernet != null && nethernet.httpSignalingAddress() != null) {
            return null;
        }
        if (!geyser.config().bedrock().signaling().mode().builtin()) {
            return "the \"nxs\" signaling mode runs no HTTP signaling, which players who join from the server list"
                    + " connect to. Set \"mode\" under \"bedrock.signaling\" to \"builtin\" or \"hybrid\" and restart the server.";
        }
        return "HTTP signaling is not running, and players who join from the server list connect to it."
                + " The [Nethernet] messages from the start say why. Restart the server once that is fixed.";
    }

    /**
     * @param host   the address players reach this server at
     * @param source where the address came from, worded to follow "address" in the log line
     */
    private void useEndpoint(String host, String source) {
        // Server list joins start with HTTP signaling, which can have a TCP port of its own
        int port = config.serverPortConfigured() ? config.serverPort() : geyser.config().bedrock().signalingPort();
        serverListEndpoint = ServerListConfig.formatIpPort(host, port);

        if (config.serverIpConfigured() && config.serverPortConfigured()) {
            logger.info(LOG_PREFIX + "Using configured server list endpoint: " + serverListEndpoint);
        } else {
            logger.warning(LOG_PREFIX + "Using inferred server list endpoint: " + serverListEndpoint +
                    " (address " + source + "). This probably works, but may cause connection issues if the public address"
                    + " or external port differs. Set server-ip and server-port in " + ServerListConfig.FILE_NAME
                    + " for reliable server list registration.");
        }
    }

    private void saveAllAccounts() {
        synchronized (configFileLock) {
            try {
                ServerListSessions.write(dataFolder.resolve(ServerListSessions.FILE_NAME), accounts);
            } catch (Exception e) {
                logger.error(LOG_PREFIX + "Failed to save sessions: " + e.getMessage());
            }
        }
    }

    private void clearAccountSession(ServerListAccount account) {
        account.refreshToken = null;
        account.accessToken = null;
        account.accessTokenExpires = 0;
        account.eduRefreshToken = null;
        account.eduAccessToken = null;
        account.eduAccessTokenExpires = 0;
        // Keep the registration token until completeAuthFlow replaces it. It
        // remains usable for dehosting if reauthentication is still pending
        // when the account is removed or the server shuts down.
        account.active = false;
        saveAllAccounts();
    }
}
