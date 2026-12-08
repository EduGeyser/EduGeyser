/*
 * Copyright (c) 2019-2022 GeyserMC. http://geysermc.org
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

package org.geysermc.geyser.registry.mappings;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCustomMappingsEvent;
import org.geysermc.geyser.event.type.GeyserDefineCustomMappingsEventImpl;
import org.geysermc.geyser.item.exception.InvalidCustomMappingsFileException;
import org.geysermc.geyser.registry.mappings.util.MappingsUtil;
import org.geysermc.geyser.registry.mappings.util.NodeReader;
import org.geysermc.geyser.util.WebUtils;
import org.jetbrains.annotations.VisibleForTesting;

import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

public final class MappingsConfigReader {
    public static final String OPTIONS_KEY = "mappings_options";

    private static final long MAX_REMOTE_MAPPINGS_BYTES = 32L * 1024 * 1024;
    private static List<Path> registeredMappingsFiles = List.of();

    private MappingsConfigReader() {}

    /**
     * Collects the mappings files from the custom-mappings-urls config option and {@link GeyserDefineCustomMappingsEvent}.
     * Must be called before custom mappings are first read.
     */
    public static void defineCustomMappings(GeyserImpl geyser) {
        GeyserDefineCustomMappingsEventImpl event = new GeyserDefineCustomMappingsEventImpl();
        for (String url : geyser.config().advanced().customMappingsUrls()) {
            event.registerUrl(url);
        }
        geyser.eventBus().fire(event);
        registeredMappingsFiles = List.copyOf(event.mappingsFiles());
    }

    public static <K, V> void loadCustomMappingsFromJson(MappingsType<K, V> type, BiConsumer<K, V> consumer) {
        getCustomMappingsDirectoryAndEnsureItExists().ifPresent(customMappingsDirectory -> {
            Path[] mappingsFiles = getCustomMappingsFiles(customMappingsDirectory);
            for (Path mappingsFile : mappingsFiles) {
                readCustomMappings(type, mappingsFile, consumer);
            }
        });
        for (Path mappingsFile : registeredMappingsFiles) {
            readCustomMappings(type, mappingsFile, consumer);
        }
    }

    /**
     * Downloads a mappings file into the remote mappings cache. The cached copy is only replaced by a download
     * that is a mappings file, so it stays usable when the url is down or serves something else.
     *
     * @param url the url of the mappings file
     * @return the cached copy, or null if the download failed and there is no cached copy
     */
    public static @Nullable Path downloadCustomMappings(String url) {
        String cacheKey = remoteMappingsCacheKey(url);
        Path cacheDirectory = GeyserImpl.getInstance().getBootstrap().getConfigFolder().resolve("cache").resolve("remote_mappings");
        Path cached = cacheDirectory.resolve(cacheKey + ".json");
        Path download = cacheDirectory.resolve(cacheKey + ".json.download");
        HttpURLConnection connection = null;
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (uri.getHost() == null || uri.getUserInfo() != null
                || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
                throw new IOException("Only HTTP(S) URLs without embedded credentials are supported");
            }

            Files.createDirectories(cacheDirectory);
            connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(10000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", WebUtils.getUserAgent());

            int responseCode = connection.getResponseCode();
            if (responseCode < 200 || responseCode >= 300) {
                throw new IOException("Invalid response code " + responseCode);
            }
            if ("https".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(connection.getURL().getProtocol())) {
                throw new IOException("Refusing an HTTPS-to-HTTP redirect");
            }

            long contentLength = connection.getContentLengthLong();
            if (contentLength > MAX_REMOTE_MAPPINGS_BYTES) {
                throw new IOException("Mappings file exceeds the " + MAX_REMOTE_MAPPINGS_BYTES + " byte limit");
            }
            try (InputStream in = connection.getInputStream()) {
                copyLimited(in, download, MAX_REMOTE_MAPPINGS_BYTES);
            }

            JsonObject root = getMappingsRoot(download);
            if (root == null || !isValidRemoteMappingsRoot(root)) {
                throw new IOException("Response is not a supported mappings file");
            }
            try {
                Files.move(download, cached, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(download, cached, StandardCopyOption.REPLACE_EXISTING);
            }
            return cached;
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(download);
            } catch (IOException ignored) {
            }

            String source = safeUrlHost(url);
            if (Files.isRegularFile(cached)) {
                GeyserImpl.getInstance().getLogger().warning("Failed to download custom mappings from " + source + ", using the last downloaded copy");
                return cached;
            }
            GeyserImpl.getInstance().getLogger().error("Failed to download custom mappings from " + source + " (" + e.getClass().getSimpleName() + ")");
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    static String remoteMappingsCacheKey(String url) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    static void copyLimited(InputStream input, Path destination, long maxBytes) throws IOException {
        try (OutputStream output = Files.newOutputStream(destination)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (read == 0) {
                    continue;
                }
                total += read;
                if (total > maxBytes) {
                    throw new IOException("Mappings file exceeds the " + maxBytes + " byte limit");
                }
                output.write(buffer, 0, read);
            }
        }
    }

    private static boolean isValidRemoteMappingsRoot(JsonObject root) {
        int formatVersion;
        try {
            formatVersion = root.get("format_version").getAsInt();
        } catch (RuntimeException e) {
            return false;
        }
        for (MappingsType<?, ?> type : List.of(
            MappingsType.BIOMES,
            MappingsType.BLOCKS,
            MappingsType.ITEMS,
            MappingsType.SKULLS,
            MappingsType.WAYPOINT_STYLES
        )) {
            JsonElement mappings = root.get(type.name());
            if (mappings != null && mappings.isJsonObject() && type.readers().containsKey(formatVersion)) {
                return true;
            }
        }
        return false;
    }

    private static String safeUrlHost(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "configured URL" : host;
        } catch (RuntimeException e) {
            return "configured URL";
        }
    }

    public static Optional<Path> getCustomMappingsDirectoryAndEnsureItExists() {
        Path customMappingsDirectory = GeyserImpl.getInstance().getBootstrap().getConfigFolder().resolve("custom_mappings");
        if (!ensureMappingsDirectory(customMappingsDirectory)) {
            return Optional.empty();
        }
        return Optional.of(customMappingsDirectory);
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean ensureMappingsDirectory(Path mappingsDirectory) {
        if (!Files.exists(mappingsDirectory)) {
            try {
                Files.createDirectories(mappingsDirectory);
                return true;
            } catch (IOException exception) {
                GeyserImpl.getInstance().getLogger().error("Failed to create mappings directory", exception);
                return false;
            }
        }
        return true;
    }

    private static Path[] getCustomMappingsFiles(Path directory) {
        try (Stream<Path> paths = Files.walk(directory)) {
            return paths
                .filter(child -> child.toString().endsWith(".json"))
                .sorted() // Keep order-dependent conflict resolution deterministic
                .toArray(Path[]::new);
        } catch (IOException exception) {
            GeyserImpl.getInstance().getLogger().error("Failed to gather custom mappings files in directory " + directory, exception);
            return new Path[0];
        }
    }

    @VisibleForTesting
    public static <K, V> void readCustomMappings(MappingsType<K,V> type, Path file, BiConsumer<K, V> consumer) {
        JsonObject mappingsRoot = getMappingsRoot(file);
        if (mappingsRoot == null) {
            return;
        }

        JsonElement mappings = mappingsRoot.get(type.name());
        if (mappings == null) {
            return;
        } else if (!mappings.isJsonObject()) {
            GeyserImpl.getInstance().getLogger().error("Mappings file " + file + " has an invalid " + type.name() + " mappings definition");
            return;
        }

        // getMappingsRoot makes sure format_version exists
        int formatVersion;
        try {
            formatVersion = mappingsRoot.get("format_version").getAsInt();
        } catch (RuntimeException e) {
            GeyserImpl.getInstance().getLogger().error("Mappings file " + file + " has an invalid format version (" + mappingsRoot.get("format_version") + ")");
            return;
        }
        MappingsReader<K, V> reader = type.readers().getOrDefault(formatVersion, null);
        if (reader == null) {
            GeyserImpl.getInstance().getLogger().error("Mappings file " + file + " has an unsupported format version (" + formatVersion + ") for " + type.name() + " mappings");
            return;
        }

        UUID packUuid;
        try {
            packUuid = getPackUuid(mappingsRoot);
        } catch (InvalidCustomMappingsFileException exception) {
            GeyserImpl.getInstance().getLogger().error("Error reading " + OPTIONS_KEY + " in mappings file: " + file + ", skipping it!", exception);
            return;
        }

        reader.read(new MappingsReader.Context<>(mappings.getAsJsonObject(), packUuid, consumer,
            error -> GeyserImpl.getInstance().getLogger().error("Error occurred whilst reading mappings in " + file + ": " + error)));
    }

    private static @Nullable JsonObject getMappingsRoot(Path file) {
        JsonElement root;
        try (FileReader reader = new FileReader(file.toFile())) {
            root = JsonParser.parseReader(reader);
        } catch (IOException | JsonParseException e) {
            GeyserImpl.getInstance().getLogger().error("Failed to read custom mapping file: " + file, e);
            return null;
        }

        if (!root.isJsonObject()) {
            GeyserImpl.getInstance().getLogger().error("Mappings file " + file + " is not a JSON object!");
            return null;
        }

        JsonObject mappingsRoot = root.getAsJsonObject();
        if (!mappingsRoot.has("format_version")) {
            GeyserImpl.getInstance().getLogger().error("Mappings file " + file + " is missing the format version field!");
            return null;
        }

        return mappingsRoot;
    }

    private static @Nullable UUID getPackUuid(JsonObject root) throws InvalidCustomMappingsFileException {
        JsonElement options = root.get(OPTIONS_KEY);
        if (options == null) {
            return null;
        }

        return MappingsUtil.readOrThrow(options, "pack_uuid", NodeReader.UUID, "mapping options");
    }
}
