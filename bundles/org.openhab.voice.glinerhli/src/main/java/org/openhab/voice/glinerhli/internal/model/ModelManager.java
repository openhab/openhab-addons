/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.voice.glinerhli.internal.model;

import static org.openhab.voice.glinerhli.internal.model.ModelPaths.normalizeRelativePath;
import static org.openhab.voice.glinerhli.internal.model.ModelPaths.resolveSafeChild;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.InputStreamResponseListener;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.core.OpenHAB;
import org.openhab.voice.glinerhli.internal.GlinerHliConfiguration;
import org.openhab.voice.glinerhli.internal.GlinerHliConstants;
import org.openhab.voice.glinerhli.internal.extraction.GlinerMode;
import org.openhab.voice.glinerhli.internal.model.dto.Gliner2ConfigDTO;
import org.openhab.voice.glinerhli.internal.model.dto.TransformersJsModelConfigDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;

/**
 * Resolves local model storage paths and optionally downloads missing GLiNER and ONNX embedding model artifacts from
 * Hugging Face using atomic file moves (never symlinks).
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class ModelManager {

    private static final String USERDATA_PLACEHOLDER = "${openhab.userdata}";
    private static final String HF_BASE_URL = "https://huggingface.co/";
    private static final Pattern SAFE_REPO_ID = Pattern.compile("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$");
    private static final Pattern SAFE_REVISION = Pattern.compile("^[A-Za-z0-9._/-]+$");
    private static final Pattern SAFE_VARIANT = Pattern.compile("^[A-Za-z0-9._-]+$");
    private static final String DEFAULT_REVISION = "main";
    /** File in each repository folder that records the revision the other files were downloaded from. */
    static final String REVISION_FILE = ".revision";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration HEAD_TIMEOUT = Duration.ofSeconds(20);
    /** Aborts a download once no data arrives for this long, without limiting the total download time. */
    private static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofSeconds(60);
    private static final Gson GSON = new Gson();

    private final Logger logger = LoggerFactory.getLogger(ModelManager.class);
    private final HttpClient httpClient;
    private final String baseUrl;
    private final Duration idleTimeout;

    /**
     * @param httpClient started HTTP client, e.g. openHAB's common client
     */
    public ModelManager(HttpClient httpClient) {
        this(httpClient, HF_BASE_URL, DEFAULT_IDLE_TIMEOUT);
    }

    ModelManager(HttpClient httpClient, String baseUrl, Duration idleTimeout) {
        this.httpClient = httpClient;
        this.baseUrl = baseUrl;
        this.idleTimeout = idleTimeout;
    }

    /**
     * Resolved paths to all local model directories and files required to initialize inference engines.
     *
     * @param baseDir root directory containing all model subdirectories
     * @param glinerDir directory containing GLiNER model configuration, tokenizer, and ONNX files
     * @param embeddingDir directory containing embedding model configuration, tokenizer, and ONNX files
     * @param embeddingModelFile path to the primary ONNX embedding model file
     */
    public record ModelPaths(Path baseDir, Path glinerDir, Path embeddingDir, Path embeddingModelFile) {
    }

    private enum RemoteFile {
        PRESENT,
        ABSENT,
        UNKNOWN
    }

    /**
     * Resolves the local folder of a Hugging Face repository below the model base path. Each repository has its own
     * folder (named like in the Hugging Face cache, e.g. {@code owner--name}), as files present locally are not
     * downloaded again and must not be mixed between repositories (e.g. a tokenizer of another model).
     *
     * @param baseDir model base path
     * @param modelType {@link GlinerHliConstants#GLINER_SUBDIR} or {@link GlinerHliConstants#EMBEDDING_SUBDIR}
     * @param repoId validated Hugging Face repository identifier ({@code owner/name})
     * @return local repository folder
     */
    public static Path resolveRepositoryDir(Path baseDir, String modelType, String repoId) {
        return baseDir.resolve(modelType).resolve(repoId.trim().replace("/", "--")).normalize();
    }

    /**
     * Resolves {@code modelBasePath}, expanding {@code ${openhab.userdata}} via {@link OpenHAB#getUserDataFolder()}.
     *
     * @param configuredBasePath configured path string
     * @return normalized absolute path
     */
    public Path resolveModelBasePath(String configuredBasePath) {
        String raw = configuredBasePath.isBlank() ? USERDATA_PLACEHOLDER + "/gliner-hli" : configuredBasePath.trim();
        String expanded = raw.replace(USERDATA_PLACEHOLDER, OpenHAB.getUserDataFolder());
        return Path.of(expanded).toAbsolutePath().normalize();
    }

    /**
     * Ensures all required GLiNER and ONNX embedding model files exist locally, downloading missing artifacts from
     * Hugging Face if {@code autoDownloadModels} is enabled. In that case, files of another revision are removed first.
     * <p>
     * Synchronized, as a superseded initialization may still be writing files when the next one starts.
     *
     * @param config active add-on configuration
     * @return resolved local model paths
     * @throws IOException if downloads fail or required files are missing when auto-download is disabled
     * @throws InterruptedException if interrupted while downloading
     * @throws URISyntaxException if the download URL is invalid
     */
    public synchronized ModelPaths ensureModelsAvailable(GlinerHliConfiguration config)
            throws IOException, InterruptedException, URISyntaxException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Model initialization was superseded");
        }
        validateConfiguration(config);

        Path baseDir = resolveModelBasePath(config.modelBasePath);
        Path glinerDir = resolveRepositoryDir(baseDir, GlinerHliConstants.GLINER_SUBDIR, config.glinerRepoId);
        Path embeddingDir = resolveRepositoryDir(baseDir, GlinerHliConstants.EMBEDDING_SUBDIR, config.embeddingRepoId);
        Files.createDirectories(glinerDir);
        Files.createDirectories(embeddingDir);
        // Files provided manually cannot be downloaded again, so they are kept whatever the revision
        if (config.autoDownloadModels) {
            removeFilesOfOtherRevision(glinerDir, config.glinerRepoRevision);
            removeFilesOfOtherRevision(embeddingDir, config.embeddingRepoRevision);
        }

        ensureGlinerModels(config, glinerDir);
        Path embeddingModelPath = ensureEmbeddingModels(config, embeddingDir);

        return new ModelPaths(baseDir, glinerDir, embeddingDir, embeddingModelPath);
    }

    /**
     * Removes the files in a repository folder if they were downloaded from another revision, and records the
     * configured one. Files without a recorded revision are assumed to be of the configured revision.
     *
     * @param repositoryDir existing local repository folder
     * @param configuredRevision configured VCS reference, blank for the main branch
     * @throws IOException if the revision cannot be read or recorded, or if a file cannot be removed
     */
    private void removeFilesOfOtherRevision(Path repositoryDir, String configuredRevision) throws IOException {
        String revision = normalizeRevision(configuredRevision);
        // Files.walk does not descend into a start folder that is a symbolic link
        Path root = repositoryDir.toRealPath();
        Path revisionFile = root.resolve(REVISION_FILE);
        if (Files.isRegularFile(revisionFile)) {
            String presentRevision = Files.readString(revisionFile).trim();
            if (presentRevision.equals(revision)) {
                return;
            }
            logger.info("Removing model files of revision {} from {}, as revision {} is configured", presentRevision,
                    root, revision);
            List<Path> outdated;
            try (Stream<Path> paths = Files.walk(root)) {
                outdated = paths.filter(path -> !path.equals(root) && !path.equals(revisionFile))
                        .sorted(Comparator.reverseOrder()).toList();
            }
            for (Path path : outdated) {
                Files.delete(path);
            }
        }
        // Recorded only after the removal, so that an incomplete removal is repeated
        Files.writeString(revisionFile, revision);
    }

    private static String normalizeRevision(String revision) {
        return revision.isBlank() ? DEFAULT_REVISION : revision.trim();
    }

    /**
     * Ensures all required GLiNER configuration, tokenizer, and variant-specific ONNX model files are present in
     * {@code glinerDir}.
     *
     * @param config active add-on configuration
     * @param glinerDir local target directory for GLiNER model artifacts
     * @throws IOException if a required file is missing and auto-download is disabled, or if downloading/parsing fails
     * @throws InterruptedException if interrupted while downloading
     * @throws URISyntaxException if the download URL is invalid
     */
    private void ensureGlinerModels(GlinerHliConfiguration config, Path glinerDir)
            throws IOException, InterruptedException, URISyntaxException {
        Path glinerConfigPath = resolveSafeChild(glinerDir, "gliner2_config.json");
        ensureFilePresent(config.glinerRepoId, config.glinerRepoRevision, "gliner2_config.json", glinerConfigPath,
                config.autoDownloadModels);
        ensureFilePresent(config.glinerRepoId, config.glinerRepoRevision, "config.json",
                resolveSafeChild(glinerDir, "config.json"), config.autoDownloadModels);
        ensureFilePresent(config.glinerRepoId, config.glinerRepoRevision, "tokenizer.json",
                resolveSafeChild(glinerDir, "tokenizer.json"), config.autoDownloadModels);
        ensureFilePresent(config.glinerRepoId, config.glinerRepoRevision, "tokenizer_config.json",
                resolveSafeChild(glinerDir, "tokenizer_config.json"), config.autoDownloadModels);

        boolean dualHead = config.glinerMode == GlinerMode.GLINER2_DUAL_HEAD;
        List<String> onnxRelPaths = resolveGlinerOnnxRelPaths(glinerConfigPath, config.glinerVariant, dualHead);
        for (String relPath : onnxRelPaths) {
            ensureFilePresent(config.glinerRepoId, config.glinerRepoRevision, relPath,
                    resolveSafeChild(glinerDir, relPath), config.autoDownloadModels);
        }
    }

    /**
     * Parses {@code gliner2_config.json} to determine the relative paths of the ONNX files required for the given
     * variant and inference mode.
     *
     * @param glinerConfigPath path to the local {@code gliner2_config.json} file
     * @param variant model variant key under {@code onnx_files} (e.g., {@code fp32}, {@code int8})
     * @param dualHead whether the dual-head classifier ONNX file should be included in addition to encoder and boundary
     * @return ordered list of normalized relative ONNX file paths
     * @throws IOException if the configuration file cannot be read, the variant is missing, or any path is invalid
     */
    static List<String> resolveGlinerOnnxRelPaths(Path glinerConfigPath, String variant, boolean dualHead)
            throws IOException {
        Gliner2ConfigDTO.OnnxFiles onnxFiles = Gliner2ConfigDTO.read(glinerConfigPath).variant(variant);
        List<String> files = new ArrayList<>();
        files.add(normalizeRelativePath(Objects.requireNonNullElse(onnxFiles.encoder(), "")));
        files.add(normalizeRelativePath(Objects.requireNonNullElse(onnxFiles.boundary(), "")));
        if (dualHead) {
            files.add(normalizeRelativePath(Objects.requireNonNullElse(onnxFiles.classifier(), "")));
        }
        return files;
    }

    /**
     * Ensures all required embedding model configuration, tokenizer, ONNX model, and optional external data shard
     * files are present in {@code embeddingDir}.
     *
     * @param config active add-on configuration
     * @param embeddingDir local target directory for embedding model artifacts
     * @return resolved path to the primary ONNX embedding model file
     * @throws IOException if a required file is missing and auto-download is disabled, or if downloading fails
     * @throws InterruptedException if interrupted while downloading or probing remote files
     * @throws URISyntaxException if the download URL is invalid
     */
    private Path ensureEmbeddingModels(GlinerHliConfiguration config, Path embeddingDir)
            throws IOException, InterruptedException, URISyntaxException {
        Path configJsonPath = resolveSafeChild(embeddingDir, "config.json");
        ensureFilePresent(config.embeddingRepoId, config.embeddingRepoRevision, "config.json", configJsonPath,
                config.autoDownloadModels);
        ensureFilePresent(config.embeddingRepoId, config.embeddingRepoRevision, "tokenizer.json",
                resolveSafeChild(embeddingDir, "tokenizer.json"), config.autoDownloadModels);
        ensureFilePresent(config.embeddingRepoId, config.embeddingRepoRevision, "tokenizer_config.json",
                resolveSafeChild(embeddingDir, "tokenizer_config.json"), config.autoDownloadModels);

        String normalizedModelRelPath = normalizeRelativePath(config.embeddingModelRelPath);
        Path modelPath = resolveSafeChild(embeddingDir, normalizedModelRelPath);

        String externalDataRelPath = normalizedModelRelPath + "_data";
        Path externalDataPath = resolveSafeChild(embeddingDir, externalDataRelPath);
        if (!Files.isRegularFile(externalDataPath)) {
            boolean needsExternalData = declaresExternalData(configJsonPath, normalizedModelRelPath);
            if (!needsExternalData && config.autoDownloadModels) {
                RemoteFile externalData = probeRemoteFile(config.embeddingRepoId, config.embeddingRepoRevision,
                        externalDataRelPath);
                // The model file is downloaded last, so its presence tells that this was settled before. Then the
                // probe is only an attempt, and a start without network does not fail for it.
                if (externalData == RemoteFile.UNKNOWN && !Files.isRegularFile(modelPath)) {
                    throw new IOException("Could not find out whether " + externalDataRelPath + " exists in "
                            + config.embeddingRepoId);
                }
                needsExternalData = externalData == RemoteFile.PRESENT;
            }
            if (needsExternalData) {
                ensureFilePresent(config.embeddingRepoId, config.embeddingRepoRevision, externalDataRelPath,
                        externalDataPath, config.autoDownloadModels);
            }
        }
        ensureFilePresent(config.embeddingRepoId, config.embeddingRepoRevision, normalizedModelRelPath, modelPath,
                config.autoDownloadModels);

        return modelPath;
    }

    /**
     * Verifies that {@code targetPath} exists as a non-empty regular file, downloading it from Hugging Face if missing
     * and {@code autoDownload} is enabled.
     *
     * @param repoId Hugging Face repository identifier ({@code owner/name})
     * @param revision VCS reference (commit hash or branch name)
     * @param repoRelPath repository-relative path of the artifact
     * @param targetPath destination path on the local filesystem
     * @param autoDownload whether missing files may be downloaded automatically
     * @throws IOException if the file is missing with {@code autoDownload} disabled, or if the download fails
     * @throws InterruptedException if interrupted while downloading
     * @throws URISyntaxException if the download URL is invalid
     */
    private void ensureFilePresent(String repoId, String revision, String repoRelPath, Path targetPath,
            boolean autoDownload) throws IOException, InterruptedException, URISyntaxException {
        if (Files.isRegularFile(targetPath) && Files.size(targetPath) > 0) {
            return;
        }
        if (!autoDownload) {
            throw new IOException("Required model file is missing and autoDownloadModels is disabled: " + targetPath);
        }
        downloadAtomically(repoId, revision, repoRelPath, targetPath);
    }

    /**
     * Downloads a single artifact from Hugging Face into a temporary sibling file and atomically moves it to
     * {@code targetPath} upon completion.
     *
     * @param repoId Hugging Face repository identifier ({@code owner/name})
     * @param revision VCS reference (commit hash or branch name)
     * @param repoRelPath repository-relative path of the artifact
     * @param targetPath destination path on the local filesystem
     * @throws IOException if the HTTP request fails, returns a non-2xx status, yields an empty file, or fails to move
     * @throws InterruptedException if the thread is interrupted before or during the download
     * @throws URISyntaxException if the download URL is invalid
     */
    private void downloadAtomically(String repoId, String revision, String repoRelPath, Path targetPath)
            throws IOException, InterruptedException, URISyntaxException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Model download interrupted before starting " + repoRelPath);
        }

        Path parent = targetPath.toAbsolutePath().getParent();
        if (parent == null) {
            throw new IOException("Invalid model file path: " + targetPath);
        }
        Files.createDirectories(parent);

        URI uri = buildResolveUri(repoId, revision, repoRelPath);
        logger.info("Downloading model artifact {} -> {}", uri, targetPath);

        // Unlike a total timeout, the idle timeout aborts stalled transfers without limiting large downloads
        Request request = httpClient.newRequest(uri).method(HttpMethod.GET).followRedirects(true)
                .idleTimeout(idleTimeout.toMillis(), TimeUnit.MILLISECONDS);
        InputStreamResponseListener listener = new InputStreamResponseListener();
        Path tmpFile = Files.createTempFile(parent, targetPath.getFileName().toString() + ".", ".tmp");
        try {
            request.send(listener);
            Response response = listener.get(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            int status = response.getStatus();
            if (status < 200 || status >= 300) {
                throw new IOException("HTTP " + status + " while downloading " + uri);
            }
            // Reading blocks at most for the idle timeout and responds to interruption
            try (InputStream in = listener.getInputStream()) {
                Files.copy(in, tmpFile, StandardCopyOption.REPLACE_EXISTING);
            }
            if (Files.size(tmpFile) == 0) {
                throw new IOException("Downloaded empty file from " + uri);
            }
            moveAtomically(tmpFile, targetPath);
            logger.info("Finished downloading {} ({} bytes)", targetPath.getFileName(), Files.size(targetPath));
        } catch (TimeoutException e) {
            request.abort(e);
            throw new IOException("Timed out waiting for a response from " + uri, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new IOException("Failed to download " + uri + ": " + cause.getMessage(), cause);
        } catch (IOException | InterruptedException e) {
            request.abort(e);
            throw e;
        } finally {
            deleteQuietly(tmpFile);
        }
    }

    /**
     * Sends an HTTP {@code HEAD} request to check whether an artifact exists in the specified Hugging Face repository.
     *
     * @param repoId Hugging Face repository identifier ({@code owner/name})
     * @param revision VCS reference (commit hash or branch name)
     * @param repoRelPath repository-relative path of the artifact
     * @return whether the artifact exists (2xx status code) or not (404), or that this is unknown for any other status
     *         code or an I/O error, e.g. without network or while requests are rate limited
     * @throws InterruptedException if interrupted while awaiting the response
     * @throws URISyntaxException if the download URL is invalid
     */
    private RemoteFile probeRemoteFile(String repoId, String revision, String repoRelPath)
            throws InterruptedException, URISyntaxException {
        URI uri = buildResolveUri(repoId, revision, repoRelPath);
        try {
            ContentResponse response = httpClient.newRequest(uri).method(HttpMethod.HEAD).followRedirects(true)
                    .timeout(HEAD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).send();
            int status = response.getStatus();
            if (status >= 200 && status < 300) {
                return RemoteFile.PRESENT;
            }
            if (status == HttpStatus.NOT_FOUND_404) {
                return RemoteFile.ABSENT;
            }
            logger.debug("HEAD probe for {} was answered with HTTP {}", uri, status);
            return RemoteFile.UNKNOWN;
        } catch (TimeoutException | ExecutionException e) {
            logger.debug("HEAD probe failed for {}: {}", uri, e.getMessage());
            return RemoteFile.UNKNOWN;
        }
    }

    /**
     * Inspects {@code transformers.js_config.use_external_data_format} in a model's {@code config.json} to determine
     * whether the specified ONNX model relies on an external {@code _data} companion file.
     *
     * @param configJsonPath path to the local {@code config.json} file
     * @param normalizedRepoRelPath normalized repository-relative path of the ONNX model
     * @return {@code true} if external data format is explicitly declared for the model; {@code false} otherwise
     */
    static boolean declaresExternalData(Path configJsonPath, String normalizedRepoRelPath) {
        if (!Files.isRegularFile(configJsonPath)) {
            return false;
        }
        try (Reader reader = Files.newBufferedReader(configJsonPath)) {
            @Nullable
            TransformersJsModelConfigDTO config = GSON.fromJson(reader, TransformersJsModelConfigDTO.class);
            TransformersJsModelConfigDTO.TransformersJsConfig jsConfig = config != null ? config.transformersJsConfig
                    : null;
            if (jsConfig != null && jsConfig.useExternalDataFormat instanceof JsonObject externalMap) {
                String fileName = Path.of(normalizedRepoRelPath).getFileName().toString();
                JsonElement byName = externalMap.get(fileName);
                JsonElement entry = byName != null ? byName : externalMap.get(normalizedRepoRelPath);
                if (entry instanceof JsonPrimitive value) {
                    return (value.isBoolean() && value.getAsBoolean()) || (value.isNumber() && value.getAsInt() > 0);
                }
            }
        } catch (IOException | JsonParseException e) {
            // Optional hint only; fallback HEAD probe still detects companion shards
        }
        return false;
    }

    /**
     * Builds the Hugging Face {@code resolve} download {@link URI} for a repository artifact.
     *
     * @param repoId Hugging Face repository identifier ({@code owner/name})
     * @param revision VCS reference (commit hash or branch name)
     * @param repoRelPath normalized repository-relative file path
     * @return resolved artifact {@link URI}
     * @throws URISyntaxException if the download URL is invalid
     */
    private URI buildResolveUri(String repoId, String revision, String repoRelPath) throws URISyntaxException {
        // Encodes characters such as spaces, which file names may contain
        String encodedPath = new URI(null, null, "/" + repoRelPath, null).toASCIIString();
        return new URI(baseUrl + repoId.trim() + "/resolve/" + normalizeRevision(revision) + encodedPath);
    }

    /**
     * Validates repository IDs, revisions, variant names, and relative model paths in {@code config} to prevent
     * malformed URLs or path traversal.
     *
     * @param config add-on configuration to validate
     * @throws IOException if any configured repository ID, revision, variant, or relative model path is invalid
     */
    private static void validateConfiguration(GlinerHliConfiguration config) throws IOException {
        if (!SAFE_REPO_ID.matcher(config.glinerRepoId.trim()).matches()) {
            throw new IOException("Invalid glinerRepoId: " + config.glinerRepoId);
        }
        if (!SAFE_REPO_ID.matcher(config.embeddingRepoId.trim()).matches()) {
            throw new IOException("Invalid embeddingRepoId: " + config.embeddingRepoId);
        }
        if (!SAFE_REVISION.matcher(normalizeRevision(config.glinerRepoRevision)).matches()) {
            throw new IOException("Invalid glinerRepoRevision: " + config.glinerRepoRevision);
        }
        if (!SAFE_REVISION.matcher(normalizeRevision(config.embeddingRepoRevision)).matches()) {
            throw new IOException("Invalid embeddingRepoRevision: " + config.embeddingRepoRevision);
        }
        if (!SAFE_VARIANT.matcher(config.glinerVariant.trim()).matches()) {
            throw new IOException("Invalid glinerVariant: " + config.glinerVariant);
        }
        normalizeRelativePath(config.embeddingModelRelPath);
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
        }
    }
}
