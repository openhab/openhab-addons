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
package org.openhab.io.openhabcloud.internal;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpProxy;
import org.eclipse.jetty.client.ProxyConfiguration;
import org.eclipse.jetty.client.Socks5Proxy;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.core.OpenHAB;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.events.AbstractEvent;
import org.openhab.core.events.Event;
import org.openhab.core.events.EventFilter;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.events.EventSubscriber;
import org.openhab.core.id.InstanceUUID;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.io.rest.Webhook;
import org.openhab.core.io.rest.WebhookService;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemNotFoundException;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.events.ItemEventFactory;
import org.openhab.core.items.events.ItemStateEvent;
import org.openhab.core.library.items.RollershutterItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.model.script.engine.action.ActionService;
import org.openhab.core.net.HttpServiceUtil;
import org.openhab.core.types.Command;
import org.openhab.core.types.TypeParser;
import org.openhab.core.util.StringUtils;
import org.openhab.io.openhabcloud.NotificationAction;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This class starts the cloud connection service and implements interface to communicate with the cloud.
 *
 * @author Victor Belov - Initial contribution
 * @author Kai Kreuzer - migrated code to new Jetty client and ESH APIs
 * @author Dan Cunningham - Extended notification enhancements
 */
@Component(service = { CloudService.class, EventSubscriber.class, ActionService.class,
        WebhookService.class }, configurationPid = "org.openhab.openhabcloud", property = Constants.SERVICE_PID
                + "=org.openhab.openhabcloud")
@ConfigurableService(category = "io", label = "openHAB Cloud", description_uri = CloudService.CONFIG_URI)
public class CloudService implements ActionService, CloudClientListener, EventSubscriber, WebhookService {

    protected static final String CONFIG_URI = "io:openhabcloud";

    private static final String CFG_EXPOSE = "expose";
    private static final String CFG_BASE_URL = "baseURL";
    private static final String CFG_MODE = "mode";
    private static final String SECRET_FILE_NAME = "openhabcloud" + File.separator + "secret";
    private static final String DEFAULT_URL = "https://myopenhab.org/";
    private static final int DEFAULT_LOCAL_OPENHAB_MAX_CONCURRENT_REQUESTS = 200;
    private static final int DEFAULT_LOCAL_OPENHAB_REQUEST_TIMEOUT = 30000;
    private static final String HTTPCLIENT_NAME = "openhabcloud";
    public static final String CLOUD_EVENT_SOURCE = "org.openhab.io.openhabcloud";

    private final Logger logger = LoggerFactory.getLogger(CloudService.class);

    public static String clientVersion = null;
    private CloudClient cloudClient;
    private String cloudBaseUrl = null;
    private final HttpClient httpClient;
    private final WebSocketClient webSocketClient;
    protected final ItemRegistry itemRegistry;
    protected final EventPublisher eventPublisher;

    private boolean remoteAccessEnabled = true;
    private Set<String> exposedItems = null;
    private int localPort;

    @Activate
    public CloudService(final @Reference HttpClientFactory httpClientFactory,
            final @Reference WebSocketFactory webSocketFactory, final @Reference ItemRegistry itemRegistry,
            final @Reference EventPublisher eventPublisher) {
        this.httpClient = httpClientFactory.createHttpClient(HTTPCLIENT_NAME);
        this.httpClient.setMaxConnectionsPerDestination(DEFAULT_LOCAL_OPENHAB_MAX_CONCURRENT_REQUESTS);
        this.httpClient.setConnectTimeout(DEFAULT_LOCAL_OPENHAB_REQUEST_TIMEOUT);
        this.httpClient.setFollowRedirects(false);
        this.webSocketClient = webSocketFactory.createWebSocketClient(HTTPCLIENT_NAME);

        this.itemRegistry = itemRegistry;
        this.eventPublisher = eventPublisher;
    }

    /**
     * This method sends notification message to mobile app through the openHAB Cloud service
     *
     * @param userId the {@link String} containing the openHAB Cloud user id to send message to
     * @param message the {@link String} containing a message to send to specified user id
     * @param icon the {@link String} containing a name of the icon to be used with this notification
     * @param tag the {@link String} containing tag of notification (formerly severity)
     * @param title the {@link String} containing the title to be used with this notification
     * @param referenceId the {@link String} identifier used to collapse and hide notifications
     * @param onClickAction the {@link String} containing the action to perform when clicked
     * @param mediaAttachmentUrl the {@link String} containing the media to attach to a notification
     * @param actionButton1 the {@link String} containing the action button in the format "Title=Action"
     * @param actionButton2 the {@link String} containing the action button in the format "Title=Action"
     * @param actionButton3 the {@link String} containing the action button in the format "Title=Action"
     */
    public void sendNotification(String userId, String message, @Nullable String icon, @Nullable String tag,
            @Nullable String title, @Nullable String referenceId, @Nullable String onClickAction,
            @Nullable String mediaAttachmentUrl, @Nullable String actionButton1, @Nullable String actionButton2,
            @Nullable String actionButton3) {
        logger.debug("Sending message '{}' to user id {}", message, userId);
        cloudClient.sendNotification(userId, message, icon, tag, title, referenceId, onClickAction, mediaAttachmentUrl,
                actionButton1, actionButton2, actionButton3);
    }

    /**
     * Sends an advanced notification to log. Log notifications are not pushed to user
     * devices but are shown to all account users in notifications log
     *
     * @param message the {@link String} containing a message to send to specified user id
     * @param icon the {@link String} containing a name of the icon to be used with this notification
     * @param severity the {@link String} containing severity (good, info, warning, error) of notification
     */
    public void sendLogNotification(String message, @Nullable String icon, @Nullable String severity) {
        logger.debug("Sending log message '{}'", message);
        cloudClient.sendLogNotification(message, icon, severity);
    }

    /**
     * Sends a broadcast notification. Broadcast notifications are pushed to all
     * mobile devices of all users of the account
     *
     * @param message the {@link String} containing a message to send to specified user id
     * @param icon the {@link String} containing a name of the icon to be used with this notification
     * @param tag the {@link String} containing tag of notification (formerly severity)
     * @param title the {@link String} containing the title to be used with this notification
     * @param referenceId the {@link String} identifier used to collapse and hide notifications
     * @param onClickAction the {@link String} containing the action to perform when clicked
     * @param mediaAttachmentUrl the {@link String} containing the media to attach to a notification
     * @param actionButton1 the {@link String} containing the action button in the format "Title=Action"
     * @param actionButton2 the {@link String} containing the action button in the format "Title=Action"
     * @param actionButton3 the {@link String} containing the action button in the format "Title=Action"
     */
    public void sendBroadcastNotification(String message, @Nullable String icon, @Nullable String tag,
            @Nullable String title, @Nullable String referenceId, @Nullable String onClickAction,
            @Nullable String mediaAttachmentUrl, @Nullable String actionButton1, @Nullable String actionButton2,
            @Nullable String actionButton3) {
        logger.debug("Sending broadcast message '{}' to all users", message);
        cloudClient.sendBroadcastNotification(message, icon, tag, title, referenceId, onClickAction, mediaAttachmentUrl,
                actionButton1, actionButton2, actionButton3);
    }

    /**
     * This method hides a notification by its tag through the openHAB Cloud service for a specific user
     *
     * @param userId the {@link String} containing the openHAB Cloud user id to hide messages for
     * @param tag the {@link String} containing severity group of notification
     *
     */
    public void hideNotificationByTag(String userId, String tag) {
        logger.debug("hiding with tag '{}' to user id {}", tag, userId);
        cloudClient.hideNotificationByTag(userId, tag);
    }

    /**
     * This method hides a notification by its tag through the openHAB Cloud service for all
     * mobile devices of all users of the account
     *
     * @param severity the {@link String} containing severity (good, info, warning, error) of notification
     *
     */
    public void hideBroadcastNotificationByTag(String tag) {
        logger.debug("hiding broadcast with tag '{}'", tag);
        cloudClient.hideBroadcastNotificationByTag(tag);
    }

    /**
     * This method hides a notification by its reference id through the openHAB Cloud service for a specific user
     *
     * @param userId the {@link String} containing the openHAB Cloud user id to hide messages for
     * @param severity the {@link String} containing severity group of notification
     *
     */
    public void hideNotificationByReferenceId(String userId, String referenceId) {
        logger.debug("hiding with referenceId '{}' to user id {}", referenceId, userId);
        cloudClient.hideNotificationByReferenceId(userId, referenceId);
    }

    /**
     * This method hides a notification by its reference id through the openHAB Cloud service for all
     * mobile devices of all users of the account
     *
     * @param severity the {@link String} containing severity (good, info, warning, error) of notification
     *
     */
    public void hideBroadcastNotificationByReferenceId(String referenceId) {
        logger.debug("hiding broadcast with referenceId '{}'", referenceId);
        cloudClient.hideBroadcastNotificationByReferenceId(referenceId);
    }

    private String substringBefore(String str, String separator) {
        int index = str.indexOf(separator);
        return index == -1 ? str : str.substring(0, index);
    }

    @Activate
    protected void activate(BundleContext context, Map<String, ?> config) {
        clientVersion = substringBefore(context.getBundle().getVersion().toString(), ".qualifier");
        localPort = HttpServiceUtil.getHttpServicePort(context);
        if (localPort == -1) {
            logger.warn("openHAB Cloud connector not started, since no local HTTP port could be determined");
        } else {
            logger.debug("openHAB Cloud connector activated");
            checkJavaVersion();
            modified(config);
        }
    }

    private void checkJavaVersion() {
        String version = System.getProperty("java.version");
        if (version != null && version.charAt(2) == '8') {
            // we are on Java 8, let's check the update
            String update = version.substring(version.indexOf('_') + 1);
            try {
                Integer uVersion = Integer.valueOf(update);
                if (uVersion < 101) {
                    logger.warn(
                            "You are running Java {} - the openhab Cloud connection requires at least Java 1.8.0_101, if your cloud server uses Let's Encrypt certificates!",
                            version);
                }
            } catch (NumberFormatException e) {
                logger.debug("Could not determine update version of java {}", version);
            }
        }
    }

    @Deactivate
    protected void deactivate() {
        logger.debug("openHAB Cloud connector deactivated");
        NotificationAction.unsetCloudService(this);
        if (cloudClient != null) {
            cloudClient.shutdown();
        }
        try {
            httpClient.stop();
        } catch (Exception e) {
            logger.debug("Could not stop Jetty http client", e);
        }
        try {
            webSocketClient.stop();
        } catch (Exception e) {
            logger.debug("Could not stop Jetty web socket client", e);
        }
    }

    @Modified
    protected void modified(Map<String, ?> config) {
        if (config != null && config.get(CFG_MODE) instanceof String cfgMode) {
            remoteAccessEnabled = "remote".equals(cfgMode);
        } else {
            logger.debug("remoteAccessEnabled is not set, keeping value '{}'", remoteAccessEnabled);
        }

        if (config != null && config.get(CFG_BASE_URL) instanceof String cfgBaseUrl) {
            cloudBaseUrl = cfgBaseUrl;
        } else {
            cloudBaseUrl = DEFAULT_URL;
        }

        exposedItems = new HashSet<>();
        Object expCfg = config == null ? null : config.get(CFG_EXPOSE);
        if (expCfg instanceof String value) {
            while (value.startsWith("[")) {
                value = value.substring(1);
            }
            while (value.endsWith("]")) {
                value = value.substring(0, value.length() - 1);
            }
            for (String itemName : Arrays.asList((value).split(","))) {
                exposedItems.add(itemName.trim());
            }
        } else if (expCfg instanceof Iterable iterable) {
            for (Object entry : iterable) {
                exposedItems.add(entry.toString());
            }
        }

        logger.debug("UUID = {}, secret = {}", censored(InstanceUUID.get()), censored(getSecret()));

        if (cloudClient != null) {
            cloudClient.shutdown();
        }

        if (!httpClient.isRunning()) {
            try {
                httpClient.start();
                // we act as a blind proxy, don't try to auto decode content
                httpClient.getContentDecoderFactories().clear();
            } catch (Exception e) {
                logger.error("Could not start Jetty http client", e);
            }
        }

        configureProxy(cloudBaseUrl, ProxySelector.getDefault());
        if (!webSocketClient.isRunning()) {
            try {
                webSocketClient.start();
            } catch (Exception e) {
                logger.error("Could not start Jetty web socket client", e);
            }
        }

        String localBaseUrl = "http://localhost:" + localPort;
        cloudClient = new CloudClient(httpClient, webSocketClient, InstanceUUID.get(), getSecret(),
                OpenHAB.getVersion(), cloudBaseUrl, localBaseUrl, remoteAccessEnabled, exposedItems);
        cloudClient.connect();
        cloudClient.setListener(this);
        NotificationAction.setCloudService(this);
    }

    /**
     * Makes the connection to the openHAB Cloud use the proxy that the JVM is configured with for the given URL, e.g.
     * by the system properties {@code https.proxyHost} or {@code socksProxyHost}. Jetty clients do not evaluate this
     * configuration themselves.
     */
    void configureProxy(String baseUrl, @Nullable ProxySelector proxySelector) {
        ProxyConfiguration proxyConfiguration = webSocketClient.getHttpClient().getProxyConfiguration();
        List.copyOf(proxyConfiguration.getProxies()).forEach(proxyConfiguration::removeProxy);
        if (proxySelector == null) {
            return;
        }
        try {
            List<Proxy> proxies = proxySelector.select(new URI(baseUrl));
            // the first entry is the preferred way to connect, which may be a direct connection
            if (proxies == null || proxies.isEmpty()
                    || !(proxies.get(0).address() instanceof InetSocketAddress address)) {
                return;
            }
            Proxy.Type type = proxies.get(0).type();
            String host = address.getHostString();
            int port = address.getPort();
            if (type == Proxy.Type.HTTP) {
                proxyConfiguration.addProxy(new HttpProxy(host, port));
            } else if (type == Proxy.Type.SOCKS) {
                proxyConfiguration.addProxy(new Socks5Proxy(host, port));
            } else {
                return;
            }
            logger.debug("Connecting to the openHAB Cloud through the {} proxy {}:{}", type, host, port);
        } catch (URISyntaxException | IllegalArgumentException e) {
            logger.debug("Cannot determine the proxy for the openHAB Cloud URL: {}", e.getMessage());
        }
    }

    @Override
    public CompletableFuture<Webhook> requestWebhook(String localPath) {
        CompletableFuture<Webhook> future = new CompletableFuture<>();
        if (localPath.isBlank() || !localPath.startsWith("/")) {
            future.completeExceptionally(new IllegalArgumentException("localPath must start with '/'"));
            return future;
        }
        CloudClient client = cloudClient;
        if (client != null) {
            client.registerWebhook(localPath, future);
        } else {
            future.completeExceptionally(new IllegalStateException("Cloud connector is not initialized"));
        }
        return future;
    }

    @Override
    public CompletableFuture<Void> removeWebhook(String localPath) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        if (localPath.isBlank() || !localPath.startsWith("/")) {
            future.completeExceptionally(new IllegalArgumentException("localPath must start with '/'"));
            return future;
        }
        CloudClient client = cloudClient;
        if (client != null) {
            client.removeWebhook(localPath, future);
        } else {
            future.completeExceptionally(new IllegalStateException("Cloud connector is not initialized"));
        }
        return future;
    }

    @Override
    public String getActionClassName() {
        return NotificationAction.class.getCanonicalName();
    }

    @Override
    public Class<?> getActionClass() {
        return NotificationAction.class;
    }

    /**
     * Reads the first line from specified file
     */

    private String readFirstLine(File file) {
        List<String> lines = null;
        try {
            lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            // no exception handling - we just return the empty String
        }
        return lines == null || lines.isEmpty() ? "" : lines.get(0);
    }

    /**
     * Writes a String to a specified file
     */

    private void writeFile(File file, String content) {
        // create intermediary directories
        File parentFile = file.getParentFile();
        if (parentFile != null) {
            parentFile.mkdirs();
        }
        try {
            Files.writeString(file.toPath(), content, StandardCharsets.UTF_8);
            logger.debug("Created file '{}' with content '{}'", file.getAbsolutePath(), censored(content));
        } catch (FileNotFoundException e) {
            logger.error("Couldn't create file '{}'.", file.getPath(), e);
        } catch (IOException e) {
            logger.error("Couldn't write to file '{}'.", file.getPath(), e);
        }
    }

    /**
     * Creates a random secret and writes it to the <code>userdata/openhabcloud</code>
     * directory. An existing <code>secret</code> file won't be overwritten.
     * Returns either existing secret from the file or newly created secret.
     */
    private String getSecret() {
        File file = new File(OpenHAB.getUserDataFolder() + File.separator + SECRET_FILE_NAME);
        String newSecretString = "";

        if (!file.exists()) {
            newSecretString = StringUtils.getRandomAlphanumeric(20);
            logger.debug("New secret = {}", censored(newSecretString));
            writeFile(file, newSecretString);
        } else {
            newSecretString = readFirstLine(file);
            logger.debug("Using secret at '{}' with content '{}'", file.getAbsolutePath(), censored(newSecretString));
        }

        return newSecretString;
    }

    private static String censored(String secret) {
        if (secret.length() < 4) {
            return "*******";
        }
        return secret.substring(0, 2) + "..." + secret.substring(secret.length() - 2, secret.length());
    }

    @Override
    public void sendCommand(String itemName, String commandString, @Nullable String source, @Nullable String userId) {
        try {
            Item item = itemRegistry.getItem(itemName);
            Command command = null;
            if ("toggle".equalsIgnoreCase(commandString)
                    && (item instanceof SwitchItem || item instanceof RollershutterItem)) {
                if (OnOffType.ON.equals(item.getStateAs(OnOffType.class))) {
                    command = OnOffType.OFF;
                }
                if (OnOffType.OFF.equals(item.getStateAs(OnOffType.class))) {
                    command = OnOffType.ON;
                }
                if (UpDownType.UP.equals(item.getStateAs(UpDownType.class))) {
                    command = UpDownType.DOWN;
                }
                if (UpDownType.DOWN.equals(item.getStateAs(UpDownType.class))) {
                    command = UpDownType.UP;
                }
            } else {
                command = TypeParser.parseCommand(item.getAcceptedCommandTypes(), commandString);
            }
            if (command != null) {
                logger.debug("Received command '{}' for item '{}'", commandString, itemName);
                eventPublisher.post(ItemEventFactory.createCommandEvent(itemName, command,
                        AbstractEvent.buildDelegatedSource(source, CLOUD_EVENT_SOURCE, userId)));
            } else {
                logger.warn("Received invalid command '{}' for item '{}'", commandString, itemName);
            }
        } catch (ItemNotFoundException e) {
            logger.warn("Received command '{}' for a non-existent item '{}'", commandString, itemName);
        }
    }

    @Override
    public Set<String> getSubscribedEventTypes() {
        return Set.of(ItemStateEvent.TYPE);
    }

    @Override
    public EventFilter getEventFilter() {
        return null;
    }

    @Override
    public void receive(Event event) {
        ItemStateEvent ise = (ItemStateEvent) event;
        if (supportsUpdates() && exposedItems != null && exposedItems.contains(ise.getItemName())) {
            cloudClient.sendItemUpdate(ise.getItemName(), ise.getItemState().toString());
        }
    }

    private boolean supportsUpdates() {
        return cloudBaseUrl.contains(CFG_BASE_URL);
    }
}
