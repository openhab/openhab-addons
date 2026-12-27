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
package org.openhab.binding.mail.internal;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.mail.Folder;
import javax.mail.MessagingException;
import javax.mail.Store;
import javax.mail.event.MessageChangedEvent;
import javax.mail.event.MessageChangedListener;
import javax.mail.event.MessageCountAdapter;
import javax.mail.event.MessageCountEvent;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sun.mail.imap.IMAPFolder;
import com.sun.mail.imap.IMAPStore;

/**
 * Monitors a single IMAP folder using RFC 2177 {@code IDLE} push notifications with periodic keep-alives,
 * automatic reconnect backoff, and non-blocking shutdown.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class ImapIdleFolderMonitor {
    private static final int[] BACKOFF_SECONDS = { 5, 10, 30, 60 };

    private final Logger logger = LoggerFactory.getLogger(ImapIdleFolderMonitor.class);

    private final String folderName;
    private final boolean readWrite;
    private final int idleTimeoutSeconds;
    private final ScheduledExecutorService scheduler;
    private final StoreConnector storeConnector;
    private final Listener listener;
    private final String threadName;

    private final Object keepAliveLock = new Object();
    private volatile boolean disposing = false;
    private final CountDownLatch stopLatch = new CountDownLatch(1);
    private final AtomicBoolean syncRequested = new AtomicBoolean(false);
    private final AtomicBoolean wakeScheduled = new AtomicBoolean(false);
    private @Nullable Thread monitorThread;
    private volatile @Nullable Store activeStore;
    private volatile @Nullable Folder activeFolder;
    private @Nullable ScheduledFuture<?> keepAliveFuture;

    /**
     * Functional interface for opening a connected JavaMail {@link Store}.
     */
    @FunctionalInterface
    public interface StoreConnector {
        Store connect() throws MessagingException;
    }

    /**
     * Callback interface for folder sync and connection lifecycle events.
     */
    public interface Listener {
        void onConnected();

        void onFolderSync(Folder folder) throws MessagingException, IOException;

        void onIdleUnsupported();

        void onConnectionError(@Nullable String message);
    }

    public ImapIdleFolderMonitor(String thingUid, String folderName, boolean readWrite, int idleTimeoutSeconds,
            ScheduledExecutorService scheduler, StoreConnector storeConnector, Listener listener) {
        this.folderName = folderName;
        this.readWrite = readWrite;
        this.idleTimeoutSeconds = Math.max(30, idleTimeoutSeconds);
        this.scheduler = scheduler;
        this.storeConnector = storeConnector;
        this.listener = listener;
        this.threadName = "OH-binding-mail-idle-" + thingUid + "-" + folderName;
    }

    public void start() {
        Thread thread = new Thread(this::runLoop, threadName);
        thread.setDaemon(true);
        monitorThread = thread;
        thread.start();
    }

    /**
     * Requests monitor shutdown without blocking the caller on network I/O.
     */
    public void stop() {
        disposing = true;
        stopLatch.countDown();
        cancelKeepAlive();

        Folder folderToClose = activeFolder;
        Store storeToClose = activeStore;
        Thread thread = monitorThread;
        if (thread != null) {
            thread.interrupt();
        }
        if (folderToClose != null || storeToClose != null) {
            scheduler.execute(() -> closeQuietly(folderToClose, storeToClose, true));
        }
    }

    private void runLoop() {
        int backoffIndex = 0;

        while (!isStopped()) {
            Store store = null;
            Folder folder = null;
            try {
                store = storeConnector.connect();
                activeStore = store;
                if (isStopped()) {
                    break;
                }

                if (!(store instanceof IMAPStore imapStore)) {
                    logger.warn("Store is not an IMAPStore for folder '{}', falling back to polling", folderName);
                    if (!isStopped()) {
                        listener.onIdleUnsupported();
                    }
                    return;
                }

                if (!imapStore.hasCapability("IDLE")) {
                    logger.warn("IMAP server does not support IDLE capability for folder '{}', falling back to polling",
                            folderName);
                    if (!isStopped()) {
                        listener.onIdleUnsupported();
                    }
                    return;
                }

                folder = imapStore.getFolder(folderName);
                activeFolder = folder;
                if (!(folder instanceof IMAPFolder imapFolder)) {
                    logger.warn("Folder '{}' is not an IMAPFolder, falling back to polling", folderName);
                    if (!isStopped()) {
                        listener.onIdleUnsupported();
                    }
                    return;
                }

                imapFolder.open(readWrite ? Folder.READ_WRITE : Folder.READ_ONLY);
                if (isStopped()) {
                    break;
                }

                imapFolder.addMessageCountListener(new MessageCountAdapter() {
                    @Override
                    public void messagesAdded(@Nullable MessageCountEvent event) {
                        logger.debug("IMAP IDLE messagesAdded event on folder '{}'", folderName);
                        requestSyncAndWake(imapFolder);
                    }

                    @Override
                    public void messagesRemoved(@Nullable MessageCountEvent event) {
                        logger.debug("IMAP IDLE messagesRemoved event on folder '{}'", folderName);
                        requestSyncAndWake(imapFolder);
                    }
                });
                imapFolder.addMessageChangedListener(new MessageChangedListener() {
                    @Override
                    public void messageChanged(@Nullable MessageChangedEvent event) {
                        logger.debug("IMAP IDLE messageChanged event on folder '{}'", folderName);
                        requestSyncAndWake(imapFolder);
                    }
                });

                // Initial sync upon connect/reconnect; report ONLINE only after initial sync succeeds
                syncRequested.set(false);
                if (isStopped()) {
                    break;
                }
                listener.onFolderSync(imapFolder);
                if (isStopped()) {
                    break;
                }
                backoffIndex = 0;
                listener.onConnected();

                while (!isStopped() && imapFolder.isOpen()) {
                    if (!syncRequested.getAndSet(false)) {
                        wakeScheduled.set(false);
                        scheduleKeepAlive(imapFolder);
                        try {
                            logger.debug("Entering IMAP IDLE on folder '{}' (keep-alive={}s)", folderName,
                                    idleTimeoutSeconds);
                            imapFolder.idle(true);
                        } finally {
                            cancelKeepAlive();
                        }
                    }

                    if (isStopped() || !imapFolder.isOpen()) {
                        break;
                    }

                    listener.onFolderSync(imapFolder);
                }
            } catch (MessagingException | IOException | RuntimeException e) {
                if (isStopped()) {
                    logger.debug("IMAP IDLE monitor for folder '{}' stopped during shutdown", folderName);
                    break;
                }
                logger.warn("IMAP IDLE connection error on folder '{}': {}", folderName, e.getMessage());
                listener.onConnectionError(e.getMessage());
            } finally {
                cancelKeepAlive();
                activeFolder = null;
                activeStore = null;
                closeQuietly(folder, store, disposing);
            }

            if (isStopped()) {
                break;
            }

            int delaySeconds = BACKOFF_SECONDS[Math.min(backoffIndex, BACKOFF_SECONDS.length - 1)];
            backoffIndex++;
            logger.debug("Reconnecting IMAP IDLE for folder '{}' in {}s", folderName, delaySeconds);
            try {
                if (stopLatch.await(delaySeconds, TimeUnit.SECONDS)) {
                    break;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private boolean isStopped() {
        return disposing || Thread.currentThread().isInterrupted();
    }

    private void requestSyncAndWake(IMAPFolder imapFolder) {
        syncRequested.set(true);
        if (!disposing && wakeScheduled.compareAndSet(false, true)) {
            scheduler.execute(() -> {
                if (!disposing && imapFolder.isOpen()) {
                    try {
                        logger.trace("Waking IMAP IDLE on folder '{}'", folderName);
                        imapFolder.getMessageCount();
                    } catch (MessagingException e) {
                        logger.debug("Failed waking IMAP IDLE on folder '{}': {}", folderName, e.getMessage());
                    }
                }
            });
        }
    }

    private void scheduleKeepAlive(IMAPFolder imapFolder) {
        synchronized (keepAliveLock) {
            cancelKeepAliveLocked();
            if (disposing) {
                return;
            }
            keepAliveFuture = scheduler.schedule(() -> {
                if (!disposing && imapFolder.isOpen()) {
                    try {
                        logger.trace("Sending IMAP keep-alive on folder '{}'", folderName);
                        imapFolder.getMessageCount();
                    } catch (MessagingException e) {
                        logger.debug("IMAP keep-alive failed on folder '{}': {}", folderName, e.getMessage());
                    }
                }
            }, idleTimeoutSeconds, TimeUnit.SECONDS);
        }
    }

    private void cancelKeepAlive() {
        synchronized (keepAliveLock) {
            cancelKeepAliveLocked();
        }
    }

    private void cancelKeepAliveLocked() {
        ScheduledFuture<?> future = keepAliveFuture;
        if (future != null) {
            future.cancel(false);
            keepAliveFuture = null;
        }
    }

    private void closeQuietly(@Nullable Folder folder, @Nullable Store store, boolean force) {
        if (folder != null) {
            try {
                if (folder.isOpen()) {
                    if (force && folder instanceof IMAPFolder imapFolder) {
                        imapFolder.forceClose();
                    } else {
                        folder.close(false);
                    }
                }
            } catch (MessagingException | IllegalStateException e) {
                logger.debug("Failed closing IMAP folder '{}': {}", folderName, e.getMessage());
            }
        }
        if (store != null) {
            try {
                if (store.isConnected()) {
                    store.close();
                }
            } catch (MessagingException | IllegalStateException e) {
                logger.debug("Failed closing IMAP store for folder '{}': {}", folderName, e.getMessage());
            }
        }
    }
}
