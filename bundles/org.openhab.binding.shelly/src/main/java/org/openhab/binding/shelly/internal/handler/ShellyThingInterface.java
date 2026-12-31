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
package org.openhab.binding.shelly.internal.handler;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.shelly.internal.api.ShellyApiException;
import org.openhab.binding.shelly.internal.api.ShellyApiInterface;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsStatus;
import org.openhab.binding.shelly.internal.config.ShellyApiConfiguration;
import org.openhab.binding.shelly.internal.config.ShellyThingConfiguration;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.State;
import org.openhab.core.types.StateOption;

/**
 * The {@link ShellyThingInterface} implements the interface for Shelly Manager to access the thing handler
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public interface ShellyThingInterface {

    ShellyDeviceProfile getProfile(boolean forceRefresh) throws ShellyApiException;

    @Nullable
    List<StateOption> getStateOptions(ChannelTypeUID uid);

    /**
     * Replace the state options (value to label) offered by a channel and tell the framework about the change.
     */
    void updateStateOptions(String group, String channel, Map<String, String> options);

    double getChannelDouble(String group, String channel);

    boolean updateChannel(String group, String channel, State value);

    boolean updateChannel(String channelId, State value, boolean force);

    void setThingOnline();

    void setThingOfflineAndDisconnect(ThingStatusDetail detail, String messageKey, Object... arguments);

    void setThingStatus(ThingStatusDetail detail, String messageKey, Object... arguments);

    boolean isStopping();

    String getThingType();

    ThingStatus getThingStatus();

    ThingStatusDetail getThingStatusDetail();

    boolean isThingOnline();

    boolean requestUpdates(int requestCount, boolean refreshSettings);

    void onDeviceWakeup();

    void triggerUpdateFromCoap();

    void reinitializeThing();

    void restartWatchdog();

    void publishState(String channelId, State value);

    boolean areChannelsCreated();

    State getChannelValue(String group, String channel);

    /**
     * Publish the next value the device reports for a channel even if it did not change. Until then, the last value
     * stays available, e.g. for a refresh.
     */
    void publishNextUpdate(String group, String channel);

    boolean updateInputs(ShellySettingsStatus status);

    void updateChannelDefinitions(Map<String, Channel> dynChannels);

    boolean updateThingChannels(Map<String, Channel> channelUpdates, Map<String, Channel> newChannels);

    boolean removeChannels(Set<String> channelIds);

    void postEvent(String event, boolean force);

    /**
     * Ways a device reports the same alarm. A battery device may report it as event, as wakeup reason and with its
     * status, in any order.
     */
    enum AlarmSource {
        EVENT,
        WAKEUP,
        STATUS
    }

    /**
     * Post an alarm which the device may report from several sources. Only the first report of each source pair
     * triggers the alarm channel.
     *
     * @param event Alarm message
     * @param source How the device reported the alarm
     */
    void reportAlarm(String event, AlarmSource source);

    /**
     * The device cleared its alarm, so the next report counts as a new alarm.
     */
    void clearAlarm();

    void triggerChannel(String group, String channelID, String event);

    void triggerButton(String group, int idx, String value);

    ShellyDeviceStats getStats();

    void resetStats();

    Thing getThing();

    String getThingName();

    ShellyThingConfiguration getThingConfig();

    ShellyApiConfiguration getApiConfig();

    HttpClient getHttpClient();

    String getProperty(String key);

    void updateProperties(String key, String value);

    void removeProperty(String key);

    boolean updateWakeupReason(@Nullable List<Object> valueArray);

    ShellyApiInterface getApi();

    ShellyDeviceProfile getProfile();

    long getScheduledUpdates();

    void fillDeviceStatus(ShellySettingsStatus status, boolean updated);

    /**
     * Check whether the key identifies this Thing: its UID, Thing name, service name (realm), configured IP address
     * or host, or Bluetooth address.
     */
    boolean isIdentifiedBy(String key);

    void incProtMessages();

    void incProtErrors();

    void startScan();
}
