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
package org.openhab.binding.knx.internal.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.File;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.knx.internal.handler.KNXBridgeBaseThingHandler.CommandExtensionData;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.types.Type;

import io.calimero.DataUnitBuilder;
import io.calimero.GroupAddress;
import io.calimero.IndividualAddress;
import io.calimero.KNXAddress;
import io.calimero.KNXException;
import io.calimero.KNXTimeoutException;
import io.calimero.Priority;
import io.calimero.cemi.CEMILData;
import io.calimero.datapoint.CommandDP;
import io.calimero.datapoint.Datapoint;
import io.calimero.device.ProcessCommunicationResponder;
import io.calimero.link.KNXNetworkLink;
import io.calimero.link.medium.KNXMediumSettings;
import io.calimero.mgmt.TransportLayerImpl;
import io.calimero.process.ProcessCommunicator;
import io.calimero.secure.Keyring;
import io.calimero.secure.KnxSecureException;
import io.calimero.secure.SecureApplicationLayer;
import io.calimero.secure.Security;

/**
 * Checks that telegrams to secure group addresses go out the way a KNX Data Secure receiver accepts them.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
class DataSecureTest {
    private static final GroupAddress SECURE_GROUP = new GroupAddress(8, 0, 0);
    private static final GroupAddress PLAIN_GROUP = new GroupAddress(1, 0, 0);
    private static final IndividualAddress OPENHAB = new IndividualAddress(1, 2, 3);
    private static final IndividualAddress RECEIVER = new IndividualAddress(1, 1, 42);
    private static final IndividualAddress TUNNEL = new IndividualAddress(1, 1, 250);
    private static final IndividualAddress NO_ADDRESS = new IndividualAddress(0, 0, 0);

    private static final int GROUP_READ = 0x00;
    private static final int GROUP_RESPONSE = 0x40;
    private static final int GROUP_WRITE = 0x80;
    private static final int TOOL_ACCESS = 0x80;

    @Test
    void groupWriteIsEncryptedWithTheGroupKey() throws Exception {
        CapturingLink link = new CapturingLink(OPENHAB);
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, newSal(link),
                new ReentrantLock());

        communicator.write(SECURE_GROUP, true);

        byte[] secured = link.lastApdu();
        assertEquals(SecureApplicationLayer.SecureService, DataUnitBuilder.getAPDUService(secured));
        assertEquals(0, secured[2] & TOOL_ACCESS);
        byte[] plain = decrypt(secured);
        assertEquals(GROUP_WRITE, DataUnitBuilder.getAPDUService(plain));
        assertEquals(1, plain[1] & 0x3f);
    }

    @Test
    void groupReadIsEncryptedWithTheGroupKey() throws Exception {
        CapturingLink link = new CapturingLink(OPENHAB);
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, newSal(link),
                new ReentrantLock());
        communicator.responseTimeout(Duration.ofMillis(50));

        assertThrows(KNXTimeoutException.class, () -> communicator.readBool(SECURE_GROUP));

        assertEquals(GROUP_READ, DataUnitBuilder.getAPDUService(decrypt(link.lastApdu())));
    }

    @Test
    void readResponseIsEncryptedWithTheGroupKey() throws Exception {
        CapturingLink link = new CapturingLink(OPENHAB);
        try (ProcessCommunicationResponder responder = AbstractKNXClient.newResponseCommunicator(link, newSal(link),
                new ReentrantLock())) {
            responder.write(new CommandDP(SECURE_GROUP, "test", 0, "1.001"), "on");
        }

        assertEquals(GROUP_RESPONSE, DataUnitBuilder.getAPDUService(decrypt(link.lastApdu())));
    }

    @Test
    @Timeout(30)
    void clientSendsCommandsResponsesAndReadsSecured() throws Exception {
        SecureClient client = new SecureClient(OPENHAB);

        client.writeToKNX(SWITCH_ON);
        assertEquals(GROUP_WRITE, DataUnitBuilder.getAPDUService(decrypt(client.link.lastApdu())));

        client.respondToKNX(SWITCH_ON);
        assertEquals(GROUP_RESPONSE, DataUnitBuilder.getAPDUService(decrypt(client.link.lastApdu())));

        client.readDatapoint(new CommandDP(SECURE_GROUP, "test", 0, "1.001"));
        client.readJob.run();
        assertEquals(GROUP_READ, DataUnitBuilder.getAPDUService(decrypt(client.link.lastApdu())));
    }

    @Test
    @Timeout(30)
    void clientReportsSecureTelegramItCannotSend() {
        SecureClient client = new SecureClient(NO_ADDRESS);

        KNXException e = assertThrows(KNXException.class, () -> client.writeToKNX(SWITCH_ON));
        assertInstanceOf(KnxSecureException.class, e.getCause());
        assertTrue(client.link.allApdus().isEmpty());
    }

    @Test
    void groupWriteWithoutKeyStaysPlain() throws Exception {
        CapturingLink link = new CapturingLink(OPENHAB);
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, newSal(link),
                new ReentrantLock());

        communicator.write(PLAIN_GROUP, true);

        assertEquals(GROUP_WRITE, DataUnitBuilder.getAPDUService(link.lastApdu()));
    }

    @Test
    void tunnelAddressIsTheSenderWhenNoSourceAddressIsSet() throws Exception {
        CapturingLink link = new CapturingLink(NO_ADDRESS);
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, newSal(link, TUNNEL),
                new ReentrantLock());

        communicator.write(SECURE_GROUP, true);

        assertEquals(GROUP_WRITE, DataUnitBuilder.getAPDUService(decrypt(link.lastApdu(), TUNNEL)));
    }

    @Test
    void sourceAddressThatIsSetIsTheSenderOnATunnel() throws Exception {
        CapturingLink link = new CapturingLink(OPENHAB);
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, newSal(link, TUNNEL),
                new ReentrantLock());

        communicator.write(SECURE_GROUP, true);

        assertEquals(GROUP_WRITE, DataUnitBuilder.getAPDUService(decrypt(link.lastApdu(), OPENHAB)));
    }

    @Test
    void secureTelegramWithoutSenderAddressIsNotSent() throws Exception {
        CapturingLink link = new CapturingLink(NO_ADDRESS);
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, newSal(link),
                new ReentrantLock());

        assertThrows(KnxSecureException.class, () -> communicator.write(SECURE_GROUP, true));
        assertTrue(link.allApdus().isEmpty());

        communicator.write(PLAIN_GROUP, true);
        assertEquals(GROUP_WRITE, DataUnitBuilder.getAPDUService(link.lastApdu()));
    }

    @Test
    void connectResponseWithoutTunnelAddressGivesNoTunnelAddress() {
        KNXMediumSettings settings = mock(KNXMediumSettings.class);
        KNXNetworkLink link = mock(KNXNetworkLink.class);
        when(link.getKNXMedium()).thenReturn(settings);

        when(settings.assignedAddress()).thenReturn(Optional.of(TUNNEL));
        assertEquals(TUNNEL, AbstractKNXClient.tunnelAddress(link));

        // what Calimero's tunnel link does then
        when(settings.assignedAddress()).thenThrow(new NullPointerException());
        assertNull(AbstractKNXClient.tunnelAddress(link));
    }

    @Test
    void sequenceNumberFollowsTheClock() throws Exception {
        CapturingLink link = new CapturingLink(OPENHAB);
        long before = CustomSecureManagement.initialSequenceNumber(Instant.now());
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, newSal(link),
                new ReentrantLock());

        communicator.write(SECURE_GROUP, true);
        long after = CustomSecureManagement.initialSequenceNumber(Instant.now());

        long sequenceNumber = sequenceNumber(link.lastApdu());
        assertTrue(sequenceNumber >= before && sequenceNumber <= after,
                sequenceNumber + " not in [" + before + ", " + after + "]");
    }

    @Test
    void sequenceNumberCatchesUpWithAClockThatWasBehind() throws Exception {
        TestClock clock = new TestClock(Instant.parse("2026-01-01T00:00:00Z"));
        CapturingLink link = new CapturingLink(OPENHAB);
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, newSal(link, null, clock),
                new ReentrantLock());

        communicator.write(SECURE_GROUP, true);
        long first = sequenceNumber(link.lastApdu());
        assertEquals(CustomSecureManagement.initialSequenceNumber(clock.instant()), first);

        clock.now = clock.now.plus(Duration.ofHours(1));
        communicator.write(SECURE_GROUP, true);
        long afterStepForward = sequenceNumber(link.lastApdu());
        assertEquals(first + Duration.ofHours(1).toMillis(), afterStepForward);

        clock.now = clock.now.minus(Duration.ofHours(3));
        communicator.write(SECURE_GROUP, true);
        assertEquals(afterStepForward + 1, sequenceNumber(link.lastApdu()));
    }

    @Test
    void systemTimeBefore2018IsRefusedUntilItIsCorrected() throws Exception {
        TestClock clock = new TestClock(Instant.parse("2000-01-01T00:00:00Z"));
        CapturingLink link = new CapturingLink(OPENHAB);
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, newSal(link, null, clock),
                new ReentrantLock());

        assertThrows(KnxSecureException.class, () -> communicator.write(SECURE_GROUP, true));
        assertTrue(link.allApdus().isEmpty());

        clock.now = Instant.parse("2026-01-01T00:00:00Z");
        communicator.write(SECURE_GROUP, true);
        assertEquals(CustomSecureManagement.initialSequenceNumber(clock.now), sequenceNumber(link.lastApdu()));
    }

    @Test
    void sequenceNumberKeepsGrowingOverAReconnectWhenTheClockWasSetBack() throws Exception {
        TestClock clock = new TestClock(Instant.parse("2026-01-01T00:00:00Z"));
        AtomicLong leastSequenceNumber = new AtomicLong();
        CapturingLink link = new CapturingLink(OPENHAB);
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link,
                newSal(link, null, clock, leastSequenceNumber), new ReentrantLock());
        communicator.write(SECURE_GROUP, true);
        long beforeReconnect = sequenceNumber(link.lastApdu());

        clock.now = clock.now.minus(Duration.ofMinutes(20));
        CapturingLink newLink = new CapturingLink(OPENHAB);
        ProcessCommunicator reconnected = AbstractKNXClient.newProcessCommunicator(newLink,
                newSal(newLink, null, clock, leastSequenceNumber), new ReentrantLock());
        reconnected.write(SECURE_GROUP, true);

        assertEquals(beforeReconnect + 1, sequenceNumber(newLink.lastApdu()));
    }

    @Test
    void lowerNumberOfASecondSenderWithTheSameAddressDoesNotBringAUsedNumberBack() throws Exception {
        TestClock clock = new TestClock(Instant.parse("2026-01-01T00:00:00Z"));
        CapturingLink link = new CapturingLink(OPENHAB);
        CustomSecureManagement sal = newSal(link, null, clock);
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, sal, new ReentrantLock());
        communicator.write(SECURE_GROUP, true);
        long sent = sequenceNumber(link.lastApdu());

        TestClock dayBehind = new TestClock(clock.now.minus(Duration.ofDays(1)));
        CapturingLink otherLink = new CapturingLink(OPENHAB);
        ProcessCommunicator secondSender = AbstractKNXClient.newProcessCommunicator(otherLink,
                newSal(otherLink, null, dayBehind), new ReentrantLock());
        secondSender.write(SECURE_GROUP, true);
        CEMILData lower = new CEMILData(CEMILData.MC_LDATA_IND, OPENHAB, SECURE_GROUP, otherLink.lastApdu(),
                Priority.LOW);
        assertNotEquals(0, sal.extract(lower).apdu().length, "telegram of the second sender was dropped");

        communicator.write(SECURE_GROUP, true);
        assertEquals(sent + 1, sequenceNumber(link.lastApdu()));
    }

    @Test
    void concurrentSendsGetDistinctSequenceNumbers() throws Exception {
        CustomSecureManagement sal = newSal(new CapturingLink(OPENHAB));
        byte[] plain = DataUnitBuilder.createLengthOptimizedAPDU(GROUP_WRITE, (byte) 1);
        int threads = 8;
        int telegramsPerThread = 100;
        Set<Long> sequenceNumbers = Collections.synchronizedSet(new HashSet<>());
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    for (int i = 0; i < telegramsPerThread; i++) {
                        sequenceNumbers.add(sequenceNumber(sal.secureGroupObject(OPENHAB, SECURE_GROUP, plain).get()));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        assertEquals(threads * telegramsPerThread, sequenceNumbers.size());
    }

    @Test
    void commandsReadsAndResponsesReachTheLinkInSequenceOrder() throws Exception {
        CapturingLink link = new CapturingLink(OPENHAB, true);
        CustomSecureManagement sal = newSal(link);
        Lock sendLock = new ReentrantLock();
        ProcessCommunicator communicator = AbstractKNXClient.newProcessCommunicator(link, sal, sendLock);
        communicator.responseTimeout(Duration.ofMillis(1));
        ProcessCommunicationResponder responder = AbstractKNXClient.newResponseCommunicator(link, sal, sendLock);
        Datapoint datapoint = new CommandDP(SECURE_GROUP, "test", 0, "1.001");
        int telegramsPerThread = 60;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(6);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 6; t++) {
                int kind = t % 3;
                futures.add(executor.submit(() -> {
                    start.await();
                    for (int i = 0; i < telegramsPerThread; i++) {
                        if (kind == 0) {
                            communicator.write(datapoint, "on");
                        } else if (kind == 1) {
                            assertThrows(KNXTimeoutException.class, () -> communicator.read(datapoint));
                        } else {
                            responder.write(datapoint, "on");
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
            responder.close();
        }

        List<byte[]> apdus = link.allApdus();
        assertEquals(6 * telegramsPerThread, apdus.size());
        long last = 0;
        for (byte[] apdu : apdus) {
            long sequenceNumber = sequenceNumber(apdu);
            assertTrue(sequenceNumber > last, sequenceNumber + " reached the link after " + last);
            last = sequenceNumber;
        }
    }

    @Test
    void initialSequenceNumberCountsMillisecondsSince2018() {
        assertEquals(86_400_000L, CustomSecureManagement.initialSequenceNumber(Instant.parse("2018-01-06T00:00:00Z")));
        assertEquals(1L, CustomSecureManagement.initialSequenceNumber(Instant.parse("2017-01-01T00:00:00Z")));
    }

    private static CustomSecureManagement newSal(CapturingLink link) throws Exception {
        return newSal(link, null);
    }

    private static CustomSecureManagement newSal(CapturingLink link, @Nullable IndividualAddress tunnelAddress)
            throws Exception {
        return newSal(link, tunnelAddress, InstantSource.system());
    }

    private static CustomSecureManagement newSal(CapturingLink link, @Nullable IndividualAddress tunnelAddress,
            InstantSource clock) throws Exception {
        return newSal(link, tunnelAddress, clock, new AtomicLong());
    }

    private static CustomSecureManagement newSal(CapturingLink link, @Nullable IndividualAddress tunnelAddress,
            InstantSource clock, AtomicLong leastSequenceNumber) throws Exception {
        return new CustomSecureManagement(new TransportLayerImpl(link), keyringSecurity(), tunnelAddress, clock,
                leastSequenceNumber);
    }

    private static byte[] decrypt(byte[] securedApdu) throws Exception {
        return decrypt(securedApdu, OPENHAB);
    }

    /** Decrypts like a device that gets the telegram from this sender and has it linked to the group in ETS. */
    private static byte[] decrypt(byte[] securedApdu, IndividualAddress sender) throws Exception {
        Security security = keyringSecurity();
        security.groupSenders(RECEIVER).put(SECURE_GROUP, Set.of(sender));
        try (SecureApplicationLayer receiver = new SecureApplicationLayer(new CapturingLink(RECEIVER), security)) {
            CEMILData received = new CEMILData(CEMILData.MC_LDATA_IND, sender, SECURE_GROUP, securedApdu, Priority.LOW);
            byte[] plain = receiver.extract(received).apdu();
            assertNotEquals(0, plain.length, "receiver dropped the telegram");
            return plain;
        }
    }

    private static long sequenceNumber(byte[] securedApdu) {
        long sequenceNumber = 0;
        for (int i = 3; i < 9; i++) {
            sequenceNumber = (sequenceNumber << 8) | (securedApdu[i] & 0xff);
        }
        return sequenceNumber;
    }

    private static Security keyringSecurity() {
        @SuppressWarnings("null")
        String keyringFile = DataSecureTest.class.getClassLoader()
                .getResource("misc" + File.separator + "openhab6.knxkeys").toString();
        Security security = Security.newSecurity();
        security.useKeyring(Keyring.load(keyringFile), "habopen".toCharArray());
        return security;
    }

    private static final OutboundSpec SWITCH_ON = new OutboundSpec() {
        @Override
        public String getDPT() {
            return "1.001";
        }

        @Override
        public GroupAddress getGroupAddress() {
            return SECURE_GROUP;
        }

        @Override
        public Type getValue() {
            return OnOffType.ON;
        }

        @Override
        public boolean matchesDestination(GroupAddress groupAddress) {
            return SECURE_GROUP.equals(groupAddress);
        }
    };

    /** A connected client with the keyring, on a link that records what it is asked to send. */
    private static class SecureClient extends AbstractKNXClient {
        final CapturingLink link;
        final Runnable readJob;

        SecureClient(IndividualAddress address) {
            this(address, mock(ScheduledExecutorService.class));
        }

        private SecureClient(IndividualAddress address, ScheduledExecutorService scheduler) {
            super(60, new ThingUID("knx:ip:test"), 1, 50, 1, scheduler, new CommandExtensionData(new TreeMap<>()),
                    keyringSecurity(), mock(StatusUpdateCallback.class));
            link = new CapturingLink(address);
            initialize();
            assertTrue(isConnected());
            ArgumentCaptor<Runnable> job = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).scheduleWithFixedDelay(job.capture(), anyLong(), anyLong(), any());
            readJob = job.getValue();
        }

        @Override
        protected KNXNetworkLink establishConnection() {
            return link;
        }
    }

    private static class TestClock implements InstantSource {
        volatile Instant now;

        TestClock(Instant now) {
            this.now = now;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Records outgoing telegrams instead of looping them back. */
    private static class CapturingLink extends DummyKNXNetworkLink {
        private final IndividualAddress address;
        private final List<byte[]> apdus = Collections.synchronizedList(new ArrayList<>());
        private volatile byte[] lastApdu = new byte[0];

        private final boolean slow;

        CapturingLink(IndividualAddress address) {
            this(address, false);
        }

        CapturingLink(IndividualAddress address, boolean slow) {
            this.address = address;
            this.slow = slow;
        }

        @Override
        public KNXMediumSettings getKNXMedium() {
            return KNXMediumSettings.create(KNXMediumSettings.MEDIUM_TP1, address);
        }

        @Override
        public void sendRequestWait(@Nullable KNXAddress dst, @Nullable Priority p, byte @Nullable... nsdu) {
            if (slow) {
                // gives another thread the time to overtake between securing and sending
                try {
                    Thread.sleep(0, ThreadLocalRandom.current().nextInt(200_000));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (nsdu != null) {
                lastApdu = nsdu.clone();
                apdus.add(lastApdu);
            }
        }

        byte[] lastApdu() {
            return lastApdu;
        }

        List<byte[]> allApdus() {
            synchronized (apdus) {
                return new ArrayList<>(apdus);
            }
        }
    }
}
