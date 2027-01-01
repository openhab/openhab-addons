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
package org.openhab.binding.homekit.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.openhab.binding.homekit.internal.HomekitBindingConstants.THING_TYPE_BRIDGE;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.io.net.mac.MacResolver;
import org.openhab.core.io.transport.mdns.MDNSClient;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;

/**
 * Unit tests for {@link HomekitMdnsDiscoveryParticipant}.
 * 
 * @author Andrew Fiddian-Green - Initial contribution
 * @author Arne Seime - Endpoint tracking tests
 */
@NonNullByDefault
class TestHomekitMdnsDiscoveryParticipant {

    private @NonNullByDefault({}) MacResolver macResolver;
    private @NonNullByDefault({}) MDNSClient mdnsClient;
    private @NonNullByDefault({}) StorageService storageService;
    private @NonNullByDefault({}) Storage<String> storage;
    private @NonNullByDefault({}) TestableHomekitParticipant participant;

    /**
     * Subclass to expose protected methods and capture discovery results for verification.
     */
    class TestableHomekitParticipant extends HomekitMdnsDiscoveryParticipant {

        @Nullable
        DiscoveryResult lastDiscovered;

        TestableHomekitParticipant(StorageService storageService, MacResolver resolver, MDNSClient mdnsClient) {
            super(storageService, resolver, mdnsClient);
        }

        @Override
        protected void thingDiscovered(DiscoveryResult result) {
            this.lastDiscovered = result;
            super.thingDiscovered(result);
        }
    }

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setup() {
        macResolver = mock(MacResolver.class);
        when(macResolver.resolveMac(any())).thenReturn(CompletableFuture.completedFuture(null));
        storageService = mock(StorageService.class);
        storage = mock(Storage.class);
        when(storageService.<String> getStorage(any(), any())).thenReturn(storage);
        mdnsClient = mock(MDNSClient.class);
        when(mdnsClient.list(any(), any(Duration.class))).thenReturn(new ServiceInfo[0]);
        participant = new TestableHomekitParticipant(storageService, macResolver, mdnsClient);
    }

    // ------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------

    private ServiceInfo mockService(String ip, String uniqueId, int category) {
        return mockService(ip, 1234, uniqueId, category);
    }

    private ServiceInfo mockService(String ip, int port, String uniqueId, int category) {
        ServiceInfo svc = mock(ServiceInfo.class);

        Inet4Address addr = mockInet4(ip);
        when(svc.getInet4Addresses()).thenReturn(new Inet4Address[] { addr });

        when(svc.getPort()).thenReturn(port);
        when(svc.getName()).thenReturn("TestDevice");
        when(svc.getServer()).thenReturn("test.local.");

        Map<String, String> props = Map.of("id", uniqueId, "ci", Integer.toString(category));

        when(svc.getTextBytes()).thenReturn(buildTxtRecord(props));

        return svc;
    }

    private Inet4Address mockInet4(String ip) {
        try {
            return (Inet4Address) InetAddress.getByName(ip);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    private byte[] buildTxtRecord(Map<String, String> props) {
        var baos = new java.io.ByteArrayOutputStream();
        props.forEach((k, v) -> {
            byte[] bytes = (k + "=" + v).getBytes(StandardCharsets.UTF_8);
            baos.write(bytes.length);
            baos.writeBytes(bytes);
        });
        return baos.toByteArray();
    }

    // ------------------------------------------------------------
    // TESTS
    // ------------------------------------------------------------

    @Test
    void testImmediateDiscoveryWhenMacCached() {
        ServiceInfo svc = mockService("10.0.0.2", "AA:BB:CC:DD:EE:FF", 1);

        when(macResolver.resolveMac("10.0.0.2")).thenReturn(CompletableFuture.completedFuture("AA:BB:CC:DD:EE:FF"));

        DiscoveryResult result = participant.createResult(svc);

        assertNotNull(result);
        assertEquals("AA:BB:CC:DD:EE:FF", result.getProperties().get("macAddress"));
    }

    @Test
    void testDeferredDiscoveryWhenMacNotCached() {
        ServiceInfo svc = mockService("10.0.0.3", "11:22:33:44:55:66", 1);

        // MAC not cached → return an incomplete future
        CompletableFuture<@Nullable String> futureMac = new CompletableFuture<>();
        when(macResolver.resolveMac("10.0.0.3")).thenReturn(futureMac);

        // createResult should return null because MAC is not yet known
        DiscoveryResult result = participant.createResult(svc);

        assertNull(result);
    }

    @Test
    void testAsyncCallbackPublishesResult() {
        ServiceInfo svc = mockService("10.0.0.4", "22:33:44:55:66:77", 1);

        // Create a future that is NOT completed yet
        CompletableFuture<@Nullable String> futureMac = new CompletableFuture<>();
        when(macResolver.resolveMac("10.0.0.4")).thenReturn(futureMac);

        // First call: MAC not yet known → no immediate result
        DiscoveryResult result = participant.createResult(svc);
        assertNull(result);
        assertNull(participant.lastDiscovered);

        // Now complete the future asynchronously
        futureMac.complete("22:33:44:55:66:77");

        // The participant should now have published the discovery
        DiscoveryResult discoveryResult = participant.lastDiscovered;
        assertNotNull(discoveryResult);
        assertEquals("22:33:44:55:66:77", discoveryResult.getProperties().get("macAddress"));
    }

    @Test
    void testNoDuplicateDiscoveryUnderRace() {
        ServiceInfo svc = mockService("10.0.0.5", "33:44:55:66:77:88", 1);

        // Create a future that we can complete manually
        CompletableFuture<@Nullable String> futureMac = new CompletableFuture<>();
        when(macResolver.resolveMac("10.0.0.5")).thenReturn(futureMac);

        // First call: MAC not yet known → no immediate result
        DiscoveryResult result = participant.createResult(svc);
        assertNull(result);
        assertNull(participant.lastDiscovered);

        // Complete the future once
        futureMac.complete("33:44:55:66:77:88");

        // Participant should publish exactly one discovery
        DiscoveryResult discoveryResult = participant.lastDiscovered;
        assertNotNull(discoveryResult);
        assertEquals("33:44:55:66:77:88", discoveryResult.getProperties().get("macAddress"));

        // Try completing again — should NOT publish a second discovery
        participant.lastDiscovered = null; // reset to detect duplicates
        futureMac.complete("33:44:55:66:77:88");

        // No new discovery should be published
        assertNull(participant.lastDiscovered);
    }

    @Test
    void testGetThingUIDPure() {
        ServiceInfo svc = mockService("10.0.0.6", "44:55:66:77:88:99", 1);

        var uid = participant.getThingUID(svc);

        assertNotNull(uid);
        assertEquals("445566778899", uid.getId());
    }

    @Test
    void testEndpointKnownBeforeMacIsResolved() {
        // the MAC resolver never completes; the endpoint must still be known
        when(macResolver.resolveMac("10.0.0.7")).thenReturn(new CompletableFuture<>());

        participant.createResult(mockService("10.0.0.7", 51827, "C1:4D:5B:11:B0:5A", 1));

        assertEquals(new HomekitEndpoint("10.0.0.7:51827", "test.local:51827"),
                participant.getEndpoint("C1:4D:5B:11:B0:5A"));
        assertEquals(new HomekitEndpoint("10.0.0.7:51827", "test.local:51827"),
                participant.getEndpoint("c1:4d:5b:11:b0:5a"), "unique id lookup ignores case");
        assertNull(participant.getEndpoint("AA:AA:AA:AA:AA:AA"));
    }

    @Test
    void testMigratedAccessoryIsRediscoveredAsBridgeAndKeepsItsEndpoint() {
        // an accessory that was auto-migrated to a bridge keeps announcing itself as a plain accessory (category 5)
        when(macResolver.resolveMac("10.0.0.20")).thenReturn(CompletableFuture.completedFuture("AA:BB:CC:00:00:20"));
        participant.setTypeMapping(true, "C1:4D:5B:11:B0:20", "AA:BB:CC:00:00:20");
        List<HomekitEndpoint> notified = new ArrayList<>();
        participant.addEndpointListener("C1:4D:5B:11:B0:20", notified::add);

        DiscoveryResult result = participant.createResult(mockService("10.0.0.20", 51827, "C1:4D:5B:11:B0:20", 5));

        assertNotNull(result);
        assertEquals(THING_TYPE_BRIDGE, result.getThingTypeUID(), "rediscovered as the bridge, not as a new accessory");
        HomekitEndpoint endpoint = new HomekitEndpoint("10.0.0.20:51827", "test.local:51827");
        assertEquals(endpoint, participant.getEndpoint("C1:4D:5B:11:B0:20"));
        assertEquals(List.of(endpoint), notified, "the bridge, which has the same unique id, is notified");
    }

    @Test
    void testListenerNotifiedOnlyWhenEndpointChanges() {
        List<HomekitEndpoint> notified = new ArrayList<>();
        Consumer<HomekitEndpoint> listener = notified::add;
        participant.addEndpointListener("C1:4D:5B:11:B0:5A", listener);

        participant.createResult(mockService("10.0.0.8", 51827, "C1:4D:5B:11:B0:5A", 1));
        participant.createResult(mockService("10.0.0.8", 51827, "C1:4D:5B:11:B0:5A", 1));
        // accessory restarted and now listens on another port
        participant.createResult(mockService("10.0.0.8", 64227, "C1:4D:5B:11:B0:5A", 1));
        // another accessory
        participant.createResult(mockService("10.0.0.9", 1111, "AA:AA:AA:AA:AA:AA", 1));

        assertEquals(List.of(new HomekitEndpoint("10.0.0.8:51827", "test.local:51827"),
                new HomekitEndpoint("10.0.0.8:64227", "test.local:64227")), notified);

        participant.removeEndpointListener("C1:4D:5B:11:B0:5A", listener);
        participant.createResult(mockService("10.0.0.8", 40000, "C1:4D:5B:11:B0:5A", 1));
        assertEquals(2, notified.size());
    }

    @Test
    void testIncompleteAnnouncementIgnored() {
        participant.createResult(mockService("10.0.0.10", 0, "C1:4D:5B:11:B0:5A", 1));

        assertNull(participant.getEndpoint("C1:4D:5B:11:B0:5A"));
    }

    @Test
    void testLookupEndpointQueriesMdns() {
        ServiceInfo other = mockService("10.0.0.11", 2222, "AA:AA:AA:AA:AA:AA", 1);
        ServiceInfo wanted = mockService("10.0.0.12", 3333, "C1:4D:5B:11:B0:5A", 1);
        when(mdnsClient.list(eq("_hap._tcp.local."), any(Duration.class)))
                .thenReturn(new ServiceInfo[] { other, wanted });

        assertEquals(new HomekitEndpoint("10.0.0.12:3333", "test.local:3333"),
                participant.lookupEndpoint("C1:4D:5B:11:B0:5A", null));
        assertEquals(new HomekitEndpoint("10.0.0.11:2222", "test.local:2222"),
                participant.getEndpoint("AA:AA:AA:AA:AA:AA"));
        assertNull(participant.lookupEndpoint("BB:BB:BB:BB:BB:BB", null));
    }

    @Test
    void testLookupKeepsAnEndpointAnnouncedWhileItRuns() {
        ServiceInfo announced = mockService("10.0.0.14", 4444, "C1:4D:5B:11:B0:5A", 1);
        // the lookup misses the accessory, which announces itself before the lookup has finished
        when(mdnsClient.list(eq("_hap._tcp.local."), any(Duration.class))).thenAnswer(invocation -> {
            participant.createResult(announced);
            return new ServiceInfo[0];
        });

        assertNull(participant.lookupEndpoint("C1:4D:5B:11:B0:5A", null));
        assertEquals(new HomekitEndpoint("10.0.0.14:4444", "test.local:4444"),
                participant.getEndpoint("C1:4D:5B:11:B0:5A"));

        // a later lookup that misses it again, with no announcement meanwhile, forgets it
        when(mdnsClient.list(eq("_hap._tcp.local."), any(Duration.class))).thenReturn(new ServiceInfo[0]);
        assertNull(participant.lookupEndpoint("C1:4D:5B:11:B0:5A", null));
        assertNull(participant.getEndpoint("C1:4D:5B:11:B0:5A"));
    }

    @Test
    void testAccessoryWithSeveralAddressesKeepsTheOneInUse() {
        List<HomekitEndpoint> notified = new ArrayList<>();
        participant.addEndpointListener("C1:4D:5B:11:B0:5A", notified::add);

        ServiceInfo first = mockService("10.0.0.13", 51827, "C1:4D:5B:11:B0:5A", 1);
        when(first.getInet4Addresses())
                .thenReturn(new Inet4Address[] { mockInet4("10.0.0.13"), mockInet4("10.0.1.13") });
        ServiceInfo reordered = mockService("10.0.1.13", 51827, "C1:4D:5B:11:B0:5A", 1);
        when(reordered.getInet4Addresses())
                .thenReturn(new Inet4Address[] { mockInet4("10.0.1.13"), mockInet4("10.0.0.13") });

        participant.createResult(first);
        participant.createResult(reordered);
        participant.createResult(first);

        assertEquals(List.of(new HomekitEndpoint("10.0.0.13:51827", "test.local:51827")), notified);
        assertEquals(new HomekitEndpoint("10.0.0.13:51827", "test.local:51827"),
                participant.getEndpoint("C1:4D:5B:11:B0:5A"));

        // a record of the other interface alone does not show that the address in use is gone
        participant.createResult(mockService("10.0.1.13", 51827, "C1:4D:5B:11:B0:5A", 1));
        assertEquals(1, notified.size(), "the session on the address in use is kept");

        // a query that no longer finds the address in use does
        ServiceInfo onlyOther = mockService("10.0.1.13", 51827, "C1:4D:5B:11:B0:5A", 1);
        when(mdnsClient.list(eq("_hap._tcp.local."), any(Duration.class))).thenReturn(new ServiceInfo[] { onlyOther });
        participant.lookupEndpoint("C1:4D:5B:11:B0:5A", null);
        assertEquals(new HomekitEndpoint("10.0.1.13:51827", "test.local:51827"), notified.getLast());
    }

    @Test
    void testSingleRecordReplacesTheEndpointInUseOnlyAfterARestart() {
        List<HomekitEndpoint> notified = new ArrayList<>();
        participant.addEndpointListener("C1:4D:5B:11:B0:5A", notified::add);
        participant.createResult(mockService("10.0.0.17", 51827, "C1:4D:5B:11:B0:5A", 1));

        // an unsolicited record that lists only the accessory's address on another interface
        participant.createResult(mockService("10.0.1.17", 51827, "C1:4D:5B:11:B0:5A", 1));
        assertEquals(new HomekitEndpoint("10.0.0.17:51827", "test.local:51827"),
                participant.getEndpoint("C1:4D:5B:11:B0:5A"));
        assertEquals(1, notified.size(), "a healthy session must not be replaced");

        // after a restart the accessory announces another port, so the endpoint in use is gone
        participant.createResult(mockService("10.0.1.17", 64227, "C1:4D:5B:11:B0:5A", 1));
        assertEquals(new HomekitEndpoint("10.0.1.17:64227", "test.local:64227"), notified.getLast());
    }

    @Test
    void testLookupTriesEveryAddressBeforeRepeatingAFailedOne() {
        ServiceInfo service = mockService("10.0.0.18", 51827, "C1:4D:5B:11:B0:5A", 1);
        when(service.getInet4Addresses()).thenReturn(
                new Inet4Address[] { mockInet4("10.0.0.18"), mockInet4("10.0.1.18"), mockInet4("10.0.2.18") });
        when(mdnsClient.list(eq("_hap._tcp.local."), any(Duration.class))).thenReturn(new ServiceInfo[] { service });
        HomekitEndpoint a = new HomekitEndpoint("10.0.0.18:51827", "test.local:51827");
        HomekitEndpoint b = new HomekitEndpoint("10.0.1.18:51827", "test.local:51827");
        HomekitEndpoint c = new HomekitEndpoint("10.0.2.18:51827", "test.local:51827");

        assertEquals(a, participant.lookupEndpoint("C1:4D:5B:11:B0:5A", null));
        assertEquals(b, participant.lookupEndpoint("C1:4D:5B:11:B0:5A", a));
        assertEquals(c, participant.lookupEndpoint("C1:4D:5B:11:B0:5A", b), "the last address must be tried too");
        // all failed once; another round starts with the first
        assertEquals(a, participant.lookupEndpoint("C1:4D:5B:11:B0:5A", c));
        assertEquals(b, participant.lookupEndpoint("C1:4D:5B:11:B0:5A", a));
    }

    @Test
    void testLookupKeepsTheEndpointInUseWhenListedOncePerInterface() {
        List<HomekitEndpoint> notified = new ArrayList<>();
        participant.addEndpointListener("C1:4D:5B:11:B0:5A", notified::add);
        participant.createResult(mockService("10.0.1.14", 51827, "C1:4D:5B:11:B0:5A", 1));

        // the accessory is found on two interfaces, the address in use comes last
        ServiceInfo onFirstInterface = mockService("10.0.0.14", 51827, "C1:4D:5B:11:B0:5A", 1);
        ServiceInfo onSecondInterface = mockService("10.0.1.14", 51827, "C1:4D:5B:11:B0:5A", 1);
        when(mdnsClient.list(eq("_hap._tcp.local."), any(Duration.class)))
                .thenReturn(new ServiceInfo[] { onFirstInterface, onSecondInterface });

        assertEquals(new HomekitEndpoint("10.0.1.14:51827", "test.local:51827"),
                participant.lookupEndpoint("C1:4D:5B:11:B0:5A", null));
        assertEquals(1, notified.size(), "no change, so no reconnect");
    }

    @Test
    void testLookupPrefersAnotherAddressThanTheFailedOne() {
        participant.createResult(mockService("10.0.0.15", 51827, "C1:4D:5B:11:B0:5A", 1));
        HomekitEndpoint failed = new HomekitEndpoint("10.0.0.15:51827", "test.local:51827");
        ServiceInfo service = mockService("10.0.0.15", 51827, "C1:4D:5B:11:B0:5A", 1);
        when(service.getInet4Addresses())
                .thenReturn(new Inet4Address[] { mockInet4("10.0.0.15"), mockInet4("10.0.1.15") });
        when(mdnsClient.list(eq("_hap._tcp.local."), any(Duration.class))).thenReturn(new ServiceInfo[] { service });

        assertEquals(new HomekitEndpoint("10.0.1.15:51827", "test.local:51827"),
                participant.lookupEndpoint("C1:4D:5B:11:B0:5A", failed));
        // with no other address, the failed one is tried again
        when(service.getInet4Addresses()).thenReturn(new Inet4Address[] { mockInet4("10.0.0.15") });
        assertEquals(failed, participant.lookupEndpoint("C1:4D:5B:11:B0:5A", failed));
    }

    @Test
    void testLookupForgetsAnAccessoryThatIsNoLongerFound() {
        participant.createResult(mockService("10.0.0.16", 51827, "C1:4D:5B:11:B0:5A", 1));
        when(mdnsClient.list(eq("_hap._tcp.local."), any(Duration.class))).thenReturn(new ServiceInfo[0]);

        assertNull(participant.lookupEndpoint("C1:4D:5B:11:B0:5A", null));
        assertNull(participant.getEndpoint("C1:4D:5B:11:B0:5A"));
    }
}
