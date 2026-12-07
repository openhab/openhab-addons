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
package org.openhab.binding.nadavr.internal;

import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.thing.ThingTypeUID;

/**
 * Enumerates all supported NAD Audio Video Receiver models.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public enum NadModel {

    // Model, maximum zones, inputs, built-in tuner. Add new models to the README and thing-types.xml as well.
    C_427("C427", 1, 0, true),
    T_765("T765", 4, 10, true),
    T_775("T775", 4, 10, true),
    T_785("T785", 4, 10, true),
    T_187("T187", 4, 10, false),
    T_777("T777", 4, 10, true),
    T_778("T778", 2, 9, false),
    T_787("T787", 4, 10, true);

    private final String id;
    private final int maxZones;
    private final int numberOfInputSources;
    private final boolean hasTuner;

    private NadModel(String id, int maxZones, int numberOfInputSources, boolean hasTuner) {
        this.id = id;
        this.maxZones = maxZones;
        this.numberOfInputSources = numberOfInputSources;
        this.hasTuner = hasTuner;
    }

    /**
     * @return the thing type of the model, its id in lower case, e.g. nadavr:t778
     */
    public ThingTypeUID getThingTypeUID() {
        return new ThingTypeUID(NadAvrBindingConstants.BINDING_ID, id.toLowerCase(Locale.ROOT));
    }

    /**
     * @return the model with a model name such as "T778" or a thing type id such as "t778", or null for a model
     *         without its own thing type
     */
    public static @Nullable NadModel find(String model) {
        for (NadModel nadModel : values()) {
            if (nadModel.id.equalsIgnoreCase(model)) {
                return nadModel;
            }
        }
        return null;
    }

    public String getId() {
        return id;
    }

    public int getMaxZones() {
        return maxZones;
    }

    public int getNumberOfInputSources() {
        return numberOfInputSources;
    }

    public boolean hasTuner() {
        return hasTuner;
    }
}
