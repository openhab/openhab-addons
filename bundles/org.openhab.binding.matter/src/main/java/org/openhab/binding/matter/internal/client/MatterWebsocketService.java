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
package org.openhab.binding.matter.internal.client;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.OpenHAB;
import org.openhab.core.common.NamedThreadFactory;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A service for managing the Matter Node.js process
 * 
 * @author Dan Cunningham - Initial contribution
 */
@Component(service = MatterWebsocketService.class, scope = ServiceScope.SINGLETON)
@NonNullByDefault
public class MatterWebsocketService {
    private final Logger logger = LoggerFactory.getLogger(getClass());
    private static final Pattern LOG_PATTERN = Pattern
            .compile("^\\S+\\s+\\S+\\s+(TRACE|DEBUG|INFO|WARN|ERROR)\\s+(\\S+)\\s+(.*)$");
    private static final String MATTER_JS_PATH = "/matter-server/matter.js";
    // Delay before notifying listeners that the node process is ready. Also the delay before restarting it when it
    // exits after that.
    private static final int STARTUP_DELAY_SECONDS = 5;
    // Timeout for shutting down the node process
    private static final int SHUTDOWN_TIMEOUT_SECONDS = 3;
    // Delay before retrying when the node process fails to start or exits before it is ready. It doubles after each
    // failure up to the max.
    private static final int STARTUP_RETRY_DELAY_SECONDS = 30;
    private static final int STARTUP_RETRY_MAX_DELAY_SECONDS = 1800;
    private final List<NodeProcessListener> processListeners = new CopyOnWriteArrayList<>();
    private final ExecutorService executorService = Executors.newFixedThreadPool(3,
            new NamedThreadFactory("matter.MatterWebsocketService-executor"));
    private final ScheduledExecutorService scheduler = ThreadPoolManager
            .getScheduledPool("matter.MatterWebsocketService-scheduler");
    private final NodeJSRuntimeManager nodeManager;
    private volatile @Nullable ScheduledFuture<?> notifyFuture;
    private volatile @Nullable ScheduledFuture<?> restartFuture;
    // The Node.js process running the matter.js script
    private volatile @Nullable Process nodeProcess;
    // The state of the service, STARTING, READY, SHUTTING_DOWN
    private volatile ServiceState state = ServiceState.STARTING;
    // the port the node process is listening on
    private volatile int port;
    private AtomicBoolean restarting = new AtomicBoolean(false);
    // Changes on every stop. A start that sees a different value than when it was scheduled has been cancelled.
    private long generation;
    private int retryDelaySeconds = STARTUP_RETRY_DELAY_SECONDS;

    @Activate
    public MatterWebsocketService(final @Reference HttpClientFactory httpClientFactory) throws IOException {
        nodeManager = new NodeJSRuntimeManager(httpClientFactory.getCommonHttpClient());
        scheduledStart(0);
    }

    @Deactivate
    public void deactivate() {
        stopNode();
        executorService.shutdown();
    }

    public void restart() {
        stopNode();
        scheduledStart(STARTUP_DELAY_SECONDS);
    }

    public void addProcessListener(NodeProcessListener listener) {
        processListeners.add(listener);
        if (state == ServiceState.READY) {
            listener.onNodeReady(port);
        }
    }

    public void removeProcessListener(NodeProcessListener listener) {
        processListeners.remove(listener);
    }

    public void stopNode() {
        logger.debug("stopNode");
        Process nodeProcess;
        synchronized (this) {
            state = ServiceState.SHUTTING_DOWN;
            generation++;
            retryDelaySeconds = STARTUP_RETRY_DELAY_SECONDS;
            cancelFutures();
            nodeProcess = this.nodeProcess;
            this.nodeProcess = null;
        }
        if (nodeProcess != null && nodeProcess.isAlive()) {
            nodeProcess.destroy();
            try {
                // Wait for the process to terminate
                if (!nodeProcess.waitFor(SHUTDOWN_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)) {
                    nodeProcess.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.debug("Interrupted while waiting for Node process to stop", e);
            }
        }
    }

    public int getPort() {
        return port;
    }

    public boolean isReady() {
        return state == ServiceState.READY;
    }

    private void cancelFutures() {
        cancelNotifyFuture();
        ScheduledFuture<?> restartFuture = this.restartFuture;
        if (restartFuture != null && restartFuture.cancel(true)) {
            restarting.set(false);
        }
    }

    private void cancelNotifyFuture() {
        ScheduledFuture<?> notifyFuture = this.notifyFuture;
        if (notifyFuture != null) {
            // null the field so the next startup re-arms the READY transition in processStream()
            notifyFuture.cancel(true);
            this.notifyFuture = null;
        }
    }

    private synchronized void scheduledStart(int delay) {
        if (!restarting.compareAndSet(false, true)) {
            logger.debug("Restart already scheduled, skipping");
            return;
        }
        logger.debug("Scheduling restart in {} seconds", delay);
        long startGeneration = generation;
        restartFuture = scheduler.schedule(() -> {
            try {
                runNodeWithResource(startGeneration, MATTER_JS_PATH);
            } catch (IOException | RuntimeException e) {
                synchronized (this) {
                    if (startGeneration == generation) {
                        restarting.set(false);
                        // Only the first failure in a row is a warning
                        if (retryDelaySeconds == STARTUP_RETRY_DELAY_SECONDS) {
                            logger.warn("Failed to start the Matter Node process: {}, retrying in {} seconds",
                                    e.getMessage(), retryDelaySeconds);
                        } else {
                            logger.debug("Failed to start the Matter Node process: {}, retrying in {} seconds",
                                    e.getMessage(), retryDelaySeconds);
                        }
                        logger.debug("Matter Node process start failure", e);
                        scheduleRetry();
                    }
                }
            }
        }, delay, TimeUnit.SECONDS);
    }

    private synchronized void scheduleRetry() {
        scheduledStart(retryDelaySeconds);
        retryDelaySeconds = Math.min(retryDelaySeconds * 2, STARTUP_RETRY_MAX_DELAY_SECONDS);
    }

    private void runNodeWithResource(long startGeneration, String resourcePath, String... additionalArgs)
            throws IOException {
        state = ServiceState.STARTING;
        // This can take a while to download Node.js
        String nodePath = nodeManager.getNodePath();
        Path scriptPath = extractResourceToTempFile(resourcePath);
        Process process;
        synchronized (this) {
            if (startGeneration != generation) {
                logger.debug("Node process start was cancelled");
                Files.deleteIfExists(scriptPath);
                return;
            }
            process = startNodeProcess(nodePath, scriptPath, additionalArgs);
            restarting.set(false);
        }

        // Start output and error stream readers, bound to this specific process so a stale reader
        // cannot drive the READY transition for a newer process
        executorService.submit(
                () -> processStream(process, process.getInputStream(), "Error reading Node process output", true));
        executorService.submit(() -> processStream(process, process.getErrorStream(),
                "Error reading Node process error stream", false));

        // Wait for the process to exit in a separate thread
        executorService.submit(() -> {
            int exitCode = -1;
            try {
                exitCode = process.waitFor();
                logger.debug("Node process exited with code: {}", exitCode);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.debug("Interrupted while waiting for Node process to exit", e);
            } finally {
                try {
                    Files.deleteIfExists(scriptPath);
                } catch (IOException e) {
                    logger.debug("Failed to delete temporary script file", e);
                }

                boolean current;
                synchronized (this) {
                    // Not current after stopNode() or once a newer process has replaced it
                    current = process.equals(nodeProcess);
                    if (current) {
                        // the process died unexpectedly; drop a pending READY transition so it cannot flip a
                        // dead process to READY, then schedule the restart
                        cancelNotifyFuture();
                        if (state == ServiceState.READY) {
                            logger.debug("trying to restart, state: {}", state);
                            scheduledStart(STARTUP_DELAY_SECONDS);
                        } else {
                            logger.debug("Node process exited before it was ready, retrying in {} seconds",
                                    retryDelaySeconds);
                            scheduleRetry();
                        }
                    }
                }
                if (current) {
                    notifyExitListeners(exitCode);
                }
            }
        });
    }

    private Process startNodeProcess(String nodePath, Path scriptPath, String... additionalArgs) throws IOException {
        // matter.js 0.17 locks each storage directory with a "matter.lock"/"matter.pid" pair. The node process
        // normally releases these on shutdown, but if it was killed abruptly (e.g. SIGKILL) they are left behind.
        // matter.js then refuses to start if the recorded pid still appears alive, and because the check is a bare
        // kill(pid, 0) it can match an unrelated process or even one of the openHAB JVM's own thread ids (TIDs share
        // the pid number space on Linux), permanently blocking startup. We own a single node process whose previous
        // instance is always stopped before we get here, so clear any leftover lock files before (re)spawning.
        clearStaleStorageLocks();

        int port = findAvailablePort();
        List<String> command = new ArrayList<>();
        command.add(nodePath);
        command.add(scriptPath.toString());
        command.add("--host");
        command.add("localhost");
        command.add("--port");
        command.add(String.valueOf(port));
        command.add("--ignore-terminal-signals");
        command.addAll(List.of(additionalArgs));

        Process process = new ProcessBuilder(command).start();
        this.port = port;
        nodeProcess = process;
        return process;
    }

    private void processStream(Process process, InputStream inputStream, String errorMessage, boolean triggerNotify) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                // we only want to do this once, and only for the process this reader belongs to
                if (state == ServiceState.STARTING && triggerNotify && notifyFuture == null
                        && process.equals(nodeProcess)) {
                    notifyFuture = scheduler.schedule(() -> {
                        // Same lock as stopNode() and the exit handler. A stopped process never becomes READY.
                        synchronized (this) {
                            this.notifyFuture = null;
                            // only flip to READY if this is still the current, live process
                            if (!process.equals(nodeProcess) || !process.isAlive() || state != ServiceState.STARTING) {
                                return;
                            }
                            retryDelaySeconds = STARTUP_RETRY_DELAY_SECONDS;
                            state = ServiceState.READY;
                        }
                        notifyReadyListeners();
                    }, STARTUP_DELAY_SECONDS, TimeUnit.SECONDS);
                }
                if (logger.isTraceEnabled()) {
                    Matcher matcher = LOG_PATTERN.matcher(line);
                    if (matcher.matches()) {
                        String component = matcher.group(2);
                        String message = matcher.group(3);
                        logger.trace("{}: {}", component, message);
                    } else {
                        logger.trace(line);
                    }
                }
            }
        } catch (IOException e) {
            if (!state.equals(ServiceState.SHUTTING_DOWN)) {
                logger.debug("{}", errorMessage, e);
            }
        }
    }

    private void notifyExitListeners(int exitCode) {
        for (NodeProcessListener listener : processListeners) {
            listener.onNodeExit(exitCode);
        }
    }

    private void notifyReadyListeners() {
        for (NodeProcessListener listener : processListeners) {
            listener.onNodeReady(port);
        }
    }

    private Path extractResourceToTempFile(String resourcePath) throws IOException {
        Path tempFile = Files.createTempFile("node-script-", ".js");
        try (InputStream in = getClass().getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IOException("Resource not found: " + resourcePath);
            }
            Files.copy(in, tempFile, StandardCopyOption.REPLACE_EXISTING);
        }
        tempFile.toFile().deleteOnExit(); // Ensure the temp file is deleted on JVM exit
        return tempFile;
    }

    /**
     * Safety net for a node process that was killed abruptly: matter.js storage locks are normally released on
     * shutdown, but leftovers would otherwise block startup.
     */
    private void clearStaleStorageLocks() {
        File matterFolder = new File(OpenHAB.getUserDataFolder(), "matter");
        if (!matterFolder.isDirectory()) {
            return;
        }
        deleteStorageLocksRecursively(matterFolder);
    }

    private void deleteStorageLocksRecursively(File dir) {
        File[] entries = dir.listFiles();
        if (entries == null) {
            return;
        }
        for (File entry : entries) {
            if (entry.isDirectory()) {
                // Skip symlinked directories to avoid following symlink loops or traversing outside the
                // matter storage folder.
                if (Files.isSymbolicLink(entry.toPath())) {
                    continue;
                }
                deleteStorageLocksRecursively(entry);
            } else {
                String name = entry.getName();
                if ("matter.lock".equals(name) || "matter.pid".equals(name)) {
                    try {
                        Files.delete(entry.toPath());
                        logger.debug("Removed stale matter storage lock file {}", entry);
                    } catch (IOException e) {
                        logger.debug("Failed to remove stale matter storage lock file {}", entry, e);
                    }
                }
            }
        }
    }

    private int findAvailablePort() throws IOException {
        ServerSocket serverSocket = null;
        try {
            serverSocket = new ServerSocket(0);
            return serverSocket.getLocalPort();
        } finally {
            if (serverSocket != null) {
                try {
                    serverSocket.close();
                } catch (IOException e) {
                    logger.debug("Failed to close ServerSocket", e);
                }
            }
        }
    }

    public interface NodeProcessListener {
        void onNodeExit(int exitCode);

        void onNodeReady(int port);
    }

    public enum ServiceState {
        /**
         * The service is up and ready.
         */
        READY,

        /**
         * The service is in the process of starting but not yet ready.
         */
        STARTING,

        /**
         * The service is in the process of shutting down, so it shouldn't be restarted.
         */
        SHUTTING_DOWN
    }
}
