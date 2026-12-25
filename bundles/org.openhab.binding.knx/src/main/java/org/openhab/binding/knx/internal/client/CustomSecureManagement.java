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

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import io.calimero.GroupAddress;
import io.calimero.IndividualAddress;
import io.calimero.SerialNumber;
import io.calimero.link.KNXLinkClosedException;
import io.calimero.mgmt.SecureManagement;
import io.calimero.mgmt.TransportLayer;
import io.calimero.mgmt.TransportLayerImpl;
import io.calimero.secure.KnxSecureException;
import io.calimero.secure.Security;

/**
 * This class is to provide access to protected constructors in the Calimero library.
 * Reason is to provide custom KNX keyring data.
 *
 * @author Holger Friedrich - initial contribution
 *
 */
@NonNullByDefault
public class CustomSecureManagement extends SecureManagement {
    // Receivers drop a secured telegram unless its sequence number is above the last one they accepted from this
    // sender, so it has to keep growing across restarts. KNX Falcon and xknx count milliseconds since this date.
    private static final Instant SEQUENCE_NUMBER_EPOCH = Instant.parse("2018-01-05T00:00:00Z");

    private final @Nullable IndividualAddress tunnelAddress;
    private final InstantSource clock;
    // Calimero has no getter for the number it uses next
    private long nextSequenceNumber;

    /**
     * @param tunnelAddress the address the KNX interface gave this connection, null if it gave none
     * @param clock the time outgoing secure telegrams are numbered from
     */
    public CustomSecureManagement(final TransportLayer transportLayer, final Security security,
            final @Nullable IndividualAddress tunnelAddress, final InstantSource clock) throws KNXLinkClosedException {
        this(transportLayer, security, tunnelAddress, clock, initialSequenceNumber(clock.instant()));
    }

    private CustomSecureManagement(final TransportLayer transportLayer, final Security security,
            final @Nullable IndividualAddress tunnelAddress, final InstantSource clock, final long sequenceNumber)
            throws KNXLinkClosedException {
        // super(link, secureManagement) is not yet available in Calimero 2.5.1
        super((TransportLayerImpl) transportLayer, SerialNumber.Zero, sequenceNumber, security.deviceToolKeys());
        this.tunnelAddress = tunnelAddress;
        this.clock = clock;
        nextSequenceNumber = sequenceNumber;

        // instance of Security has been created in ctor of SecureManagement, but only using deviceToolKeys
        // no need to clear, just copy (otherwise SAL would lack the group keys)
        final Security sal = security();
        sal.groupKeys().putAll(security.groupKeys());
        sal.groupSenders().putAll(security.groupSenders());
    }

    public final Security security() {
        return super.security();
    }

    // Calimero reads and advances the sequence number without a lock; two telegrams with the same number would
    // make the receiver drop the second one.
    @Override
    @NonNullByDefault({})
    public synchronized Optional<byte[]> secureGroupObject(final IndividualAddress src, final GroupAddress dst,
            final byte[] apdu) throws InterruptedException {
        if (groupObjectSecurity(dst) == 0) {
            return super.secureGroupObject(src, dst, apdu);
        }
        final IndividualAddress sender = sender(src, dst);
        followClock();
        return super.secureGroupObject(sender, dst, apdu);
    }

    @Override
    protected synchronized void updateSequenceNumber(final boolean toolAccess, final long seqNo) {
        super.updateSequenceNumber(toolAccess, seqNo);
        if (!toolAccess) {
            nextSequenceNumber = seqNo;
        }
    }

    // The sender is part of what the receiver checks. A KNX interface puts its own address on a telegram that
    // carries 0.0.0, so on a tunnel that address has to be used here as well.
    private IndividualAddress sender(final IndividualAddress configured, final GroupAddress dst) {
        if (configured.getRawAddress() != 0) {
            return configured;
        }
        final IndividualAddress assigned = tunnelAddress;
        if (assigned == null || assigned.getRawAddress() == 0) {
            throw new KnxSecureException("no individual address to send to the secure group address " + dst
                    + " with: in router mode set localSourceAddr, a serial bridge cannot send to these addresses");
        }
        return assigned;
    }

    // A clock that was behind when the connection was made, or a second sender with the same address, would
    // otherwise keep the numbers below what the receivers last accepted until the next reconnect.
    private void followClock() {
        final long now = Duration.between(SEQUENCE_NUMBER_EPOCH, clock.instant()).toMillis();
        if (now > nextSequenceNumber) {
            updateSequenceNumber(false, now);
        } else if (nextSequenceNumber <= 1) {
            // with 1 Calimero first asks a device for its number, and fails without the key of that device
            throw new KnxSecureException("system time is before 2018, secure telegrams cannot be numbered");
        }
    }

    /**
     * Calimero treats 0 as tool access, so a clock before the epoch gives 1.
     */
    static long initialSequenceNumber(final Instant now) {
        return Math.max(1, Duration.between(SEQUENCE_NUMBER_EPOCH, now).toMillis());
    }
}
