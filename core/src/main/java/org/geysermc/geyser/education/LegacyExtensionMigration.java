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
import org.geysermc.geyser.GeyserLogger;
import org.geysermc.geyser.extension.GeyserExtensionDescription;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Retires the education extension that EduGeyser bundled before its features became part of
 * core. Runs before the extension loader, which also refuses to load the old extension (see
 * {@link #isLegacyExtension(String)}), so it never runs next to the built-in features: both
 * would host the same join codes and register {@code /edu}.
 */
public final class LegacyExtensionMigration {

    /** The extension id, frozen for its whole life, so it identifies every copy. */
    private static final String EXTENSION_ID = "edu";
    /** Every file the extension kept in its data folder. */
    static final List<String> DATA_FILES = List.of(
        "joincode_config.yml",
        "sessions_joincode.yml",
        "serverlist_config.yml",
        "sessions_serverlist.yml",
        "tenant_whitelist.yml"
    );

    private LegacyExtensionMigration() {
    }

    /**
     * Deletes every jar with the extension id from the extensions folder and its update
     * folder, then moves the extension's files to the education folder. The sessions hold
     * the sign ins and registrations, so moving them keeps join codes and server list entries
     * without a new sign in. Failures are logged and never block startup.
     */
    public static void run(Path configFolder, GeyserLogger logger) {
        Path extensionsFolder = configFolder.resolve("extensions");
        deleteExtensionJars(configFolder, extensionsFolder, logger);
        deleteExtensionJars(configFolder, extensionsFolder.resolve("update"), logger);
        migrateDataFolder(extensionsFolder.resolve(EXTENSION_ID), configFolder.resolve(EducationServices.DATA_FOLDER_NAME), logger);
    }

    /** Whether an extension id belongs to the old education extension, which must never load. */
    public static boolean isLegacyExtension(@Nullable String id) {
        return EXTENSION_ID.equals(id);
    }

    private static void deleteExtensionJars(Path configFolder, Path folder, GeyserLogger logger) {
        if (!Files.isDirectory(folder)) {
            return;
        }
        List<Path> jars;
        try (Stream<Path> files = Files.list(folder)) {
            jars = files.filter(file -> Files.isRegularFile(file) && file.getFileName().toString().endsWith(".jar")).toList();
        } catch (IOException e) {
            logger.warning("Could not check " + folder + " for the old education extension: " + reason(e));
            return;
        }
        for (Path jar : jars) {
            if (!isLegacyExtension(extensionId(jar))) {
                continue;
            }
            try {
                Files.delete(jar);
                logger.info("Removed the old education extension " + configFolder.relativize(jar) + ". EduGeyser includes its features.");
            } catch (IOException e) {
                logger.warning("Could not remove the old education extension " + jar + ": " + reason(e)
                    + ". EduGeyser does not load it; delete it by hand.");
            }
        }
    }

    /** The id in the jar's extension.yml, or null if the jar is no readable extension. */
    private static @Nullable String extensionId(Path jar) {
        try (FileSystem fileSystem = FileSystems.newFileSystem(jar);
             Reader reader = Files.newBufferedReader(fileSystem.getPath("extension.yml"))) {
            return GeyserExtensionDescription.fromYaml(reader).id();
        } catch (Exception e) {
            // Not an extension we can read; the extension loader reports broken jars itself
            return null;
        }
    }

    /**
     * Copies the extension's files into a staging folder and renames that to the education
     * folder, so the education folder never exists half filled, and a copy also works where
     * the extensions folder is a separate mount. If that fails, the education features start
     * with new files instead, and the operator is told loudly. Nothing is merged into an
     * existing education folder: its files are newer, and a merge could bring back a session
     * the operator deleted there.
     */
    static void migrateDataFolder(Path source, Path target, GeyserLogger logger) {
        if (!Files.isDirectory(source)) {
            return;
        }
        if (Files.exists(target)) {
            logger.warning("Ignoring " + source + " because " + target + " exists and EduGeyser uses the files there. "
                + "Delete " + source + " once you no longer need it.");
            return;
        }

        Path staging = target.resolveSibling(target.getFileName() + ".migrating");
        try {
            // Left over if an earlier attempt was interrupted
            deleteRecursively(staging);
            Files.createDirectory(staging);
            for (String name : DATA_FILES) {
                Path file = source.resolve(name);
                if (Files.exists(file)) {
                    // Keeps the owner only permissions of the session files, which hold tokens
                    Files.copy(file, staging.resolve(name), StandardCopyOption.COPY_ATTRIBUTES);
                }
            }
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            try {
                deleteRecursively(staging);
            } catch (IOException ignored) {
                // The next attempt clears it
            }
            logMigrationFailure(source, target, e, logger);
            return;
        }
        logger.info("Moved the education files from " + source + " to " + target + ".");
        deleteOldFolder(source, logger);
    }

    private static void logMigrationFailure(Path source, Path target, IOException e, GeyserLogger logger) {
        logger.error("============================================");
        logger.error("COULD NOT MOVE THE EDUCATION FILES");
        logger.error("From: " + source);
        logger.error("To: " + target);
        logger.error("Reason: " + reason(e));
        logger.error("EduGeyser starts with new education files in " + target + " instead:");
        logger.error("- Join codes and the server list need a new sign in (/edu joincode add, /edu serverlist add).");
        logger.error("- Their settings are back to the defaults.");
        logger.error("- A tenant whitelist is off, so every tenant can join, until you list the tenants again in tenant_whitelist.yml.");
        logger.error("The old files stay in " + source + ".");
        logger.error("============================================");
    }

    /**
     * Deletes the extension's files and the temporary files its writer can leave behind after
     * a crash, then the folder itself. Any other file is the operator's, so it stays.
     */
    private static void deleteOldFolder(Path source, GeyserLogger logger) {
        try {
            try (Stream<Path> files = Files.list(source)) {
                for (Path file : files.filter(LegacyExtensionMigration::isExtensionFile).toList()) {
                    Files.delete(file);
                }
            }
            Files.delete(source);
        } catch (DirectoryNotEmptyException e) {
            logger.warning("Left " + source + " in place because it holds files EduGeyser does not use. "
                + "Delete it once you no longer need them.");
        } catch (IOException e) {
            logger.warning("Could not delete " + source + ": " + reason(e) + ". EduGeyser no longer uses it; delete it by hand.");
        }
    }

    /** A data file, or a temporary file of the extension's atomic writer: {@code <data file>.<random>.tmp}. */
    private static boolean isExtensionFile(Path file) {
        String name = file.getFileName().toString();
        return DATA_FILES.stream().anyMatch(dataFile -> name.equals(dataFile)
            || (name.startsWith(dataFile + ".") && name.endsWith(".tmp")));
    }

    private static void deleteRecursively(Path folder) throws IOException {
        if (Files.notExists(folder)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    /** NIO exceptions often carry only the path as their message, which the log line already names. */
    private static String reason(IOException e) {
        return e instanceof FileSystemException fileSystemException && fileSystemException.getReason() != null
            ? fileSystemException.getReason()
            : e.getClass().getSimpleName();
    }
}
