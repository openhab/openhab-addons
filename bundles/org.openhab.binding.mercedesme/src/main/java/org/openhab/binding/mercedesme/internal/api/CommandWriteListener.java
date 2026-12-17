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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * {@link CommandWriteListener} decides whether one queued command message may still be written and learns what became
 * of it. The callbacks can arrive on any thread and must return quickly. {@link #isDiscarded()} can be called any
 * number of times while the message is queued. {@link #beforeWrite()} is called once, right before the write; after
 * {@code true} at most one of the other callbacks follows, after {@code false} none.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public interface CommandWriteListener {

    /** @return false if the message must be dropped without being written */
    boolean beforeWrite();

    /** @return true if the message will never be written; changes nothing, the queue may drop it */
    boolean isDiscarded();

    /** The message was written to the open connection without an error. */
    void onWritten();

    /** The message was dropped because it could not be written. */
    void onNotWritten();
}
