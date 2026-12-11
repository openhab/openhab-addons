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
 * {@link CommandWriteListener} reports what became of one queued command message: written to the connection or
 * dropped. The callbacks can arrive on any thread and must return quickly. At most one of them is called per message,
 * none while the message stays in the queue.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public interface CommandWriteListener {

    /** The message was written to the open connection without an error. */
    void onWritten();

    /** The message was dropped because it could not be written. */
    void onNotWritten();
}
