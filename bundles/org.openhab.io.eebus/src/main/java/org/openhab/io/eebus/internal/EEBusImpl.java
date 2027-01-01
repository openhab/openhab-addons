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
package org.openhab.io.eebus.internal;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.service.ReadyMarker;
import org.openhab.core.service.ReadyMarkerFilter;
import org.openhab.core.service.ReadyService;
import org.openhab.core.service.StartLevelService;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.io.eebus.EEBus;
import org.openhab.io.eebus.internal.cert.EEBusCertificateStorage;
import org.openmuc.jeebus.ship.api.AutoConnectPolicy;
import org.openmuc.jeebus.ship.api.ConfigBuilder;
import org.openmuc.jeebus.ship.api.ShipConfig;
import org.openmuc.jeebus.shipspine.ShipCommunication;
import org.openmuc.jeebus.shipspine.ShipCommunication.ConnectClientsTo;
import org.openmuc.jeebus.spine.api.Device;
import org.openmuc.jeebus.spine.api.Entity;
import org.openmuc.jeebus.spine.xsd.v1.DeviceTypeEnumType;
import org.openmuc.jeebus.spine.xsd.v1.EntityTypeEnumType;
import org.osgi.framework.Constants;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs a local EEBus SHIP/SPINE node presenting openHAB as a Controllable System (CS), and wires
 * its LPC/LPP use cases to whichever items are tagged with {@code eebus="lpc"}/{@code "lpp"}
 * metadata (see {@link EEBusChangeListener}). Analogous in structure to
 * {@code org.openhab.io.homekit.internal.HomekitImpl}, simplified to a single SHIP node instance
 * (EEBus's LPC/LPP use cases are household-wide singleton limits, unlike HomeKit's
 * many-accessories model).
 *
 * @author Stamate Viorel - Initial contribution
 */
@Component(service = { EEBus.class }, immediate = true, configurationPid = EEBusSettings.CONFIG_PID, property = {
        Constants.SERVICE_PID + "=org.openhab.eebus" })
@ConfigurableService(category = "io", label = "EEBus Integration", description_uri = "io:eebus")
@NonNullByDefault
public class EEBusImpl implements EEBus, ReadyService.ReadyTracker {

    private static final int CERTIFICATE_VALIDITY_DAYS = 3650;
    private static final String IDENTITY_STORAGE_KEY = "org.openhab.io.eebus.identity";
    private static final String BRAND = "openHAB";
    private static final String MODEL = "EEBus-Add-on";

    private final Logger logger = LoggerFactory.getLogger(EEBusImpl.class);

    private final StorageService storageService;
    private final ItemRegistry itemRegistry;
    private final MetadataRegistry metadataRegistry;
    private final EventPublisher eventPublisher;
    private final ReadyService readyService;
    private final ConfigurationAdmin configurationAdmin;

    private EEBusSettings settings;
    private boolean started;

    private @Nullable Device device;
    private @Nullable ShipCommunication shipCommunication;
    private @Nullable EEBusChangeListener changeListener;

    @Activate
    public EEBusImpl(@Reference StorageService storageService, @Reference ItemRegistry itemRegistry,
            @Reference MetadataRegistry metadataRegistry, @Reference EventPublisher eventPublisher,
            @Reference ReadyService readyService, @Reference ConfigurationAdmin configurationAdmin,
            Map<String, Object> properties) {
        this.storageService = storageService;
        this.itemRegistry = itemRegistry;
        this.metadataRegistry = metadataRegistry;
        this.eventPublisher = eventPublisher;
        this.readyService = readyService;
        this.configurationAdmin = configurationAdmin;
        this.settings = new Configuration(properties).as(EEBusSettings.class);
        readyService.registerTracker(this, new ReadyMarkerFilter().withType(StartLevelService.STARTLEVEL_MARKER_TYPE)
                .withIdentifier(Integer.toString(StartLevelService.STARTLEVEL_STATES)));
    }

    @Modified
    protected synchronized void modified(Map<String, Object> properties) {
        EEBusSettings newSettings = new Configuration(properties).as(EEBusSettings.class);
        boolean restart = settings.requiresRestart(newSettings);
        settings = newSettings;
        if (restart && started) {
            logger.info("EEBus: settings changed, restarting SHIP node");
            stopNode();
            startNode();
        }
    }

    @Override
    public synchronized void onReadyMarkerAdded(ReadyMarker readyMarker) {
        started = true;
        startNode();
    }

    @Override
    public synchronized void onReadyMarkerRemoved(ReadyMarker readyMarker) {
        started = false;
        stopNode();
    }

    @Deactivate
    protected synchronized void deactivate() {
        readyService.unregisterTracker(this);
        stopNode();
    }

    private void startNode() {
        try {
            Storage<String> certStorage = storageService.getStorage(EEBusCertificateStorage.class.getName(),
                    EEBusCertificateStorage.class.getClassLoader());
            EEBusCertificateStorage certificateStorage = new EEBusCertificateStorage(certStorage, IDENTITY_STORAGE_KEY,
                    "CN=" + ServiceNameSanitizer.sanitize(settings.friendlyName), CERTIFICATE_VALIDITY_DAYS);

            DeviceTypeEnumType deviceType = DeviceTypeEnumType.valueOf(settings.deviceType);
            EntityTypeEnumType entityType = EntityTypeEnumType.valueOf(settings.entityType);

            // jEEBus uses the SHIP ID as the mDNS host name, and SHIP clients connecting in send the
            // host name or the service instance name as TLS SNI, which the JDK rejects unless it is
            // LDH-only. A SPINE device address such as "d:_i:..." contains an underscore, so the SHIP
            // ID is a sanitized copy of it; the SPINE device below keeps the configured address.
            ShipConfig shipConfig = ConfigBuilder.aShipConfig()
                    .withServerBindAddresses(Set.of(new InetSocketAddress(settings.bindAddress, settings.port)))
                    .withWssPath(settings.wssPath).withId(ServiceNameSanitizer.sanitize(settings.deviceId))
                    .withMDnsDomain(settings.serviceDomain)
                    .withMDnsServiceInstance(ServiceNameSanitizer.sanitize(settings.friendlyName)).withBrand(BRAND)
                    .withType(settings.deviceType).withModel(MODEL).withCertificateStorage(certificateStorage)
                    .withCertificateDistinguishedName("CN=openhab-eebus")
                    .withCertificateValidity(CERTIFICATE_VALIDITY_DAYS)
                    .withTrustedSkis(parseTrustedSkis(settings.trustedSkis))
                    .withAutoConnectPolicy(AutoConnectPolicy.NONE).build();
            ShipCommunication communication = new ShipCommunication(toSpineShipConfig(shipConfig))
                    .withConnectClientsTo(ConnectClientsTo.valueOf(settings.connectPolicy));
            this.shipCommunication = communication;

            // LPC and LPP each get their own entity: jEEBus registers every limitation use case's
            // heartbeat check as a write validator on its entity's shared LoadControl feature, so on
            // one entity a partner that only speaks LPC gets every LPC write rejected by LPP's validator.
            Device newDevice = Device.getBuilder().withDeviceType(deviceType).withCommunication(communication)
                    .withId(settings.deviceId).addEntity().setType(entityType).applyToDevice().addEntity()
                    .setType(entityType).applyToDevice().build();
            this.device = newDevice;

            // Device.build() also adds an implicit DEVICE_INFORMATION entity alongside the one
            // requested above - getEntities() does not guarantee that entity comes first, so it
            // must be selected by type rather than assumed to be the sole/first entry (confirmed
            // live: addUseCase() on the DEVICE_INFORMATION entity throws
            // "Use case LpcCs does not allow entity type DEVICE_INFORMATION").
            List<Entity> entities = newDevice.getEntities().stream().filter(e -> e.getType() == entityType)
                    .sorted(Comparator.comparing((Entity e) -> e.getAddress().getEntity().get(0))).toList();
            if (entities.size() < 2) {
                throw new IllegalStateException("EEBus: expected two " + entityType + " entities on the built device");
            }
            this.changeListener = new EEBusChangeListener(itemRegistry, metadataRegistry, eventPublisher,
                    entities.get(0), entities.get(1));

            String ownSki = communication.getOwnSki();
            logger.info("EEBus: SHIP node started, own SKI: {}", ownSki);
            publishQrCode(ShipQrCode.text(ownSki, shipConfig.getId(), shipConfig.getBrand(), shipConfig.getType(),
                    shipConfig.getModel()));
        } catch (RuntimeException e) {
            logger.warn("EEBus: failed to start SHIP node", e);
            stopNode();
        }
    }

    /**
     * Stores the QR code in the add-on's own configuration, which is where Main UI reads it from.
     */
    void publishQrCode(String qrCode) {
        try {
            // A null location keeps a new configuration from being bound to this version of the bundle.
            org.osgi.service.cm.Configuration configuration = configurationAdmin
                    .getConfiguration(EEBusSettings.CONFIG_PID, null);
            Dictionary<String, Object> properties = configuration.getProperties();
            if (properties == null) {
                properties = new Hashtable<>();
            }
            properties.put("qrCode", qrCode);
            configuration.updateIfDifferent(properties);
        } catch (IOException | IllegalStateException e) {
            // The node works without the QR code, so this must not reach startNode(), which would stop it.
            logger.warn("EEBus: cannot store the pairing QR code: {}", e.getMessage());
        }
    }

    private void stopNode() {
        EEBusChangeListener listener = this.changeListener;
        if (listener != null) {
            listener.stop();
            this.changeListener = null;
        }
        Device dev = this.device;
        if (dev != null) {
            dev.close();
            this.device = null;
        } else {
            // Device.close() disconnects it, but a failed Device.build() leaves it to us
            ShipCommunication communication = this.shipCommunication;
            if (communication != null) {
                communication.disconnect();
            }
        }
        this.shipCommunication = null;
    }

    // SPINE 4.2.0 still needs the old config type and handles outgoing connections itself.
    @SuppressWarnings("removal")
    private static org.openmuc.jeebus.ship.node.ShipConfig toSpineShipConfig(ShipConfig config) {
        return new org.openmuc.jeebus.ship.node.ShipConfig(config.getId(), config.getServerEnabled(),
                config.getServerBindAddresses(), config.getAnyAddressEnabled(), config.getAutoAcceptEnabled(),
                config.getTrustedSkis(), config.getNetworkInterfaceScanInitialDelay(),
                config.getNetworkInterfaceScanInterval(), config.getmDnsServiceInstance(), config.getmDnsDomain(),
                config.getBrand(), config.getType(), config.getModel(), config.getCertificateStorage(),
                config.getCertificateValidity(), config.getCertificateDistinguishedName(), config.getWssPath(),
                config.isKeepAlive(), config.getAutoConnectPolicy(), config.getReconnectInitialDelay(),
                config.getReconnectMaxDelay(), config.getReconnectBackoffFactor(),
                config.getReconnectDelayAfterRegularClose());
    }

    static Set<String> parseTrustedSkis(String trustedSkis) {
        return Arrays.stream(trustedSkis.split(",")).map(String::trim).filter(ski -> !ski.isEmpty())
                .collect(Collectors.toSet());
    }

    @Override
    public synchronized @Nullable String getOwnSki() {
        ShipCommunication communication = this.shipCommunication;
        return communication == null ? null : communication.getOwnSki();
    }
}
