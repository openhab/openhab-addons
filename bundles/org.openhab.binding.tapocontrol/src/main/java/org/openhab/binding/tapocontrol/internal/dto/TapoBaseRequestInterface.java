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
package org.openhab.binding.tapocontrol.internal.dto;

/**
 * Interface for main requests sent to devices
 *
 * @author Christian Wild - Initial contribution
 * @author Manfred Krämer - added child reference for child trigger logs
 */
public interface TapoBaseRequestInterface {
    public String method();

    public String childId(); // extended because of child logs

    public Object params();

    public long requestTimeMils();
}
