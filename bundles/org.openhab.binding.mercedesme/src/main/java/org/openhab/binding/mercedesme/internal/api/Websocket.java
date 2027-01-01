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
package org.openhab.binding.mercedesme.internal.api;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketClose;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketError;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketMessage;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketOpen;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketPong;
import org.eclipse.jetty.websocket.api.annotations.WebSocket;
import org.eclipse.jetty.websocket.api.exceptions.UpgradeException;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.mercedesme.internal.Constants;
import org.openhab.binding.mercedesme.internal.config.AccountConfiguration;
import org.openhab.binding.mercedesme.internal.handler.AccountHandler;
import org.openhab.binding.mercedesme.internal.utils.Utils;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.storage.Storage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.daimler.mbcarkit.proto.Client.ClientMessage;
import com.daimler.mbcarkit.proto.VehicleEvents;
import com.daimler.mbcarkit.proto.VehicleEvents.PushMessage;
import com.daimler.mbcarkit.proto.VehicleEvents.RefreshVehicleStatus;

/**
 * {@link Websocket} as socket endpoint to communicate with Mercedes
 *
 * @author Bernd Weymann - Initial contribution
 * @author Bernd Weymann - Remove loop cpaturing scheduler thread
 * @author Simon Spielmann - Added force update by refresh request
 * @author Simon Spielmann - Bound idle closes and scoped refresh requests to their session
 */
@WebSocket
@NonNullByDefault
public class Websocket extends RestApi {
    // Jetty's idle timeout is bidirectional, so our own outgoing pings keep resetting it - it only acts as a
    // coarse backstop. Dead connections are detected by the missed-pong watchdog (isPongOverdue()) instead.
    // set on the session in onConnect(): WebSocketClient.setIdleTimeout() would also set it on the shared HttpClient
    // passed in, i.e. for every binding that uses it. Package-private for WebsocketTest.
    static final int WS_IDLE_TIMEOUT_MS = 5 * 60 * 1000;
    // Jetty's handshake timeout is off by default; without it a handshake that never gets an answer never ends.
    // Its failure is reported through the future of connect(), see onConnectFailed()
    private static final long WS_HANDSHAKE_TIMEOUT_MS = 30 * 1000L;
    // randomized 1-3 minutes per connect - anti-bot pattern, same idea as AccountHandler.nextRefreshSeconds()
    private static final long WS_RUNTIME_MIN_MS = 60 * 1000L;
    private static final long WS_RUNTIME_MAX_MS = 3 * 60 * 1000L;
    // addon time of 1 minute for a new send command
    private static final int ADDON_MESSAGE_TIME_MS = 60 * 1000;
    // ping cadence and check-loop interval
    private static final int PING_INTERVAL_MS = 6 * 1000;
    // missed-pong watchdog: no pong within this window after a ping means the connection is dead
    static final long PONG_TIMEOUT_MS = 6 * 1000L;
    private static final long IDLE_CLOSE_TIMEOUT_MS = 6 * 1000L;
    // additional 5 minutes after keep alive
    private static final int KEEP_ALIVE_ADDON = 5 * 60 * 1000;
    // max reconnect attempts before falling back to full re-authorization
    private static final int MAX_RECONNECT_RETRIES = 5;
    // delay between reconnect attempts
    private static final int RECONNECT_DELAY_MS = 5000;
    // HTTP status returned by the handshake when we're rate limited
    private static final int HTTP_TOO_MANY_REQUESTS = 429;
    // max relogin attempts per 429 episode
    private static final int MAX_RELOGIN_ATTEMPTS = 3;
    // quadratic backoff base between 429 reconnect attempts: 10 * retryCounter^2 seconds
    private static final int RATE_LIMIT_BACKOFF_BASE_SECONDS = 10;

    private final Logger logger = LoggerFactory.getLogger(Websocket.class);
    private final AccountHandler accountHandler;
    private final ScheduledExecutorService scheduler = ThreadPoolManager
            .getPoolBasedSequentialScheduledExecutorService("mercedesme-websocket", null);

    private @Nullable ScheduledFuture<?> refresher;
    private @Nullable ScheduledFuture<?> idleCloseDeadline;
    // package-private for WebsocketTest, which seeds the connection attempt state directly
    volatile @Nullable WebSocketClient webSocketClient;
    // written by Jetty's session/frame callbacks, read by the scheduler thread
    private volatile @Nullable Session session;
    // package-private for WebsocketTest, which reads/seeds the watchdog state directly. Atomic because the
    // check-then-set in sendPing() and the clear in handlePong() run on different threads.
    final AtomicReference<@Nullable Instant> pingSentAt = new AtomicReference<>();
    private final Queue<QueuedCommand> commandQueue = new ConcurrentLinkedQueue<>();
    private volatile Instant runTill = Instant.now();
    volatile WebsocketState state = WebsocketState.STOPPED;
    private volatile boolean keepAlive = false;
    private volatile boolean disposed = true;
    // remains set through idle-close cleanup so refreshes can request a restart in either state
    private volatile boolean intentionalClose = false;
    // set by a refresh while the idle close is underway, the cleanup of the closed session then starts the next one
    private boolean startAfterClose = false;
    private volatile int reconnectAttempts = 0;
    // relogin attempts for the current 429 episode, reset on a successful connect
    private volatile int reloginAttempts = 0;
    // consecutive 429 reconnect attempts, reset once vehicle data is received again
    private volatile int rateLimitRetryCounter = 0;

    // Refresh requests share the command queue but have no command lifecycle to track.
    private static final CommandWriteListener REFRESH_LISTENER = new CommandWriteListener() {
        @Override
        public boolean beforeWrite() {
            return true;
        }

        @Override
        public boolean isDiscarded() {
            return false;
        }

        @Override
        public void onWritten() {
        }

        @Override
        public void onNotWritten() {
        }
    };

    @NonNullByDefault
    private record QueuedCommand(ClientMessage message, CommandWriteListener listener,
            @Nullable Session refreshSession) {
    }

    public enum WebsocketState {
        STOPPED,
        DISCONNECTED,
        CONNECTED,
        STARTED
    }

    public Websocket(AccountHandler atrl, HttpClient hc, AccountConfiguration ac, LocaleProvider l,
            Storage<String> store) {
        super(atrl, hc, ac, l, store);
        accountHandler = atrl;
    }

    /**
     * Regular update call from AccountHandler to refresh data according to refreshInterval
     */
    public void websocketUpdate() {
        scheduler.execute(this::doRefresh);
    }

    /**
     * Force update call from AccountHandler. On an open connection the service is asked for the full vehicle data of
     * the VIN, in any other state, including an idle close underway, this is the regular refresh. The decision whether
     * the connection is open runs as a task on the sequential scheduler, so it is ordered with start, stop and the
     * refresh cycles.
     *
     * @param vin vehicle to request the full update for
     */
    public void websocketForceUpdate(String vin) {
        scheduler.execute(() -> doForceUpdate(vin));
    }

    // package-private for WebsocketTest
    void doForceUpdate(String vin) {
        Session localSession = session;
        if (!disposed && state == WebsocketState.CONNECTED && !intentionalClose && localSession != null) {
            enqueueCommand(
                    ClientMessage.newBuilder()
                            .setRefreshVehicleStatus(RefreshVehicleStatus.newBuilder().setFinOrVin(vin)).build(),
                    REFRESH_LISTENER, localSession);
        } else {
            // not open: the full data arrives with the connection, so this is exactly the regular refresh
            doRefresh();
        }
    }

    /**
     * If proto update is received an acknowledge message needs to be sent to the server to avoid repeating this message
     * again and again.
     */
    public void sendAcknowledgeMessage(ClientMessage message) {
        Session localSession = session;
        if (localSession != null) {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                message.writeTo(baos);
                localSession.sendBinary(ByteBuffer.wrap(baos.toByteArray()), Callback.from(() -> {
                }, e -> logger.warn("Error sending acknowledge {} : {}", Utils.loggableText(message), e.getMessage())));
                logger.trace("Sent acknowledge {}", message.getMsgCase());
            } catch (IOException e) {
                logger.warn("Error sending acknowledge {} : {}", Utils.loggableText(message), e.getMessage());
            }
        } else {
            // a dropped ack is otherwise indistinguishable from the server never receiving it
            logger.debug("Cannot send acknowledge {} - no active session", message.getMsgCase());
        }
    }

    /**
     * Add command to the command queue to be sent to the server. Immediately request refresh to send command as soon as
     * possible.
     *
     * @param command to be sent
     * @param listener informed once the command was written or dropped
     */
    public void websocketAddCommand(ClientMessage command, CommandWriteListener listener) {
        enqueueCommand(command, listener, null);
    }

    // Package-private for WebsocketTest.
    void enqueueCommand(ClientMessage command, CommandWriteListener listener, @Nullable Session refreshSession) {
        commandQueue.add(new QueuedCommand(command, listener, refreshSession));
        // add time to execute command and websocket can cover updates
        runTill = Instant.now().plusMillis(ADDON_MESSAGE_TIME_MS);
        scheduler.execute(this::doRefresh);
    }

    /**
     * Dispose websocket in case of disposed AccountHandler. Cleanup stored files and stop web socket client.
     */
    public void websocketDispose(boolean disposed) {
        this.disposed = disposed;
        if (disposed) {
            runTill = Instant.MIN;
            keepAlive = false;
            ScheduledFuture<?> localRefresher = refresher;
            if (localRefresher != null) {
                localRefresher.cancel(false);
            }
            refresher = null;
            scheduler.execute(this::stop);
        }
    }

    /**
     * Set keep alive mode for web socket connection. If keep alive is set to true the web socket will not be closed
     *
     * @param alive
     */
    public void websocketKeepAlive(boolean alive) {
        if (!keepAlive) {
            if (alive) {
                logger.trace("WebSocket - keep alive start");
            }
        } else {
            if (!alive) {
                // after keep alive is finished add 5 minutes to cover e.g. door events after
                // trip is finished
                runTill = Instant.now().plusMillis(KEEP_ALIVE_ADDON);
                logger.trace("Websocket - keep alive stop - run till {}", runTill.toString());
            }
        }
        keepAlive = alive;
    }

    /**
     * Send message to the server if there is a command available in the command queue. Messages that their listener
     * refuses are dropped. Package-private for WebsocketTest.
     *
     * @return true if command is successfully submitted, false otherwise
     */
    boolean sendMessage() {
        Session localSession = session;
        QueuedCommand queued = pollWritable(localSession);
        if (queued != null) {
            ClientMessage message = queued.message();
            CommandWriteListener listener = queued.listener();
            if (logger.isTraceEnabled()) {
                logger.trace("Send Message {}", Utils.loggableText(message));
            }
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                message.writeTo(baos);
                if (localSession != null) {
                    localSession.sendBinary(ByteBuffer.wrap(baos.toByteArray()),
                            Callback.from(listener::onWritten, e -> {
                                logger.warn("Error sending message {} : {}", Utils.loggableText(message),
                                        e.getMessage());
                                listener.onNotWritten();
                            }));
                    if (logger.isTraceEnabled()) {
                        logger.trace("Send Message {} done", Utils.loggableText(message));
                    }
                    return true;
                } else {
                    logger.warn("Cannot send message {} - no session available", Utils.loggableText(message));
                    listener.onNotWritten();
                    return false;
                }
            } catch (IOException e) {
                logger.warn("Error sending message {} : {}", Utils.loggableText(message), e.getMessage());
                listener.onNotWritten();
            }
        }
        return false;
    }

    /**
     * Drops queued commands that will never be written. The account refresh calls it also when the login fails, so a
     * queued listener cannot keep a disposed vehicle handler.
     */
    public void websocketDropDiscardedCommands() {
        commandQueue.removeIf(
                queued -> (queued.refreshSession() != null && !Objects.equals(queued.refreshSession(), session))
                        || queued.listener().isDiscarded());
    }

    private @Nullable QueuedCommand pollWritable(@Nullable Session localSession) {
        QueuedCommand queued;
        while ((queued = commandQueue.poll()) != null) {
            if ((queued.refreshSession() == null || Objects.equals(queued.refreshSession(), localSession))
                    && queued.listener().beforeWrite()) {
                return queued;
            }
        }
        return null;
    }

    /**
     * Start the web socket client and connect to the server. If the web socket client is already running it will not
     */
    private void start() {
        if (!disposed && webSocketClient == null) {
            WebSocketClient localWebSocketClient = new WebSocketClient(httpClient);
            try {
                ClientUpgradeRequest request = getClientUpgradeRequest();
                String websocketURL = Utils.getWebsocketServer(config.region);
                logger.trace("Websocket start {} max message size {}", websocketURL,
                        localWebSocketClient.getMaxBinaryMessageSize());
                runTill = Instant.now().plusMillis(nextRuntimeMillis());
                localWebSocketClient.start();
                localWebSocketClient.connect(this, new URI(websocketURL), request)
                        .whenComplete((connectedSession, error) -> {
                            if (error != null) {
                                // can complete on this thread before the fields below are set - the sequential
                                // scheduler runs the check after start() has finished
                                scheduler.execute(() -> onConnectFailed(localWebSocketClient, error));
                            }
                        });
                webSocketClient = localWebSocketClient;
                state = WebsocketState.STARTED;
            } catch (Exception e) {
                // catch Exceptions of start stop and declare communication error
                accountHandler.handleWebsocketError(e);
            }
        }
    }

    /**
     * Randomized WebSocket lifetime between WS_RUNTIME_MIN_MS and WS_RUNTIME_MAX_MS (1-3 minutes) - a fixed
     * lifetime would be an easy anti-bot fingerprint.
     *
     * @return randomized runtime in milliseconds
     */
    private long nextRuntimeMillis() {
        return WS_RUNTIME_MIN_MS + (long) (Math.random() * (WS_RUNTIME_MAX_MS - WS_RUNTIME_MIN_MS));
    }

    /**
     * Backoff before the next reconnect attempt after an HTTP 429: grows quadratically with the number of
     * consecutive 429s (10 * counter^2 seconds).
     *
     * @return backoff in milliseconds
     */
    private long nextRateLimitBackoffMillis() {
        rateLimitRetryCounter++;
        long seconds = (long) RATE_LIMIT_BACKOFF_BASE_SECONDS * rateLimitRetryCounter * rateLimitRetryCounter;
        return seconds * 1000L;
    }

    /**
     * Handles a failed connection attempt. Jetty reports a failure before the session is open (handshake timeout,
     * HTTP error such as 429, connect or TLS error) only through the future returned by connect(); the annotated
     * {@code @OnWebSocketError} method is not called. Without this handler the state stays STARTED and start() never
     * connects again. Package-private for WebsocketTest.
     *
     * @param attempt client of the failed connection attempt
     * @param error failure of the connection attempt
     */
    void onConnectFailed(WebSocketClient attempt, Throwable error) {
        if (!attempt.equals(webSocketClient) || state != WebsocketState.STARTED) {
            logger.trace("Websocket connect failure of a previous attempt ignored: {}", error.getMessage());
            return;
        }
        logger.debug("Websocket connect failed: {}", error.getMessage());
        onClosedSession(error);
    }

    /**
     * @return true if the given error is an HTTP 429 returned by the WebSocket handshake
     */
    private boolean isTooManyRequests(@Nullable Throwable throwable) {
        return throwable instanceof UpgradeException upgradeException
                && upgradeException.getResponseStatusCode() == HTTP_TOO_MANY_REQUESTS;
    }

    /**
     * Refreshes the WebSocket connection: when CONNECTED it sends queued commands and a ping and reschedules
     * itself, otherwise it (re)starts the connection. Does nothing when disposed.
     */
    private void doRefresh() {
        // also without a connection, so a queued listener cannot keep a disposed vehicle handler
        websocketDropDiscardedCommands();
        if (disposed) {
            logger.trace("Refresh: Websocket disposed - state {}", state);
            return;
        }

        if (intentionalClose) {
            logger.trace("Refresh: Websocket is closing - connect again after the close");
            startAfterClose = true;
        } else if (state == WebsocketState.CONNECTED) {
            handleConnectedState();
        } else {
            logger.trace("Refresh: Websocket needs to be started - state {}", state);
            scheduler.execute(this::start);
        }
    }

    private void handleConnectedState() {
        logger.trace("Refresh: Websocket fine - state {}", state);
        if (isPongOverdue()) {
            // the idle timeout cannot detect this - our own outgoing pings reset it
            logger.debug("Websocket missed pong within {} ms - connection considered dead", PONG_TIMEOUT_MS);
            onClosedSession(new TimeoutException("No pong received within " + PONG_TIMEOUT_MS + " ms"));
            return;
        }
        if (sendMessage()) {
            // add additional runtime to execute and finish command
            runTill = runTill.plusMillis(ADDON_MESSAGE_TIME_MS);
        }
        sendPing();
        if (keepAlive || Instant.now().isBefore(runTill)) {
            // reschedule unconditionally: with a conditional reschedule the first call after onConnect
            // (refresher == null) would never schedule a follow-up and no further pings would be sent
            ScheduledFuture<?> localRefresher = refresher;
            if (localRefresher != null) {
                localRefresher.cancel(false);
            }
            refresher = scheduler.schedule(this::doRefresh, PING_INTERVAL_MS, TimeUnit.MILLISECONDS);
        } else {
            logger.debug("Websocket run time is over - disconnect");
            Session localSession = session;
            if (localSession != null) {
                intentionalClose = true;
                ScheduledFuture<?> localRefresher = refresher;
                if (localRefresher != null) {
                    localRefresher.cancel(false);
                    refresher = null;
                }
                idleCloseDeadline = scheduler.schedule(() -> {
                    if (localSession.equals(session)) {
                        logger.debug("Websocket idle close timed out - disconnecting session");
                        localSession.disconnect();
                    }
                }, IDLE_CLOSE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                localSession.close(StatusCode.NORMAL, "Client shutdown", Callback.NOOP);
            }
        }
    }

    /**
     * Request to disconnect the web socket session. This will close the session normally with a status code of 1000
     */
    private void disconnect() {
        Session localSession = session;
        if (localSession != null) {
            // close session normally
            localSession.close(StatusCode.NORMAL, "Client shutdown", Callback.NOOP);
        }
    }

    /**
     * Stop the web socket client and disconnect the session if it is still connected.
     */
    private void stop() {
        Session localSession = session;
        if (localSession != null) {
            logger.trace("Websocket stop - disconnect session first - state {}", state);
            if (!intentionalClose) {
                scheduler.execute(this::disconnect);
            }
        } else {
            logger.trace("Websocket stop - state {}", state);
            WebSocketClient localWebsocketClient = webSocketClient;
            if (localWebsocketClient != null) {
                try {
                    localWebsocketClient.stop();
                } catch (Exception e) {
                    logger.warn("Websocket stop exception: {}", e.getMessage());
                }
                localWebsocketClient.destroy();
                webSocketClient = null;
            }
            ScheduledFuture<?> deadline = idleCloseDeadline;
            if (deadline != null) {
                deadline.cancel(false);
                idleCloseDeadline = null;
            }
            intentionalClose = false;
            state = WebsocketState.STOPPED;
            if (startAfterClose) {
                startAfterClose = false;
                logger.trace("Websocket start after the idle close");
                start();
            }
        }
    }

    /**
     * Pings the server with an empty control frame - no payload, like the Mercedes-Me App's automatic
     * pingInterval. Package-private for WebsocketTest.
     */
    void sendPing() {
        Session localSession = session;
        if (localSession != null) {
            // keep the timestamp of a still-outstanding ping - handlePong() clears it once answered
            pingSentAt.compareAndSet(null, Instant.now());
            localSession.sendPing(ByteBuffer.allocate(0), Callback.NOOP);
        }
    }

    private void handlePong() {
        if (pingSentAt.getAndSet(null) == null) {
            logger.trace("Websocket received pong without matching ping");
        }
    }

    /**
     * Missed-pong watchdog - Jetty's idle timeout is reset by our own pings, so check directly whether a ping
     * is still outstanding for >= PONG_TIMEOUT_MS. Package-private for WebsocketTest.
     *
     * @return true if a ping was sent and no pong has been received within PONG_TIMEOUT_MS
     */
    boolean isPongOverdue() {
        Instant sent = pingSentAt.get();
        // ">=" - Duration.toMillis() truncates, so the boundary itself must count as overdue
        return sent != null && Duration.between(sent, Instant.now()).toMillis() >= PONG_TIMEOUT_MS;
    }

    private ClientUpgradeRequest getClientUpgradeRequest() {
        ClientUpgradeRequest request = new ClientUpgradeRequest();
        request.setTimeout(WS_HANDSHAKE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        request.setHeader("Authorization", getToken());
        request.setHeader("X-SessionId", UUID.randomUUID().toString());
        request.setHeader("X-TrackingId", UUID.randomUUID().toString());
        request.setHeader("Ris-Os-Name", Constants.RIS_OS_NAME);
        request.setHeader("Ris-Os-Version", Constants.RIS_OS_VERSION);
        request.setHeader("Ris-Sdk-Version", Utils.getRisSDKVersion(config.region));
        request.setHeader("X-Locale",
                localeProvider.getLocale().getLanguage() + "-" + localeProvider.getLocale().getCountry()); // de-DE
        // X-Applicationname is the short app id, User-Agent the full app/OS identifier string
        request.setHeader("User-Agent", Utils.getUserAgent(config.region));
        request.setHeader("X-Applicationname", Utils.getApplication(config.region));
        request.setHeader("Ris-Application-Version", Utils.getRisApplicationVersion(config.region));
        return request;
    }

    /**
     * web socket endpoints
     */

    @OnWebSocketMessage
    public void onBinaryMessage(ByteBuffer payload, Callback callback) {
        byte[] message = new byte[payload.remaining()];
        payload.get(message);
        callback.succeed();
        onByteArray(message, 0, message.length);
    }

    void onByteArray(byte[] blob, int offset, int length) {
        try {
            byte[] message = blob;
            if (offset != 0) {
                int offsetLength = length - offset;
                message = new byte[offsetLength];
                System.arraycopy(blob, offset, message, 0, offsetLength);
            }
            PushMessage pm = VehicleEvents.PushMessage.parseFrom(message);
            // real vehicle data flowing again means we're no longer blocked
            if (rateLimitRetryCounter > 0) {
                rateLimitRetryCounter = 0;
            }
            accountHandler.enqueueMessage(pm);
            logger.trace("Websocket Message {} size {}", pm.getMsgCase(), pm.getAllFields().size());
            /**
             * https://community.openhab.org/t/mercedes-me/136866/12
             * Release Websocket thread as early as possible to avoid exceptions
             *
             * 1. Websocket thread responsible for reading stream into PushMessage and enqueue for
             * AccountHandler.
             * 2. AccountHamdler thread responsible for handling PushMessage. In case of
             * update enqueue PushMessage
             * at VehicleHandöer
             * 3. VehicleHandler responsible to update channels
             */
        } catch (IOException e) {
            logger.warn("IOException decoding message {}", e.getMessage());
        } catch (Error err) {
            logger.warn("Error decoding message {}", err.getMessage());
        }
    }

    @OnWebSocketPong
    public void onPong(ByteBuffer payload) {
        handlePong();
    }

    @OnWebSocketOpen
    public void onConnect(Session session) {
        session.setIdleTimeout(Duration.ofMillis(WS_IDLE_TIMEOUT_MS));
        this.session = session;
        // a close flag left over from the previous session would make this one look closing
        intentionalClose = false;
        state = WebsocketState.CONNECTED;
        pingSentAt.set(null);
        reconnectAttempts = 0;
        // a successful connect ends the current relogin episode
        reloginAttempts = 0;
        accountHandler.handleConnected();
        logger.trace("Websocket connected - state {}", state);
        // websocket client is started and connected - time to refresh
        scheduler.execute(this::doRefresh);
    }

    @OnWebSocketClose
    public void onDisconnect(Session session, int statusCode, String reason) {
        logger.trace("Disconnected from server. Status {} Reason {}", statusCode, reason);
        onClosedSession(null);
    }

    @OnWebSocketError
    public void onError(Throwable t) {
        onClosedSession(t);
    }

    /**
     * Handles a server-initiated close and transport errors alike: unless this was our own idle-timeout close
     * or the binding is disposed, retry up to MAX_RECONNECT_RETRIES times before re-authorizing.
     */
    private void onClosedSession(@Nullable Throwable throwable) {
        if (state == WebsocketState.DISCONNECTED) {
            // Jetty fires both onError and onClose for the same event - without this guard the second call
            // would double count the attempts and schedule a second reconnect
            logger.trace("Websocket onClosedSession - already handled, ignoring duplicate close/error callback");
            return;
        }
        boolean skipReconnect = disposed || intentionalClose;
        session = null;
        state = WebsocketState.DISCONNECTED;
        pingSentAt.set(null);
        // stop web socket client for closed session
        scheduler.execute(this::stop);

        if (skipReconnect) {
            return;
        }

        if (isTooManyRequests(throwable)) {
            // rate limited: relogin with stored credentials, then back off before the next attempt
            reconnectAttempts = 0;
            if (reloginAttempts < MAX_RELOGIN_ATTEMPTS) {
                reloginAttempts++;
                logger.info("429 detected - trying relogin with stored credentials (attempt {}/{})", reloginAttempts,
                        MAX_RELOGIN_ATTEMPTS);
                // use the login result, not authTokenIsValid() - stale tokens would mask a failed relogin
                if (accountHandler.authorize()) {
                    logger.info("Relogin successful after 429");
                    reloginAttempts = MAX_RELOGIN_ATTEMPTS;
                } else {
                    logger.warn("Relogin after 429 failed (attempt {}/{})", reloginAttempts, MAX_RELOGIN_ATTEMPTS);
                }
            } else {
                logger.debug("429 detected - relogin attempts exhausted, waiting for backoff");
            }
            long backoffMillis = nextRateLimitBackoffMillis();
            logger.debug("Websocket rate limited (HTTP {}) - retry {} in {} ms", HTTP_TOO_MANY_REQUESTS,
                    rateLimitRetryCounter, backoffMillis);
            scheduler.schedule(this::start, backoffMillis, TimeUnit.MILLISECONDS);
            return;
        }

        if (throwable != null) {
            logger.debug("Websocket onClosedSession exception: {}", throwable.getMessage());
        }
        if (reconnectAttempts < MAX_RECONNECT_RETRIES) {
            reconnectAttempts++;
            logger.trace("Websocket reconnect attempt {}/{} in {} ms", reconnectAttempts, MAX_RECONNECT_RETRIES,
                    RECONNECT_DELAY_MS);
            scheduler.schedule(this::start, RECONNECT_DELAY_MS, TimeUnit.MILLISECONDS);
        } else {
            logger.debug("Websocket max reconnect attempts exceeded - falling back to re-authorization");
            reconnectAttempts = 0;
            if (throwable != null) {
                accountHandler.handleWebsocketError(throwable);
            }
            accountHandler.authorize();
        }
    }
}
