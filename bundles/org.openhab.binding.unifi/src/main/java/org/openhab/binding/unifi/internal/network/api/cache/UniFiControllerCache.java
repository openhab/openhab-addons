/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.unifi.internal.network.api.cache;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.unifi.internal.network.api.cache.UniFiCache.Prefix;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiClient;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiDevice;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiNetwork;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiPortTuple;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiSite;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiSwitchPorts;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiVoucher;
import org.openhab.binding.unifi.internal.network.api.dto.UniFiWlan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Class to manager cache for the controller keeping track of all specific cache objects.
 *
 * @author Matthew Bowman - Initial contribution
 * @author Hilbrand Bouwkamp - Moved cache to this dedicated class.
 * @author Mark Herwege - Added guest vouchers
 */
@NonNullByDefault
public class UniFiControllerCache {

    private final Logger logger = LoggerFactory.getLogger(UniFiControllerCache.class);

    private final UniFiSiteCache sitesCache = new UniFiSiteCache();
    private final UniFiNetworkCache networksCache = new UniFiNetworkCache();
    private final UniFiWlanCache wlansCache = new UniFiWlanCache();
    private final UniFiDeviceCache devicesCache = new UniFiDeviceCache();
    private final UniFiClientCache clientsCache = new UniFiClientCache();
    private final UniFiClientCache insightsCache = new UniFiClientCache();
    private final UniFiVoucherCache vouchersCache = new UniFiVoucherCache();
    private final Map<String, UniFiSwitchPorts> devicesToPortTables = new ConcurrentHashMap<>();

    public void clear() {
        sitesCache.clear();
        networksCache.clear();
        wlansCache.clear();
        devicesCache.clear();
        clientsCache.clear();
        insightsCache.clear();
        vouchersCache.clear();
    }

    // Sites Cache

    public List<UniFiSite> setSites(final UniFiSite @Nullable [] sites) {
        sitesCache.putAll(sites);
        return List.of(sites);
    }

    public @Nullable UniFiSite getSite(final @Nullable String id) {
        return sitesCache.get(id);
    }

    public Collection<UniFiSite> getSites() {
        return sitesCache.values();
    }

    // Networks Cache

    public void putNetworks(final UniFiNetwork @Nullable [] networks) {
        networksCache.putAll(networks);
    }

    public @Nullable UniFiNetwork getNetwork(@Nullable final String id) {
        return networksCache.get(id);
    }

    public Collection<UniFiNetwork> getNetworks() {
        return networksCache.values();
    }

    // Wlans Cache

    public void putWlans(final UniFiWlan @Nullable [] wlans) {
        wlansCache.putAll(wlans);
    }

    public @Nullable UniFiWlan getWlan(@Nullable final String id) {
        return wlansCache.get(id);
    }

    public Collection<UniFiWlan> getWlans() {
        return wlansCache.values();
    }

    // Devices Cache

    /**
     * Puts the given devices, starting from the port data the previous cache has for them. The controller does not
     * always return the port table and overrides of a device, so the last known data is kept for devices that are
     * refreshed without them. The kept data refers to the given devices, not to those of the previous cache, which
     * would keep the previous cache, and through it the ones before, from being released.
     *
     * @param devices devices of the refresh
     * @param previous cache of the previous refresh
     */
    public void putDevices(final UniFiDevice @Nullable [] devices, final UniFiControllerCache previous) {
        if (devices != null) {
            Stream.of(devices).filter(Objects::nonNull).forEach(d -> {
                final String mac = d.getMac();
                final UniFiSwitchPorts previousSwitchPorts = mac == null ? null : previous.devicesToPortTables.get(mac);
                if (mac != null && previousSwitchPorts != null) {
                    devicesToPortTables.putIfAbsent(mac, previousSwitchPorts.copyFor(d));
                }
            });
        }
        putDevices(devices);
    }

    public void putDevices(final UniFiDevice @Nullable [] devices) {
        devicesCache.putAll(devices);
        if (devices != null) {
            Stream.of(devices).filter(Objects::nonNull).forEach(d -> {
                Stream.ofNullable(d.getPortTable()).forEach(pt -> {
                    final UniFiSwitchPorts switchPorts = devicesToPortTables.computeIfAbsent(d.getMac(),
                            p -> new UniFiSwitchPorts());

                    Stream.of(pt).forEach(p -> {
                        @SuppressWarnings("null")
                        final UniFiPortTuple tuple = switchPorts.computeIfAbsent(p.getPortIdx());

                        tuple.setDevice(d);
                        tuple.setTable(p);
                    });
                });
                Stream.ofNullable(d.getPortOverrides()).forEach(po -> {
                    final UniFiSwitchPorts tupleTable = devicesToPortTables.get(d.getMac());

                    if (tupleTable != null) {
                        Stream.of(po).forEach(p -> tupleTable.setOverride(p));
                    }
                });
            });
        }
    }

    public @Nullable UniFiDevice getDevice(@Nullable final String id) {
        return devicesCache.get(id);
    }

    public Collection<UniFiDevice> getDevices() {
        return devicesCache.values();
    }

    public UniFiSwitchPorts getSwitchPorts(@Nullable final String deviceId) {
        return deviceId == null ? new UniFiSwitchPorts()
                : devicesToPortTables.getOrDefault(deviceId, new UniFiSwitchPorts());
    }

    public Collection<UniFiSwitchPorts> getSwitchPorts() {
        return devicesToPortTables.values();
    }

    // Clients Cache

    public void putClients(final UniFiClient @Nullable [] clients) {
        clientsCache.putAll(clients);
    }

    /**
     * Keeps the last known IP address of clients that are now returned without one. The controller does not always
     * return the IP address of a disconnected client, so a client configured by its IP address is only found in the
     * insights by the id that was known for the address while the client was connected. An address is not kept when
     * its client has another one now, or when another client has taken it over.
     * <p>
     * Must be called after the clients of the refresh are put.
     *
     * @param previous cache of the previous refresh
     */
    public void keepClientIpAddressesOf(final UniFiControllerCache previous) {
        clientsCache.keepIdsOf(previous.clientsCache, Prefix.IP);
    }

    public Collection<UniFiClient> getClients() {
        return clientsCache.values();
    }

    public long countClients(final UniFiSite site, final Predicate<UniFiClient> filter) {
        return getClients().stream().filter(c -> site.isSite(c.getSite())).filter(filter::test).count();
    }

    public @Nullable UniFiClient getClient(@Nullable final String cid) {
        UniFiClient client = null;
        if (cid != null && !cid.isBlank()) {
            synchronized (this) {
                // mgb: first check active clients and fallback to insights if not found
                client = clientsCache.get(cid);
                if (client == null) {
                    final String id = clientsCache.getId(cid);

                    client = insightsCache.get(id == null ? cid : id);
                }
            }
            if (client == null) {
                logger.debug("Could not find a matching client for cid = {}", cid);
            }
        }
        return client;
    }

    public synchronized Stream<UniFiClient> getClientStreamForSite(final UniFiSite site) {
        return clientsCache.values().stream().filter(client -> client.getSite().equals(site));
    }

    // Insights Cache

    public void putInsights(final UniFiClient @Nullable [] insights) {
        insightsCache.putAll(insights);
    }

    // Vouchers Cache

    public void putVouchers(final UniFiVoucher @Nullable [] vouchers) {
        vouchersCache.putAll(vouchers);
    }

    public synchronized Stream<UniFiVoucher> getVoucherStreamForSite(final UniFiSite site) {
        return vouchersCache.values().stream().filter(voucher -> voucher.getSite().equals(site));
    }

    public @Nullable UniFiVoucher getVoucher(final UniFiSite site) {
        // Use one of the oldest vouchers first
        return getVoucherStreamForSite(site).min(Comparator.comparing(UniFiVoucher::getCreateTime)).orElse(null);
    }
}
