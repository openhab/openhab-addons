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
package org.openhab.binding.matter.internal.client.dto.ws;

import com.google.gson.JsonElement;

/**
 * Response
 *
 * @author Dan Cunningham - Initial contribution
 */
public class Response {
    public ResponseType type;
    public String id;
    public JsonElement result;
    public String error;
    public String errorId;
    /** Cluster specific status code of a failed command, null if the device did not send one */
    public Integer clusterCode;
}
