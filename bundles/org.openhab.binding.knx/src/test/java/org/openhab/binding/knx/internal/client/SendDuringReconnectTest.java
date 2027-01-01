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

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.openhab.binding.knx.internal.handler.KNXBridgeBaseThingHandler.CommandExtensionData;
import org.openhab.binding.knx.internal.monitor.ConnectionKind;
import org.openhab.binding.knx.internal.monitor.TelegramMonitor;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.types.Type;

import io.calimero.CloseEvent;
import io.calimero.GroupAddress;
import io.calimero.KNXAddress;
import io.calimero.KNXTimeoutException;
import io.calimero.Priority;
import io.calimero.link.KNXLinkClosedException;
import io.calimero.link.KNXNetworkLink;
import io.calimero.link.NetworkLinkListener;
import io.calimero.process.ProcessCommunicatorImpl;
import io.calimero.secure.Security;

/**
 * A command that arrives while the client replaces its connection.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
class SendDuringReconnectTest {

    private static class ClosableLink extends DummyKNXNetworkLink {
        final List<NetworkLinkListener> linkListeners = new CopyOnWriteArrayList<>();
        volatile boolean open = true;
        volatile @Nullable Runnable onCommunicatorDetached;

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void addLinkListener(@Nullable NetworkLinkListener l) {
            super.addLinkListener(l);
            if (l != null) {
                linkListeners.add(l);
            }
        }

        @Override
        public void removeLinkListener(@Nullable NetworkLinkListener l) {
            super.removeLinkListener(l);
            Runnable hook = onCommunicatorDetached;
            // the process communicator removes its listener right after it marked itself detached
            if (hook != null && l != null
                    && l.getClass().getName().startsWith(ProcessCommunicatorImpl.class.getName())) {
                onCommunicatorDetached = null;
                hook.run();
            }
        }

        @Override
        public void sendRequestWait(@Nullable KNXAddress dst, @Nullable Priority p, byte @Nullable... nsdu)
                throws KNXTimeoutException, KNXLinkClosedException {
            if (!open) {
                throw new KNXLinkClosedException("link closed");
            }
            super.sendRequestWait(dst, p, nsdu);
        }

        void lose() {
            open = false;
            CloseEvent event = new CloseEvent(this, CloseEvent.INTERNAL, "communication failure");
            linkListeners.forEach(listener -> listener.linkClosed(event));
        }
    }

    private static class ReconnectingClient extends AbstractKNXClient {
        final List<ClosableLink> links = new ArrayList<>();
        final CountDownLatch releaseEntered = new CountDownLatch(1);
        final CountDownLatch releaseMayContinue = new CountDownLatch(1);
        volatile boolean holdRelease;
        volatile boolean holdAfterRelease;

        ReconnectingClient(ScheduledExecutorService scheduler) {
            super(60, new ThingUID("knx:ip:test"), 2, 50, 3, scheduler, new CommandExtensionData(new TreeMap<>()),
                    new TelegramMonitor(), Security.newSecurity(), () -> null, mock(StatusUpdateCallback.class));
        }

        @Override
        protected void pauseBeforeConnecting() {
        }

        @Override
        protected ConnectionKind connectionKind() {
            return ConnectionKind.TUNNEL;
        }

        @Override
        protected KNXNetworkLink establishConnection() {
            ClosableLink link = new ClosableLink();
            links.add(link);
            return link;
        }

        @Override
        protected void releaseConnection() {
            if (holdRelease) {
                holdRelease = false;
                hold();
            }
            super.releaseConnection();
            if (holdAfterRelease) {
                holdAfterRelease = false;
                hold();
            }
        }

        private void hold() {
            releaseEntered.countDown();
            try {
                releaseMayContinue.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static final OutboundSpec SWITCH_ON = new OutboundSpec() {
        @Override
        public String getDPT() {
            return "1.001";
        }

        @Override
        public GroupAddress getGroupAddress() {
            return new GroupAddress(31, 0, 1);
        }

        @Override
        public Type getValue() {
            return OnOffType.ON;
        }

        @Override
        public boolean matchesDestination(GroupAddress groupAddress) {
            return getGroupAddress().equals(groupAddress);
        }
    };

    @FunctionalInterface
    private interface Send {
        void to(AbstractKNXClient client) throws Exception;
    }

    @Test
    @Timeout(30)
    void commandWaitingForTheReconnectIsSentOnTheNewConnection() throws Exception {
        sentOnTheNewConnection(client -> client.holdRelease = true, client -> client.writeToKNX(SWITCH_ON));
    }

    @Test
    @Timeout(30)
    void commandArrivingAfterTheOldCommunicatorWasClearedIsSentOnTheNewConnection() throws Exception {
        sentOnTheNewConnection(client -> client.holdAfterRelease = true, client -> client.writeToKNX(SWITCH_ON));
    }

    @Test
    @Timeout(30)
    void responseArrivingAfterTheOldCommunicatorWasClearedIsSentOnTheNewConnection() throws Exception {
        sentOnTheNewConnection(client -> client.holdAfterRelease = true, client -> client.respondToKNX(SWITCH_ON));
    }

    private void sentOnTheNewConnection(Consumer<ReconnectingClient> holdTheReconnect, Send send) throws Exception {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).schedule(ArgumentMatchers.<Callable<Boolean>> any(),
                anyLong(), any(TimeUnit.class));
        ReconnectingClient client = new ReconnectingClient(scheduler);
        client.initialize();
        assertTrue(client.isConnected());

        // the link is lost, the client schedules its reconnect and keeps the old communicator until then
        ClosableLink lost = client.links.get(0);
        lost.open = false;
        client.linkClosed(new CloseEvent(lost, CloseEvent.INTERNAL, "communication failure"));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Callable<Boolean>> reconnect = ArgumentCaptor.forClass(Callable.class);
        verify(scheduler).schedule(reconnect.capture(), anyLong(), eq(TimeUnit.SECONDS));

        // the reconnect has started and is held before or after it tears the old connection down
        holdTheReconnect.accept(client);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> reconnecting = executor.submit(reconnect.getValue());
            assertTrue(client.releaseEntered.await(10, TimeUnit.SECONDS));

            // a command arrives now and has to wait for the reconnect
            AtomicReference<@Nullable Thread> commandThread = new AtomicReference<>();
            Future<?> command = executor.submit(() -> {
                commandThread.set(Thread.currentThread());
                send.to(client);
                return null;
            });
            Thread waiting;
            while ((waiting = commandThread.get()) == null || waiting.getState() != Thread.State.BLOCKED) {
                assertFalse(command.isDone(), "the command did not wait for the reconnect");
                Thread.sleep(10);
            }

            client.releaseMayContinue.countDown();
            assertTrue(reconnecting.get());
            command.get();
        } finally {
            executor.shutdownNow();
        }

        assertEquals(2, client.links.size());
        assertTrue(client.links.get(1).getLastFrame().length > 0, "the command was not sent on the new connection");
        client.dispose();
    }

    /** A text value that runs something when it is encoded, which is after the communicator was taken. */
    private static OutboundSpec textThatOnEncoding(Runnable action) {
        Type text = new StringType("a") {
            private boolean done;

            @Override
            public String toString() {
                if (!done) {
                    done = true;
                    action.run();
                }
                return super.toString();
            }
        };
        return new OutboundSpec() {
            @Override
            public String getDPT() {
                return "16.001";
            }

            @Override
            public GroupAddress getGroupAddress() {
                return new GroupAddress(31, 0, 2);
            }

            @Override
            public Type getValue() {
                return text;
            }

            @Override
            public boolean matchesDestination(GroupAddress groupAddress) {
                return getGroupAddress().equals(groupAddress);
            }
        };
    }

    private static ReconnectingClient connectedClient() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).schedule(ArgumentMatchers.<Callable<Boolean>> any(),
                anyLong(), any(TimeUnit.class));
        ReconnectingClient client = new ReconnectingClient(scheduler);
        client.initialize();
        assertTrue(client.isConnected());
        return client;
    }

    @Test
    @Timeout(30)
    void connectionReleasedAfterTheCommunicatorWasTakenIsASendFailure() {
        ReconnectingClient client = connectedClient();

        assertThrows(KNXLinkClosedException.class, () -> client.writeToKNX(textThatOnEncoding(client::dispose)));
        assertEquals(0, client.links.get(0).getLastFrame().length);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @Timeout(30)
    void writeWhileTheTeardownHasOnlyDetachedTheCommunicatorIsASendFailure() {
        ReconnectingClient client = connectedClient();
        ClosableLink link = client.links.get(0);
        CountDownLatch detached = new CountDownLatch(1);
        CountDownLatch teardownMayContinue = new CountDownLatch(1);
        link.onCommunicatorDetached = () -> {
            detached.countDown();
            await(teardownMayContinue);
        };
        Thread writer = Thread.currentThread();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            OutboundSpec text = textThatOnEncoding(() -> {
                executor.submit(client::dispose);
                await(detached);
                assertTrue(link.isOpen());
                // the teardown goes on once the writer waits for it
                executor.submit(() -> {
                    while (writer.getState() != Thread.State.BLOCKED) {
                        Thread.sleep(10);
                    }
                    teardownMayContinue.countDown();
                    return null;
                });
            });

            assertThrows(KNXLinkClosedException.class, () -> client.writeToKNX(text));
        } finally {
            teardownMayContinue.countDown();
            executor.shutdownNow();
        }
        assertEquals(0, link.getLastFrame().length);
    }

    @Test
    @Timeout(30)
    void linkLostAfterTheCommunicatorWasTakenIsASendFailure() {
        ReconnectingClient client = connectedClient();
        ClosableLink link = client.links.get(0);

        assertThrows(KNXLinkClosedException.class, () -> client.writeToKNX(textThatOnEncoding(link::lose)));
        assertEquals(0, link.getLastFrame().length);
        client.dispose();
    }
}
