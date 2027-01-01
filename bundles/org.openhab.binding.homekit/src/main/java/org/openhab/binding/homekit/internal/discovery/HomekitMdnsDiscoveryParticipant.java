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
package org.openhab.binding.homekit.internal.discovery;

import static org.openhab.binding.homekit.internal.HomekitBindingConstants.*;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Consumer;
import java.util.stream.Stream;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.homekit.internal.enums.AccessoryCategory;
import org.openhab.core.config.discovery.AbstractDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.config.discovery.mdns.MDNSDiscoveryParticipant;
import org.openhab.core.io.net.mac.MacResolver;
import org.openhab.core.io.transport.mdns.MDNSClient;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Discovers new HomeKit server devices.
 * <p>
 * HomeKit devices advertise themselves using mDNS with the service type "_hap._tcp.local.".
 * Each device is identified by its unique id, which is included in the mDNS properties.
 * The device category is also included, allowing differentiation between bridges and accessories.
 * The discovery participant creates a ThingUID based on the unique id and device category.
 * <p>
 * Discovered devices are published as Things of type
 * {@link org.openhab.binding.homekit.internal.HomekitBindingConstants#THING_TYPE_ACCESSORY}
 * or {@link org.openhab.binding.homekit.internal.HomekitBindingConstants#THING_TYPE_BRIDGE}.
 * Discovered Things include properties such as model name, protocol version, and IP address.
 * <p>
 * This class does not perform active scanning; instead, it relies on the central mDNS discovery
 * service to notify it of new services.
 * <p>
 * To prevent mistaken discovery of the same device (e.g. when an accessory is migrated to
 * a bridge) the participant maintains a set of mapped unique Id's and MAC addresses. When a
 * unique Id or MAC is mapped then discovery results for that id are created as a Bridge rather
 * than an accessory Thing. The mapping list is persisted across restarts.
 * <p>
 * This class also registers itself as a {@link DiscoveryService}. This means that it can
 * discover things whose MAC address is not yet known, and persist those things in a pending
 * list until the MAC is resolved by a {@link MacResolver}, and when that happens it can
 * asynchronously notify the discovery of the Thing later.
 * <p>
 * HomeKit accessories may change their IP address and port when they restart, so the participant also keeps the
 * latest announced {@link HomekitEndpoint} of each accessory, keyed by its unique id. Thing handlers use it to find
 * their accessory when no address is configured, or when the configured one fails. Only managed Things get that
 * configuration updated from discovery results, so without this Things defined in files would keep a stale address.
 *
 * @author Andrew Fiddian-Green - Initial contribution
 * @author Arne Seime - Track accessory endpoints announced via mDNS
 */
@NonNullByDefault
@Component(service = { MDNSDiscoveryParticipant.class, DiscoveryService.class }, immediate = true, property = {
        "class.id=homekit" })
public class HomekitMdnsDiscoveryParticipant extends AbstractDiscoveryService implements MDNSDiscoveryParticipant {

    private static final String SERVICE_TYPE = "_hap._tcp.local.";
    private static final Duration LOOKUP_TIMEOUT = Duration.ofSeconds(3);

    private final Logger logger = LoggerFactory.getLogger(HomekitMdnsDiscoveryParticipant.class);
    private final Storage<String> mappedThingIdStore;
    private final Map<String, String> mappedThingIdCache = new ConcurrentHashMap<>();
    private final Map<String, DiscoveryInfo> pendingDiscoveryResults = new ConcurrentHashMap<>();

    private final Map<String, HomekitEndpoint> endpoints = new ConcurrentHashMap<>();
    // per accessory, the announced endpoints that failed since each of them was last tried; guarded by endpointLock
    private final Map<String, Set<HomekitEndpoint>> failedEndpoints = new HashMap<>();
    private final Object endpointLock = new Object();
    // counts the announcements, so that a lookup can tell whether one arrived while it ran; guarded by endpointLock
    private long announcements;
    private final Map<String, Set<Consumer<HomekitEndpoint>>> endpointListeners = new ConcurrentHashMap<>();

    private final MacResolver macResolver;
    private final MDNSClient mdnsClient;

    /**
     * Internal DTO holding all pre-parsed information needed for discovery. Used both for immediate
     * results and for pending asynchronous MAC resolution.
     * <p>
     * Note: the Thing UID is derived both before and after MAC resolution. The final decision is made
     * in buildDiscoveryResult() which always includes the MAC address. But if MAC is not yet known we
     * intentionally derive a UID that might wrongly be an accessory Thing instead of a Bridge. This is
     * acceptable because:
     * <ol>
     * <li>Most accessory Thing devices stay as such.</li>
     * <li>The mapping change (accessory Thing -> Bridge) is rare.</li>
     * <li>Even if it returns a temporarily wrong UID, OH re-discovery handles UID changes gracefully.</li>
     * </ol>
     */
    private final class DiscoveryInfo {
        final String ip;
        final int port;
        final String name;
        final String server;
        final String uniqueId;
        final AccessoryCategory category;
        final Map<String, String> properties;
        final @Nullable String mac;
        final ThingUID uid;

        DiscoveryInfo(String ip, int port, String name, String server, String uniqueId, AccessoryCategory category,
                Map<String, String> properties) {
            this(ip, port, name, server, uniqueId, category, properties, null);
        }

        DiscoveryInfo(String ip, int port, String name, String server, String uniqueId, AccessoryCategory category,
                Map<String, String> properties, @Nullable String mac) {
            this.ip = ip;
            this.port = port;
            this.name = name;
            this.server = server;
            this.uniqueId = uniqueId;
            this.category = category;
            this.properties = Collections.unmodifiableMap(new HashMap<>(properties));
            this.mac = (mac == null || mac.isBlank()) ? null : mac;
            this.uid = deriveUID(uniqueId, category, mac);
        }

        private ThingUID deriveUID(String uniqueId, AccessoryCategory category, @Nullable String mac) {
            boolean isBridge = AccessoryCategory.BRIDGE == category || isTypeMapped(uniqueId);
            if (!isBridge && mac != null) {
                isBridge = isTypeMapped(mac); // not yet checked if MAC not yet resolved
            }
            ThingTypeUID typeUID = isBridge ? THING_TYPE_BRIDGE : THING_TYPE_ACCESSORY;
            return new ThingUID(typeUID, uniqueId.replace(":", "").toLowerCase(Locale.ROOT)); // e.g. "a1b2c3d4e5f6"
        }

        DiscoveryInfo withMac(String newMac) {
            return new DiscoveryInfo(this.ip, this.port, this.name, this.server, this.uniqueId, this.category,
                    this.properties, newMac);
        }
    }

    /**
     * Constructor. The discovery participant is activated by the OSGi framework when the bundle is
     * started. The {@link AbstractDiscoveryService} is initialized to be a non-scanning service having
     * an empty supported thing type set. The constructor also loads the persisted mapped thing Ids and
     * finally registers itself as a listener for MAC address resolution.
     */
    @Activate
    public HomekitMdnsDiscoveryParticipant(@Reference StorageService service, @Reference MacResolver resolver,
            @Reference MDNSClient mdnsClient) {
        super(Collections.emptySet(), 0, false); // set up passive AbstractDiscoveryService
        mappedThingIdStore = service.getStorage(getClass().getName(), getClass().getClassLoader());
        for (String k : mappedThingIdStore.getKeys()) {
            String v = mappedThingIdStore.get(k);
            if (v != null) {
                mappedThingIdCache.put(k, v);
            }
        }
        macResolver = resolver;
        this.mdnsClient = mdnsClient;
    }

    @Deactivate
    protected void deactivate() {
        pendingDiscoveryResults.clear();
        mappedThingIdCache.clear();
        synchronized (endpointLock) {
            endpoints.clear();
            failedEndpoints.clear();
        }
        endpointListeners.clear();
    }

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return Set.of(THING_TYPE_BRIDGE, THING_TYPE_ACCESSORY);
    }

    @Override
    public String getServiceType() {
        return SERVICE_TYPE;
    }

    /**
     * Creates a DiscoveryResult for the given ServiceInfo. Returns null if the service properties do not contain a
     * valid unique id or accessory category, or IP address. If {@link MacResolver} does not provide a MAC address
     * immediately the discovery result is deferred until the {@link MacResolver} resolves it asynchronously.
     * 
     * @param service the ServiceInfo object from which to create the DiscoveryResult.
     */
    @Override
    public @Nullable DiscoveryResult createResult(ServiceInfo service) {
        DiscoveryInfo info = createDiscoveryInfo(service);
        if (info == null) {
            return null;
        }
        updateEndpoint(info, service);

        // if we already have a pending entry, don't start another pipeline
        DiscoveryInfo existing = pendingDiscoveryResults.putIfAbsent(info.ip, info);
        if (existing != null) {
            return null;
        }

        CompletableFuture<@Nullable String> macFuture = macResolver.resolveMac(info.ip);
        // fast path: MAC already cached / future already completed
        if (macFuture.isDone()) {
            String mac = macFuture.getNow(null);
            pendingDiscoveryResults.remove(info.ip);
            if (mac != null) {
                DiscoveryResult result = buildDiscoveryResult(info.withMac(mac));
                if (result != null) {
                    logger.trace("{}", result);
                    return result;
                }
            }
            return null;
        }

        // slow path: complete later when MAC is resolved
        macFuture.whenComplete((mac, ex) -> {
            if (mac != null) {
                macAddressResolved(info.ip, mac);
            } else {
                pendingDiscoveryResults.remove(info.ip);
                logger.debug("IP {} did not resolve", info.ip);
            }
        });

        return null; // no immediate result
    }

    /**
     * Returns the endpoint at which the accessory with the given unique id was last announced via mDNS.
     *
     * @param uniqueId the accessory's unique id
     * @return the last announced endpoint, or null if the accessory has not been seen yet
     */
    public @Nullable HomekitEndpoint getEndpoint(String uniqueId) {
        return endpoints.get(endpointKey(uniqueId));
    }

    /**
     * Actively queries mDNS for HomeKit accessories, updates the known endpoints, and returns the endpoint of the
     * accessory with the given unique id. This blocks for up to a few seconds. It is needed because the mDNS
     * discovery service only forwards announcements while background discovery is enabled.
     *
     * @param uniqueId the accessory's unique id
     * @param failed an endpoint of the accessory that could not be connected to, or null; if the accessory announces
     *            other addresses, one that has not failed yet is returned instead, so that each of them is tried before
     *            a failed one is tried again
     * @return the endpoint of the accessory, or null if this query did not find it
     */
    public @Nullable HomekitEndpoint lookupEndpoint(String uniqueId, @Nullable HomekitEndpoint failed) {
        long announcementsBefore;
        synchronized (endpointLock) {
            announcementsBefore = announcements;
        }
        // an accessory may be listed once per network interface, each time with other addresses
        Map<String, List<HomekitEndpoint>> found = new LinkedHashMap<>();
        for (ServiceInfo service : mdnsClient.list(SERVICE_TYPE, LOOKUP_TIMEOUT)) {
            DiscoveryInfo info = createDiscoveryInfo(service);
            if (info != null && info.port > 0) {
                List<HomekitEndpoint> candidates = found.computeIfAbsent(endpointKey(info.uniqueId),
                        k -> new ArrayList<>());
                getEndpoints(info, service).filter(e -> !candidates.contains(e)).forEach(candidates::add);
            }
        }
        String key = endpointKey(uniqueId);
        found.forEach((k, candidates) -> updateEndpoint(k, candidates, k.equals(key) ? failed : null, true));
        if (!found.containsKey(key)) {
            synchronized (endpointLock) {
                // an announcement that arrived meanwhile may be newer than what the lookup found, so keep it
                if (announcements == announcementsBefore) {
                    endpoints.remove(key); // no longer reachable via mDNS
                    failedEndpoints.remove(key);
                }
            }
            return null;
        }
        return endpoints.get(key);
    }

    /**
     * Registers a listener that is called with the new endpoint whenever the accessory with the given unique id is
     * announced at a different endpoint than before. The listener is called on the mDNS thread and must return
     * quickly.
     *
     * @param uniqueId the accessory's unique id
     * @param listener the listener
     */
    public void addEndpointListener(String uniqueId, Consumer<HomekitEndpoint> listener) {
        // add within compute(), so that a concurrent removal of the last listener cannot drop the set meanwhile
        endpointListeners.compute(endpointKey(uniqueId), (k, listeners) -> {
            Set<Consumer<HomekitEndpoint>> set = listeners != null ? listeners : new CopyOnWriteArraySet<>();
            set.add(listener);
            return set;
        });
    }

    /**
     * Removes a listener registered with {@link #addEndpointListener(String, Consumer)}.
     *
     * @param uniqueId the accessory's unique id
     * @param listener the listener
     */
    public void removeEndpointListener(String uniqueId, Consumer<HomekitEndpoint> listener) {
        endpointListeners.computeIfPresent(endpointKey(uniqueId), (k, listeners) -> {
            listeners.remove(listener);
            return listeners.isEmpty() ? null : listeners;
        });
    }

    private void updateEndpoint(DiscoveryInfo info, ServiceInfo service) {
        if (info.port <= 0) {
            return; // the accessory protocol always runs on an announced port; ignore incomplete records
        }
        updateEndpoint(endpointKey(info.uniqueId), getEndpoints(info, service).toList(), null, false);
    }

    private Stream<HomekitEndpoint> getEndpoints(DiscoveryInfo info, ServiceInfo service) {
        String hostName = getHostName(info.server, info.port);
        return getIps(service).map(ip -> new HomekitEndpoint(ip + ":" + info.port, hostName));
    }

    /**
     * Selects one of the announced endpoints of an accessory and notifies the listeners if it changed. An accessory
     * with several addresses may announce them in any order, so the known endpoint is kept while it is announced,
     * unless it failed. Endpoints that failed are skipped until every announced endpoint has been tried.
     * <p>
     * A single unsolicited record may list the addresses of only one network interface. So unless the record lists
     * the known endpoint, it replaces the known endpoint only if that has failed or is gone: the accessory announces
     * another port, which it does after a restart. A query collects the records of all interfaces, so it is complete.
     *
     * @param complete true if the candidates are all endpoints that the accessory announces
     */
    private void updateEndpoint(String key, List<HomekitEndpoint> candidates, @Nullable HomekitEndpoint failed,
            boolean complete) {
        if (candidates.isEmpty()) {
            return;
        }
        HomekitEndpoint endpoint;
        synchronized (endpointLock) {
            if (!complete) {
                announcements++;
            }
            Set<HomekitEndpoint> failedSet = failedEndpoints.computeIfAbsent(key, k -> new HashSet<>());
            if (failed != null) {
                failedSet.add(failed);
            }
            HomekitEndpoint known = endpoints.get(key);
            if (known != null && !complete && !failedSet.contains(known) && !candidates.contains(known)
                    && candidates.stream().allMatch(e -> port(e).equals(port(known)))) {
                logger.trace("Accessory {} also announced at {}; keeping {}", key, candidates, known.ipAddress());
                return;
            }
            if (complete) {
                failedSet.retainAll(candidates); // forget endpoints that are no longer announced
            }
            if (failedSet.containsAll(candidates)) {
                // every endpoint failed; start another round, beginning with those that did not fail last
                failedSet.clear();
                if (failed != null && candidates.size() > 1) {
                    failedSet.add(failed);
                }
            }
            endpoint = known != null && !failedSet.contains(known) && candidates.contains(known) ? known
                    : candidates.stream().filter(e -> !failedSet.contains(e)).findFirst().orElse(candidates.getFirst());
            if (endpoint.equals(endpoints.put(key, endpoint))) {
                return;
            }
        }
        logger.debug("Accessory {} announced at {} ({})", key, endpoint.ipAddress(), endpoint.hostName());
        Set<Consumer<HomekitEndpoint>> listeners = endpointListeners.get(key);
        if (listeners != null) {
            listeners.forEach(listener -> listener.accept(endpoint));
        }
    }

    private static String port(HomekitEndpoint endpoint) {
        String address = endpoint.ipAddress();
        return address.substring(address.lastIndexOf(':') + 1);
    }

    private static String endpointKey(String uniqueId) {
        return uniqueId.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Lambda method called from the MacResolver when a MAC address is resolved asynchronously. If the pending
     * discovery result still exists the discovery result is built and published as a Thing.
     * 
     * @param ip the IP address for which the MAC address was resolved.
     * @param mac the resolved MAC address.
     */
    private void macAddressResolved(String ip, String mac) {
        DiscoveryInfo info = pendingDiscoveryResults.remove(ip); // no longer pending
        if (info == null) {
            return;
        }
        DiscoveryResult result = buildDiscoveryResult(info.withMac(mac));
        if (result != null) {
            logger.trace("{}", result);
            thingDiscovered(result);
        }
    }

    /**
     * Builds a DiscoveryResult for the given {@link DiscoveryInfo}. This is used both for immediate
     * and deferred discovery when the MAC address has to resolved asynchronously. Returns null if
     * the discovery info does not contain a valid thing UID.
     * 
     * @param info the discovery info containing all necessary information to build the result.
     */
    private @Nullable DiscoveryResult buildDiscoveryResult(DiscoveryInfo info) {
        String mac = info.mac;
        if (mac == null) {
            return null; // safety
        }
        String hostIp = info.port > 0 ? info.ip + ":" + info.port : info.ip;

        DiscoveryResultBuilder builder = DiscoveryResultBuilder.create(info.uid);
        builder.withLabel(THING_LABEL_FMT.formatted(info.name, info.uniqueId)) //
                .withProperty(CONFIG_HTTP_HOST_HEADER, getHostName(info.server, info.port)) //
                .withProperty(CONFIG_IP_ADDRESS, hostIp) //
                .withProperty(CONFIG_UNIQUE_ID, info.uniqueId) //
                .withProperty(PROPERTY_ACCESSORY_CATEGORY, info.category.toString()) //
                .withProperty(Thing.PROPERTY_MAC_ADDRESS, mac) //
                .withRepresentationProperty(Thing.PROPERTY_MAC_ADDRESS);

        if (info.properties.get("md") instanceof String model) {
            builder.withProperty(Thing.PROPERTY_MODEL_ID, model);
        }
        if (info.properties.get("s#") instanceof String serial) {
            builder.withProperty(Thing.PROPERTY_SERIAL_NUMBER, serial);
        }
        if (info.properties.get("pv") instanceof String protocolVersion) {
            builder.withProperty(PROPERTY_PROTOCOL_VERSION, protocolVersion);
        }

        return builder.build();
    }

    /**
     * Extracts the ThingUID from the given ServiceInfo. Returns null if the service properties
     * do not contain a valid unique id or accessory category, or IP address. If the MAC address
     * is not yet resolved then the UID is derived based on the unique id and category, which
     * might temporarily be wrong. See {@link DiscoveryInfo} for comments on UID derivation.
     * 
     * @param service the ServiceInfo object from which to extract the ThingUID.
     */
    @Override
    public @Nullable ThingUID getThingUID(ServiceInfo service) {
        DiscoveryInfo info = createDiscoveryInfo(service);
        if (info == null) {
            return null;
        }
        String mac = macResolver.resolveMac(info.ip).getNow(null);
        if (mac != null) {
            info = info.withMac(mac);
        }
        return info.uid;
    }

    /**
     * The JmDNS library getProperties() method has a bug whereby it fails to return any properties
     * in the case that the TXT record contains zero length parts. This is a drop in replacement.
     * Fixed upstream by https://github.com/jmdns/jmdns/pull/355
     */
    private Map<String, String> getProperties(ServiceInfo service) {
        Map<String, String> map = new HashMap<>();
        byte[] bytes = service.getTextBytes();
        int i = 0;
        while (i < bytes.length) {
            int len = bytes[i++] & 0xFF;
            if (len == 0) { // skip zero length parts
                continue;
            }
            String[] parts = new String(bytes, i, len, StandardCharsets.UTF_8).split("=");
            map.put(parts[0], parts.length < 2 ? "" : parts[1].replaceFirst("\\u0000$", "")); // strip zero endings
            i += len;
        }
        return map;
    }

    /**
     * Returns the HomeKit host name. This is used in the 'Host' header in HAP HTTP requests. The name is based on the
     * accessory's mDNS server name. Duplicate accessories will disambiguate their names via a '-' suffix according to
     * the mDNS RFC. Spaces are escaped as '\032'. Any '.' suffix after the 'local' is trimmed. And if the port is
     * neither '0' nor the default 80 then a port suffix is added. For example: my\032accessory-2.local:12345
     *
     * @param server the mDNS server name of the accessory.
     * @param port the TCP port of the accessory.
     * @return the HomeKit HTTP HAP Host header name.
     */
    private String getHostName(String server, int port) {
        String hostName = server.endsWith(".") ? server.substring(0, server.length() - 1) : server;
        hostName = hostName.replace(" ", "\\032");
        if (port != 80 && port != 0) {
            hostName += ":" + port;
        }
        return hostName;
    }

    /**
     * Enables/disables mapping of discovered accessory Things to Bridges. When accessory Things are auto-
     * migrated to Bridges then we need to re-map re-discovery to create Bridges rather than accessory Things.
     * <p>
     * NOTE: In prior versions the lookup table was a key-value pair with both fields being the unique id,
     * however in newer versions the value is now the MAC address.
     * 
     * @param enable true to enable mapping, false to disable it
     * @param uniqueId the Thing uniqueId property for which discovery mapping shall be enabled
     * @param mac the MAC address of the device for which discovery mapping shall be enabled
     */
    public void setTypeMapping(boolean enable, String uniqueId, @Nullable String mac) {
        if (enable) {
            mappedThingIdCache.put(uniqueId, mac != null ? mac : uniqueId); // cache for quick lookup
            mappedThingIdStore.put(uniqueId, mac != null ? mac : uniqueId); // persist across restarts
        } else {
            mappedThingIdCache.remove(uniqueId);
            mappedThingIdStore.remove(uniqueId);
        }
    }

    /**
     * Helper method to check if the given id is currently associated with discovery thing type mapping. Checks
     * both unique Id and MAC address.
     */
    private boolean isTypeMapped(@Nullable String id) {
        return (id != null) && (mappedThingIdCache.keySet().contains(id) || mappedThingIdCache.values().contains(id));
    }

    /**
     * Helper method to get the first IPv4 address from a ServiceInfo, or null if none found.
     */
    private @Nullable String getIp(ServiceInfo service) {
        return getIps(service).findFirst().orElse(null);
    }

    private Stream<String> getIps(ServiceInfo service) {
        return Arrays.stream(service.getInet4Addresses()).filter(Objects::nonNull).map(ipv4 -> ipv4.getHostAddress());
    }

    /**
     * Helper method to create a DiscoveryInfo from a ServiceInfo. Returns null if the service properties
     * do not contain a valid unique id or accessory category, or IP address.
     */
    protected @Nullable DiscoveryInfo createDiscoveryInfo(ServiceInfo service) {
        String ip = getIp(service);
        if (ip == null) {
            return null;
        }
        Map<String, String> properties = getProperties(service);
        String uniqueId = properties.get("id");
        if (uniqueId == null) {
            return null;
        }
        AccessoryCategory category;
        try {
            String ci = properties.getOrDefault("ci", "");
            category = AccessoryCategory.from(Integer.parseInt(ci));
        } catch (IllegalArgumentException e) {
            return null;
        }
        return new DiscoveryInfo(ip, service.getPort(), service.getName(), service.getServer(), uniqueId, category,
                properties);
    }

    /**
     * This {@link AbstractDiscoveryService} discovery participant does not perform active scanning, it
     * relies on the mDNS discovery service.
     */
    @Override
    protected void startScan() {
        stopScan(); // no active scanning
    }
}
