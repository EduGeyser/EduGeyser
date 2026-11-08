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
import org.geysermc.geyser.api.command.CommandSource;

import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Owns the Education Edition connection features: join codes, the Education Edition server
 * list (MESS) and the tenant whitelist. Their config and session files live in the
 * {@value #DATA_FOLDER_NAME} folder of the Geyser config folder.
 * <p>
 * Created once in {@link GeyserImpl#initialize()}, which loads the tenant whitelist before
 * any listener is bound. {@link #start()} runs after the first startup only and
 * {@link #shutdown()} at the final shutdown, so a reload leaves join codes and server list
 * registrations running.
 */
public final class EducationServices {

    /** Root command of the education commands, for example {@code /edu joincode}. */
    public static final String COMMAND_ROOT = "edu";
    static final String DATA_FOLDER_NAME = "education";
    /** Every task blocks on a Microsoft API, so a slow one must leave threads for the rest. */
    private static final int SCHEDULER_THREADS = 8;
    private static final long SHUTDOWN_WAIT_SECONDS = 5;

    private final GeyserImpl geyser;
    private final Path dataFolder;
    private final TenantWhitelist tenantWhitelist;
    /** Runs the work of both features; its threads start on demand. */
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(SCHEDULER_THREADS,
        Thread.ofPlatform().name("EduGeyser education ", 1).daemon(true).factory());
    private volatile @Nullable MessServerListManager serverListManager;
    private volatile @Nullable JoinCodeManager joinCodeManager;

    public EducationServices(GeyserImpl geyser) {
        this.geyser = geyser;
        this.dataFolder = geyser.configDirectory().resolve(DATA_FOLDER_NAME);
        this.tenantWhitelist = new TenantWhitelist(dataFolder, geyser.getLogger());
        tenantWhitelist.load();
    }

    /**
     * Restores saved server list registrations and join codes. Blocks while it detects the
     * public IP for the server list.
     */
    public void start() {
        MessServerListManager serverList = new MessServerListManager(geyser, dataFolder, scheduler);
        this.serverListManager = serverList;
        serverList.initialize();

        JoinCodeManager joinCodes = new JoinCodeManager(geyser, dataFolder, scheduler);
        this.joinCodeManager = joinCodes;
        joinCodes.initialize();
    }

    public void shutdown() {
        JoinCodeManager joinCodes = this.joinCodeManager;
        if (joinCodes != null) {
            joinCodes.shutdown();
        }
        MessServerListManager serverList = this.serverListManager;
        if (serverList != null) {
            serverList.shutdown();
        }

        // The features cancelled their own tasks; this interrupts what still runs
        scheduler.shutdownNow();
        try {
            if (!scheduler.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)) {
                geyser.getLogger().debug("Some education tasks were still running at shutdown.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Whether the tenant whitelist lets players of this Education tenant join. Always true
     * while the whitelist is off or lists no tenant.
     */
    public boolean isTenantAllowed(@Nullable String tenantId) {
        return tenantWhitelist.isAllowed(tenantId);
    }

    void handleJoinCodeCommand(CommandSource source, String[] args) {
        JoinCodeManager joinCodes = this.joinCodeManager;
        if (joinCodes == null) {
            source.sendMessage("Join codes have not started yet.");
            return;
        }
        joinCodes.handleCommand(source, args);
    }

    void handleServerListCommand(CommandSource source, String[] args) {
        MessServerListManager serverList = this.serverListManager;
        if (serverList == null) {
            source.sendMessage("The server list has not started yet.");
            return;
        }
        serverList.handleCommand(source, args);
    }
}
