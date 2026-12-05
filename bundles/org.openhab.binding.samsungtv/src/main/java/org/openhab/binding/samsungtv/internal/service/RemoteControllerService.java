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
package org.openhab.binding.samsungtv.internal.service;

import static org.openhab.binding.samsungtv.internal.SamsungTvBindingConstants.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.samsungtv.internal.Utils;
import org.openhab.binding.samsungtv.internal.handler.SamsungTvHandler;
import org.openhab.binding.samsungtv.internal.protocol.KeyCode;
import org.openhab.binding.samsungtv.internal.protocol.RemoteController;
import org.openhab.binding.samsungtv.internal.protocol.RemoteControllerException;
import org.openhab.binding.samsungtv.internal.protocol.RemoteControllerLegacy;
import org.openhab.binding.samsungtv.internal.protocol.RemoteControllerWebSocket;
import org.openhab.binding.samsungtv.internal.service.api.SamsungTvService;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.RawType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link RemoteControllerService} is responsible for handling remote
 * controller commands.
 *
 * @author Pauli Anttila - Initial contribution
 * @author Martin van Wingerden - Some changes for manually configured devices
 * @author Arjan Mels - Implemented websocket interface for recent TVs
 * @author Nick Waterton - added power state monitoring for Frame TV's, some refactoring, sendkeys()
 */
@NonNullByDefault
public class RemoteControllerService implements SamsungTvService {

    private final Logger logger = LoggerFactory.getLogger(RemoteControllerService.class);

    public static final String SERVICE_NAME = "RemoteControlReceiver";

    private final List<String> supportedCommandsUpnp = Arrays.asList(KEY_CODE, POWER, CHANNEL);
    private final List<String> supportedCommandsNonUpnp = Arrays.asList(KEY_CODE, VOLUME, MUTE, POWER, CHANNEL,
            BROWSER_URL, STOP_BROWSER, SOURCE_APP);
    private final List<String> supportedCommandsArt = Arrays.asList(ART_MODE, ART_JSON, ART_LABEL, ART_IMAGE,
            ART_BRIGHTNESS, ART_COLOR_TEMPERATURE, ART_ORIENTATION);
    private static final List<String> REFRESH_CHANNELS = Arrays.asList();
    private static final List<String> refreshArt = Arrays.asList(ART_BRIGHTNESS, ART_ORIENTATION);
    private static final List<String> refreshApps = Arrays.asList(SOURCE_APP);
    private static final List<String> art2022 = Arrays.asList(ART_MODE, SET_ART_MODE);
    private static final int ART_STATUS_ATTEMPTS = 3;
    private static final long ART_STATUS_RETRY_MS = 2000;
    private static final int POWER_ON_CHECKS = 10;
    private static final long POWER_ON_CHECK_INTERVAL_MS = 3000;

    private String host;
    private boolean upnp;
    private String previousApp = "None";
    private final int keyTiming = 300;

    private long busyUntil = System.currentTimeMillis();
    private CompletableFuture<@Nullable Void> powerUpdate = CompletableFuture.completedFuture(null);
    // incremented by stop(), so queued power updates from before it are dropped
    private final AtomicInteger powerGeneration = new AtomicInteger();
    private final Object artStatusLock = new Object();
    // incremented by each art mode status refresh and by stop(), so a retry from an earlier refresh is dropped
    private int artStatusGeneration;
    private @Nullable ScheduledFuture<?> artStatusRetry;
    private final Object powerOnCheckLock = new Object();
    // incremented by each power ON that sends KEY_POWER, so the checks of an earlier one stop
    private final AtomicInteger powerOnRequest = new AtomicInteger();
    private @Nullable ScheduledFuture<?> powerOnCheck;

    public boolean artMode = false;
    public boolean justStarted = true;
    /* retry connection count */
    private int retryCount = 0;

    public final SamsungTvHandler handler;

    private final RemoteController remoteController;

    public RemoteControllerService(String host, int port, boolean upnp, SamsungTvHandler handler)
            throws RemoteControllerException {
        logger.debug("{}: Creating a Samsung TV RemoteController service: is UPNP:{}", host, upnp);
        this.upnp = upnp;
        this.host = host;
        this.handler = handler;
        try {
            if (upnp) {
                remoteController = new RemoteControllerLegacy(host, port, "openHAB", "openHAB");
                remoteController.openConnection();
            } else {
                remoteController = new RemoteControllerWebSocket(host, port, "openHAB", "openHAB", this);
            }
        } catch (RemoteControllerException e) {
            throw new RemoteControllerException("Cannot create RemoteControllerService", e);
        }
    }

    @Override
    public String getServiceName() {
        return SERVICE_NAME;
    }

    @Override
    public List<String> getSupportedChannelNames(boolean refresh) {
        // no refresh channels for UPNP remotecontroller
        List<String> supported = new ArrayList<>(refresh ? upnp ? Arrays.asList() : REFRESH_CHANNELS
                : upnp ? supportedCommandsUpnp : supportedCommandsNonUpnp);
        if (getArtModeSupported()) {
            supported.addAll(refresh ? refreshArt : supportedCommandsArt);
        }
        if (getArtMode2022()) {
            supported.addAll(refresh ? Arrays.asList() : art2022);
        }
        if (remoteController.noApps() && getPowerState() && refresh) {
            supported.addAll(refreshApps);
        }
        if (!refresh) {
            logger.trace("{}: getSupportedChannelNames: {}", host, supported);
        }
        return supported;
    }

    @Override
    public boolean checkConnection() {
        return remoteController.isConnected();
    }

    @Override
    public void start() {
        try {
            if (!checkConnection()) {
                remoteController.openConnection();
            }
        } catch (RemoteControllerException e) {
            reportError("Cannot connect to remote control service", e);
        }
        previousApp = "";
    }

    /**
     * Check the websockets when the TV comes online. A TV that restarted does not close them, and they would otherwise
     * only be found dead at the next write or periodic ping.
     */
    public void pingConnections() {
        if (remoteController instanceof RemoteControllerWebSocket webSocket) {
            webSocket.ping();
        }
    }

    /**
     * Requests the art mode status, which also updates the power state. Frame TV's with newer firmware (art API 6000)
     * do not send wakeup when they come out of standby, so the binding would otherwise not know the TV's mode. The
     * request is repeated a few times while power and art mode are still off, as the send can fail, or the power
     * state check can still report standby while the TV wakes. A newer refresh replaces one that is still retrying.
     */
    public void refreshArtModeStatus() {
        requestArtModeStatus(ART_STATUS_ATTEMPTS, cancelArtStatusRetry());
    }

    // not synchronized on the service: it is called from putOnline() with the handler locked, and this service calls
    // the handler
    private void requestArtModeStatus(int attempts, int generation) {
        synchronized (artStatusLock) {
            if (generation != artStatusGeneration) {
                return;
            }
        }
        if (getPowerState() || artMode || !getArtModeSupported()
                || !(remoteController instanceof RemoteControllerWebSocket)) {
            return;
        }
        remoteController.getArtmodeStatus();
        ScheduledExecutorService scheduler = getScheduler();
        if (attempts > 1 && scheduler != null) {
            synchronized (artStatusLock) {
                // a newer refresh or stop() may have replaced this one while the request was sent
                if (generation == artStatusGeneration) {
                    artStatusRetry = scheduler.schedule(() -> requestArtModeStatus(attempts - 1, generation),
                            ART_STATUS_RETRY_MS, TimeUnit.MILLISECONDS);
                }
            }
        }
    }

    @Override
    public void stop() {
        powerGeneration.incrementAndGet();
        cancelArtStatusRetry();
        cancelPowerOnCheck();
        try {
            remoteController.close();
        } catch (RemoteControllerException ignore) {
            // ignore error
        }
    }

    /**
     * @return the generation for a new art mode status refresh, any retry of an earlier one is dropped
     */
    private int cancelArtStatusRetry() {
        synchronized (artStatusLock) {
            ScheduledFuture<?> retry = artStatusRetry;
            if (retry != null) {
                retry.cancel(false);
                artStatusRetry = null;
            }
            return ++artStatusGeneration;
        }
    }

    /**
     * Clears the UPnP cache, or reconnects a websocket if diconnected
     * Here we reconnect the websocket
     */
    @Override
    public void clearCache() {
        retryCount = 0;
        start();
    }

    @Override
    public boolean isUpnp() {
        return upnp;
    }

    @Override
    public boolean handleCommand(String channel, Command command) {
        logger.trace("{}: Received channel: {}, command: {}", host, channel, Utils.truncCmd(command));

        boolean result = false;
        if (!checkConnection() && !SET_ART_MODE.equals(channel)) {
            logger.debug("{}: RemoteController is not connected", host);
            if (retryCount < 4) {
                retryCount += 1;
                logger.debug("{}: Reconnecting RemoteController, retry: {}", host, retryCount);
                start();
                if ((POWER.equals(channel) || ART_MODE.equals(channel)) && OnOffType.ON.equals(command)) {
                    return false;
                }
                return handler.handleCommand(channel, command, 3000);
            } else {
                logger.warn("{}: TV is not responding - not reconnecting", host);
            }
            return false;
        }
        retryCount = 0;

        if (command == RefreshType.REFRESH) {
            switch (channel) {
                case SOURCE_APP:
                    remoteController.updateCurrentApp();
                    break;
                case ART_IMAGE:
                case ART_LABEL:
                    remoteController.getArtmodeStatus("get_current_artwork");
                    break;
                case ART_BRIGHTNESS:
                    remoteController.getArtmodeStatus("get_brightness");
                    break;
                case ART_COLOR_TEMPERATURE:
                    remoteController.getArtmodeStatus("get_color_temperature");
                    break;
                case ART_ORIENTATION:
                    remoteController.getArtmodeStatus("get_current_rotation");
                    break;
            }
            return true;
        }

        switch (channel) {
            case BROWSER_URL:
                if (command instanceof StringType) {
                    remoteController.sendUrl(command.toString());
                    result = true;
                }
                break;

            case STOP_BROWSER:
                if (command instanceof OnOffType) {
                    if (command.equals(OnOffType.ON)) {
                        return handleCommand(SOURCE_APP, new StringType(""));
                    } else {
                        sendKeys(KeyCode.KEY_EXIT, 2000);
                    }
                    result = true;
                }
                break;

            case SOURCE_APP:
                if (command instanceof StringType) {
                    remoteController.sendSourceApp(command.toString());
                    result = true;
                }
                break;

            case POWER:
                if (command instanceof OnOffType) {
                    if (OnOffType.ON.equals(command) && handler.retargetModeOnWake(false)) {
                        // another KEY_POWER would switch the waking TV to the other mode, request TV mode instead
                        logger.debug("{}: TV is waking, requesting TV mode instead of sending KEY_POWER", host);
                        result = true;
                        break;
                    }
                    handler.clearModeOnWake();
                    if (!isUpnp()) {
                        // websocket uses KEY_POWER
                        if (OnOffType.ON.equals(command) != getPowerState()) {
                            // send key only to toggle state
                            sendKeys(KeyCode.KEY_POWER);
                            if (OnOffType.ON.equals(command) && !artMode && getArtModeSupported()) {
                                // waking from standby, see requestModeIfWaking()
                                handler.setModeOnWake(false);
                            } else if (OnOffType.ON.equals(command) && !hasArtMode()) {
                                startPowerOnCheck();
                            }
                            if (getArtMode2022()) {
                                if (!getPowerState() & !artMode) {
                                    // second key press to get out of art mode, once tv online
                                    List<Object> commands = new ArrayList<>();
                                    commands.add(9000);
                                    commands.add(KeyCode.KEY_POWER);
                                    sendKeys(commands);
                                    updateArtMode(OnOffType.OFF.equals(command), 9000);
                                } else {
                                    updateArtMode(OnOffType.OFF.equals(command), 1000);
                                }
                            }
                        }
                    } else {
                        // legacy controller uses KEY_POWERON/OFF
                        if (command.equals(OnOffType.ON)) {
                            sendKeys(KeyCode.KEY_POWERON);
                        } else {
                            sendKeys(KeyCode.KEY_POWEROFF);
                        }
                    }
                    result = true;
                }
                break;

            case SET_ART_MODE:
                // Used to manually set art mode for >=2022 Frame TV's
                logger.trace("{}: Setting Artmode to: {} artmode is: {}", host, command, artMode);
                if (command instanceof OnOffType) {
                    handler.valueReceived(SET_ART_MODE, OnOffType.from(OnOffType.ON.equals(command)));
                    if (OnOffType.ON.equals(command) != artMode || justStarted) {
                        justStarted = false;
                        updateArtMode(OnOffType.ON.equals(command));
                    }
                    result = true;
                }
                break;

            case ART_MODE:
                if (command instanceof OnOffType) {
                    // websocket uses KEY_POWER
                    // send key only to toggle state when power = off
                    if (!getPowerState()) {
                        if (OnOffType.ON.equals(command)) {
                            if (handler.retargetModeOnWake(true)) {
                                // another KEY_POWER would switch the waking TV to the other mode, request art mode
                                logger.debug("{}: TV is waking, requesting art mode instead of sending KEY_POWER",
                                        host);
                            } else if (!artMode) {
                                sendKeys(KeyCode.KEY_POWER);
                                handler.setModeOnWake(true);
                            }
                        } else if (artMode) {
                            handler.clearModeOnWake();
                            if (!handler.ipControlPowerOff()) {
                                // really switch off (long press of power), newer Frame TV's ignore this
                                sendKeys(KeyCode.KEY_POWER, 4000);
                            }
                        }
                    } else if (OnOffType.ON.equals(command)) {
                        // KEY_POWER switches a Frame TV from TV mode to art mode
                        sendKeys(KeyCode.KEY_POWER);
                    } else if (!handler.ipControlPowerOff()) {
                        // switch off from TV mode, a short KEY_POWER would switch to art mode instead
                        sendKeys(KeyCode.KEY_POWER, 4000);
                    }
                    if (getArtMode2022()) {
                        if (OnOffType.ON.equals(command)) {
                            if (!getPowerState()) {
                                // wait for TV to come online
                                updateArtMode(true, 3000);
                            } else {
                                updateArtMode(true, 1000);
                            }
                        } else {
                            this.artMode = false;
                        }
                    }
                    result = true;
                }
                break;

            case ART_JSON:
                if (command instanceof StringType) {
                    String artJson = command.toString();
                    if (!artJson.contains("\"id\"")) {
                        artJson = artJson.replaceFirst("}$", ",}");
                    }
                    remoteController.getArtmodeStatus(artJson);
                    result = true;
                }
                break;

            case ART_IMAGE:
            case ART_LABEL:
                if (command instanceof RawType) {
                    remoteController.getArtmodeStatus("send_image", command.toFullString());
                } else if (command instanceof StringType) {
                    if (command.toString().startsWith("data:image")) {
                        remoteController.getArtmodeStatus("send_image", command.toString());
                    } else if (channel.equals(ART_LABEL)) {
                        remoteController.getArtmodeStatus("select_image", command.toString());
                    }
                    result = true;
                }
                break;

            case ART_BRIGHTNESS:
                if (command instanceof DecimalType decimalCommand) {
                    int value = decimalCommand.intValue();
                    remoteController.getArtmodeStatus("set_brightness", String.valueOf(value / 10));
                    result = true;
                }
                break;

            case ART_COLOR_TEMPERATURE:
                if (command instanceof DecimalType decimalCommand) {
                    int value = Math.max(-5, Math.min(decimalCommand.intValue(), 5));
                    remoteController.getArtmodeStatus("set_color_temperature", String.valueOf(value));
                    result = true;
                }
                break;

            case ART_ORIENTATION:
                if (command instanceof OnOffType) {
                    String key = handler.configuration.getOrientationKey();
                    if (!key.isBlank()) {
                        sendKeys(KeyCode.valueOf(key), 4000);
                        result = true;
                    }
                }
                break;

            case KEY_CODE:
                if (command instanceof StringType) {
                    // split on [, +], but not if encloded in "" or {}
                    String[] cmds = command.toString().strip().split("(?=(?:(?:[^\"]*\"){2})*[^\"]*$)(?![^{]*})[, +]+",
                            0);
                    List<Object> commands = new ArrayList<>();
                    for (String cmd : cmds) {
                        try {
                            logger.trace("{}: Procesing command: {}", host, cmd);
                            if (cmd.startsWith("\"") || cmd.startsWith("{")) {
                                // remove leading and trailing "
                                cmd = cmd.replaceAll("^\"|\"$", "");
                                commands.add(cmd);
                                if (!cmd.startsWith("{")) {
                                    commands.add("");
                                }
                            } else if (cmd.matches("-?\\d{2,5}")) {
                                commands.add(Integer.parseInt(cmd));
                            } else {
                                String ucmd = cmd.toUpperCase();
                                commands.add(KeyCode.valueOf(ucmd.startsWith("KEY_") ? ucmd : "KEY_" + ucmd));
                            }
                        } catch (IllegalArgumentException e) {
                            logger.warn("{}: Remote control: unsupported cmd {} channel {}, {}", host, cmd, channel,
                                    e.getMessage());
                            return false;
                        }
                    }
                    if (!commands.isEmpty()) {
                        sendKeys(commands);
                    }
                    result = true;
                }
                break;

            case MUTE:
                if (command instanceof OnOffType) {
                    sendKeys(KeyCode.KEY_MUTE);
                    result = true;
                }
                break;

            case VOLUME:
                if (command instanceof UpDownType || command instanceof IncreaseDecreaseType) {
                    if (command.equals(UpDownType.UP) || command.equals(IncreaseDecreaseType.INCREASE)) {
                        sendKeys(KeyCode.KEY_VOLUP);
                    } else {
                        sendKeys(KeyCode.KEY_VOLDOWN);
                    }
                    result = true;
                }
                break;

            case CHANNEL:
                if (command instanceof DecimalType decimalCommand) {
                    KeyCode[] codes = String.valueOf(decimalCommand.intValue()).chars()
                            .mapToObj(c -> KeyCode.valueOf("KEY_" + String.valueOf((char) c))).toArray(KeyCode[]::new);
                    List<Object> commands = new ArrayList<>(Arrays.asList(codes));
                    commands.add(KeyCode.KEY_ENTER);
                    sendKeys(commands);
                    result = true;
                }
                break;
            default:
                logger.warn("{}: Remote control: unsupported channel: {}", host, channel);
                return false;
        }
        if (!result) {
            logger.warn("{}: Remote control: wrong command type {} channel {}", host, command, channel);
        }
        return result;
    }

    public synchronized void sendKeys(KeyCode key, int press) {
        sendKeys(Arrays.asList(key), press);
    }

    public synchronized void sendKeys(KeyCode key) {
        sendKeys(Arrays.asList(key), 0);
    }

    public synchronized void sendKeys(List<Object> keys) {
        sendKeys(keys, 0);
    }

    /**
     * Send sequence of key codes to Samsung TV RemoteController instance.
     * 300 ms between each key click. If press is > 0 then send key press/release
     *
     * @param keys List containing key codes/Integer delays to send.
     *            if integer delays are negative, send key press of abs(delay)
     * @param press int value of length of keypress in ms (0 means Click)
     */
    public synchronized void sendKeys(List<Object> keys, int press) {
        int timingInMs = keyTiming;
        int delay = (int) Math.max(0, busyUntil - System.currentTimeMillis());
        @Nullable
        ScheduledExecutorService scheduler = getScheduler();
        if (scheduler == null) {
            logger.warn("{}: Unable to schedule key sequence", host);
            return;
        }
        for (int i = 0; i < keys.size(); i++) {
            Object key = keys.get(i);
            if (key instanceof Integer keyAsInt) {
                if (keyAsInt > 0) {
                    delay += Math.max(0, keyAsInt - (2 * timingInMs));
                } else {
                    press = Math.max(timingInMs, Math.abs(keyAsInt));
                    delay -= timingInMs;
                }
                continue;
            }
            if (press == 0 && key instanceof KeyCode && key.equals(KeyCode.KEY_BT_VOICE)) {
                press = 3000;
                delay -= timingInMs;
            }
            int duration = press;
            scheduler.schedule(() -> {
                if (duration > 0) {
                    remoteController.sendKeyPress((KeyCode) key, duration);
                } else {
                    if (key instanceof String keyAsString) {
                        remoteController.sendKey(keyAsString);
                    } else {
                        remoteController.sendKey((KeyCode) key);
                    }
                }
            }, (i * timingInMs) + delay, TimeUnit.MILLISECONDS);
            delay += press;
            press = 0;
        }
        busyUntil = System.currentTimeMillis() + (keys.size() * timingInMs) + delay;
        logger.trace("{}: Key Sequence Queued", host);
    }

    private void reportError(String message, RemoteControllerException e) {
        reportError(ThingStatusDetail.COMMUNICATION_ERROR, message, e);
    }

    private void reportError(ThingStatusDetail statusDetail, String message, RemoteControllerException e) {
        handler.reportError(statusDetail, message, e);
    }

    public void appsUpdated(List<String> apps) {
        // do nothing
    }

    public void updateCurrentApp() {
        remoteController.updateCurrentApp();
    }

    public synchronized void currentAppUpdated(String app) {
        if (!previousApp.equals(app)) {
            handler.valueReceived(SOURCE_APP, new StringType(app));
            previousApp = app;
        }
    }

    public void updateArtMode(boolean artMode, int ms) {
        @Nullable
        ScheduledExecutorService scheduler = getScheduler();
        if (scheduler == null) {
            logger.warn("{}: Unable to schedule art mode update", host);
        } else {
            scheduler.schedule(() -> {
                updateArtMode(artMode);
            }, ms, TimeUnit.MILLISECONDS);
        }
    }

    public synchronized void updateArtMode(boolean artMode) {
        // manual update of power/art mode for >=2022 frame TV's
        if (this.artMode == artMode) {
            logger.debug("{}: Artmode setting is already: {}", host, artMode);
            return;
        }
        if (artMode) {
            logger.debug("{}: Setting power state OFF, Art Mode ON", host);
            powerUpdated(false, true);
        } else {
            logger.debug("{}: Setting power state ON, Art Mode OFF", host);
            powerUpdated(true, false);
        }
        if (this.artMode) {
            currentAppUpdated("artMode");
        } else {
            currentAppUpdated("");
        }
        handler.valueReceived(SET_ART_MODE, OnOffType.from(this.artMode));
        if (!remoteController.noApps()) {
            updateCurrentApp();
        }
    }

    /**
     * {@link #powerUpdated(boolean, boolean)} for the art channel's reports on the websocket receive thread. Fetching
     * the power state blocks on HTTP, so it runs on the scheduler instead, one update at a time in the order they were
     * reported. Once a report is applied, the commanded mode is requested if the TV woke in the other one.
     */
    public synchronized void powerUpdatedAsync(boolean on, boolean artMode) {
        ScheduledExecutorService scheduler = getScheduler();
        int generation = powerGeneration.get();
        if (scheduler == null) {
            powerUpdated(on, artMode, generation, true);
            return;
        }
        powerUpdate = powerUpdate.thenRunAsync(() -> powerUpdated(on, artMode, generation, true), scheduler)
                .exceptionally(e -> {
                    logger.debug("{}: Power update failed: {}", host, e.getMessage());
                    return null;
                });
    }

    /**
     * Requests the commanded mode if the TV woke from standby in the other one, as a Frame TV wakes in the mode it was
     * switched off from. The TV reports art mode status on wakeup and when the art channel reconnects. This runs in
     * the power update that applies the report, which also ends the wake, so an ON command either changes the mode
     * requested here, or is handled with the applied state.
     *
     * @param artMode the art mode the TV reports
     */
    private void requestModeIfWaking(boolean artMode) {
        if (handler.takeModeOnWake(artMode)) {
            logger.debug("{}: TV woke up in {} mode, requesting {} mode", host, artMode ? "art" : "TV",
                    artMode ? "TV" : "art");
            remoteController.getArtmodeStatus(
                    String.format("{\"request\":\"set_artmode_status\",\"value\":\"%s\"}", artMode ? "off" : "on"));
        }
    }

    public void powerUpdated(boolean on, boolean artMode) {
        powerUpdated(on, artMode, powerGeneration.get(), false);
    }

    private boolean hasArtMode() {
        return artMode || getArtModeSupported() || getArtMode2022();
    }

    /** A TV woken by KEY_POWER over a standby websocket reports no power change, so it is read until on */
    private void startPowerOnCheck() {
        int request = powerOnRequest.incrementAndGet();
        cancelPowerOnCheck();
        schedulePowerOnCheck(powerGeneration.get(), request, POWER_ON_CHECKS);
    }

    private void schedulePowerOnCheck(int generation, int request, int checksLeft) {
        ScheduledExecutorService scheduler = getScheduler();
        if (scheduler == null || checksLeft == 0) {
            return;
        }
        synchronized (powerOnCheckLock) {
            if (!awaitsPowerOn(generation, request)) {
                return;
            }
            powerOnCheck = scheduler.schedule(() -> {
                if (!awaitsPowerOn(generation, request)) {
                    return;
                }
                if (!"on".equals(fetchPowerState())) {
                    schedulePowerOnCheck(generation, request, checksLeft - 1);
                } else if (awaitsPowerOn(generation, request)) {
                    handler.pairIpControl();
                    handler.valueReceived(POWER, OnOffType.ON);
                }
            }, POWER_ON_CHECK_INTERVAL_MS, TimeUnit.MILLISECONDS);
        }
    }

    private void cancelPowerOnCheck() {
        synchronized (powerOnCheckLock) {
            ScheduledFuture<?> check = powerOnCheck;
            if (check != null) {
                check.cancel(false);
                powerOnCheck = null;
            }
        }
    }

    private boolean awaitsPowerOn(int generation, int request) {
        return generation == powerGeneration.get() && request == powerOnRequest.get() && !getPowerState()
                && !hasArtMode();
    }

    private void powerUpdated(boolean on, boolean artMode, int generation, boolean artReport) {
        if (generation != powerGeneration.get()) {
            logger.debug("{}: Service stopped, dropping power update", host);
            return;
        }
        String powerState = fetchPowerState();
        // the service may have been stopped during the fetch
        if (generation != powerGeneration.get()) {
            logger.debug("{}: Service stopped, dropping power update", host);
            return;
        }
        if (artMode && "standby".equals(powerState) && handler.getModelYear() >= 25) {
            // 2025 and later Frame TV's report PowerState standby in art mode, 2022 to 2024 report on
            logger.debug("{}: PowerState standby in art mode, treating as art mode", host);
            powerState = "on";
        }
        if (!getArtMode2022()) {
            setArtModeSupported(true);
        }
        if (!"on".equals(powerState)) {
            on = false;
            artMode = false;
            currentAppUpdated("");
        }
        setPowerState(on);
        this.artMode = artMode;
        if (on && !artMode) {
            // IP Control pairing only works when the TV is on and not in art mode
            handler.pairIpControl();
        }
        // order of state updates is important to prevent extraneous transitions in overall state
        if (on) {
            handler.valueReceived(POWER, OnOffType.from(on));
            handler.valueReceived(ART_MODE, OnOffType.from(artMode));
        } else {
            handler.valueReceived(ART_MODE, OnOffType.from(artMode));
            handler.valueReceived(POWER, OnOffType.from(on));
        }
        if (on || artMode) {
            if (artReport) {
                requestModeIfWaking(artMode);
            } else {
                handler.woke();
            }
        }
    }

    /**
     * Clears the art mode when the TV went to standby, artMode ON then wakes the TV
     */
    public void clearArtMode() {
        artMode = false;
    }

    public boolean getArtMode() {
        return artMode;
    }

    public boolean getArtMode2022() {
        return handler.getArtMode2022();
    }

    public void setArtMode2022(boolean artmode) {
        handler.setArtMode2022(artmode);
    }

    public boolean getArtModeSupported() {
        return handler.getArtModeSupported();
    }

    public void setArtModeSupported(boolean artmode) {
        handler.setArtModeSupported(artmode);
    }

    public boolean getPowerState() {
        return handler.getPowerState();
    }

    public void setPowerState(boolean power) {
        handler.setPowerState(power);
    }

    public String fetchPowerState() {
        return handler.fetchPowerState();
    }

    public boolean isAppInstalled(String appId) {
        return handler.isAppInstalled(appId);
    }

    public boolean launchApp(String appId) {
        return handler.launchApp(appId);
    }

    public void setStandby() {
        handler.setStandby();
    }

    public void putConfig(String key, String value) {
        handler.putConfig(key, value);
    }

    public @Nullable ScheduledExecutorService getScheduler() {
        return handler.getScheduler();
    }

    public @Nullable WebSocketFactory getWebSocketFactory() {
        return handler.getWebSocketFactory();
    }

    public boolean getLegacyCipherSuites() {
        return handler.configuration.getLegacyCipherSuites();
    }
}
