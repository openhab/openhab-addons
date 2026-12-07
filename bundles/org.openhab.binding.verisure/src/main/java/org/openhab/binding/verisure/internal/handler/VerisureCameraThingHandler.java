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
package org.openhab.binding.verisure.internal.handler;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.action.VerisureCameraActions;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.GraphQLResult;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.ImagePayload;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL;
import org.openhab.binding.verisure.internal.api.exception.VerisureApiException;
import org.openhab.binding.verisure.internal.dto.VerisureBatteryStatusDTO;
import org.openhab.binding.verisure.internal.dto.VerisureCamerasDTO;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.binding.verisure.internal.session.VerisureSession.MutationResult;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.RawType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Handler for Verisure Camera things ({@code verisure:camera}).
 * <p>
 * Lazily downloads the latest camera image only when its {@code mediaId} or {@code contentUrl} changes,
 * and supports on-demand image capture via the {@code captureImage} channel or {@link VerisureCameraActions}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureCameraThingHandler extends VerisureThingHandler<VerisureCamerasDTO> {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_CAMERA);

    private static final String DEFAULT_CAPTURE_RESOLUTION = "high";
    private static final int CAPTURE_POLL_INTERVAL_SECONDS = 3;
    private static final int CAPTURE_MAX_POLLS = 20;
    private static final Set<String> TERMINAL_SUCCESS_STATUSES = Set.of("SUCCESS", "SUCCEEDED", "COMPLETED", "DONE",
            "READY", "AVAILABLE");
    private static final Set<String> TERMINAL_FAILURE_STATUSES = Set.of("FAILED", "ERROR", "TIMEOUT", "REJECTED",
            "CANCELLED", "CANCELED");

    private final Object cameraLock = new Object();
    private boolean disposed;
    private @Nullable String lastDownloadedKey;
    private @Nullable Future<?> imageDownloadJob;
    private @Nullable ScheduledFuture<?> capturePollJob;
    private int downloadGeneration;
    private int captureGeneration;

    public VerisureCameraThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        synchronized (cameraLock) {
            disposed = false;
        }
        super.initialize();
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(VerisureCameraActions.class);
    }

    @Override
    public void dispose() {
        synchronized (cameraLock) {
            disposed = true;
            downloadGeneration++;
            captureGeneration++;
            Future<?> dlJob = imageDownloadJob;
            if (dlJob != null) {
                dlJob.cancel(true);
                imageDownloadJob = null;
            }
            ScheduledFuture<?> pollJob = capturePollJob;
            if (pollJob != null) {
                pollJob.cancel(true);
                capturePollJob = null;
            }
            lastDownloadedKey = null;
        }
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("handleCommand, channel: {}, command: {}", channelUID, command);
        if (command instanceof RefreshType) {
            if (CHANNEL_IMAGE.equals(channelUID.getId())) {
                synchronized (cameraLock) {
                    lastDownloadedKey = null;
                }
            }
            super.handleCommand(channelUID, command);
        } else if (CHANNEL_CAPTURE_IMAGE.equals(channelUID.getId())) {
            if (command == OnOffType.ON) {
                scheduler.execute(this::captureImage);
            }
        } else {
            logger.warn("Unknown command! {}", command);
        }
    }

    /**
     * Requests a new snapshot from this camera and polls until the image is ready, then triggers a bridge refresh.
     */
    public MutationResult captureImage() {
        VerisureSession session = getSession();
        if (session == null) {
            updateState(CHANNEL_CAPTURE_IMAGE, OnOffType.OFF);
            return new MutationResult(false, "Bridge session is not initialized");
        }
        VerisureCamerasDTO camera = session.getVerisureThing(config.getDeviceId(), getVerisureThingClass());
        if (camera == null) {
            updateState(CHANNEL_CAPTURE_IMAGE, OnOffType.OFF);
            return new MutationResult(false, "Camera state not yet loaded from Verisure");
        }
        if (!camera.canCaptureImage()) {
            logger.debug("Image capture is not currently allowed for camera {}", thing.getUID());
            updateState(CHANNEL_CAPTURE_IMAGE, OnOffType.OFF);
            return new MutationResult(false, "Image capture is not allowed in current camera or alarm state");
        }

        BigDecimal installationId = camera.getSiteId();
        String deviceLabel = resolveDeviceLabel(camera);
        logger.debug("Requesting image capture for camera {} (installation={}, deviceLabel={})", thing.getUID(),
                installationId, deviceLabel);
        updateState(CHANNEL_CAPTURE_IMAGE, OnOffType.ON);

        try {
            GraphQLResult result = session.executeOperation(VerisureGraphQL
                    .cameraCaptureRequest(installationId.toString(), deviceLabel, DEFAULT_CAPTURE_RESOLUTION));
            if (result.hasError()) {
                String code = result.errorCode();
                String msg = result.errorMessage();
                String reason = (msg != null ? msg : "Image capture request failed")
                        + (code != null ? " (" + code + ")" : "");
                logger.warn("Camera capture request failed for {}: {}", thing.getUID(), reason);
                updateState(CHANNEL_CAPTURE_IMAGE, OnOffType.OFF);
                return new MutationResult(false, reason);
            }
            Long requestId = extractRequestId(result.data());
            if (requestId == null) {
                logger.debug("Camera capture request succeeded without requestId; scheduling immediate refresh");
                updateState(CHANNEL_CAPTURE_IMAGE, OnOffType.OFF);
                scheduleImmediateRefresh(CAPTURE_POLL_INTERVAL_SECONDS);
                return new MutationResult(true, "Capture requested");
            }
            logger.debug("Camera capture requested for {} (requestId={}); polling capture status", thing.getUID(),
                    requestId);
            startCaptureStatusPolling(installationId, deviceLabel, requestId);
            return new MutationResult(true, "Capture requested (requestId=" + requestId + ")");
        } catch (VerisureApiException e) {
            String msg = e.getMessage();
            String reason = msg != null ? msg : "Communication error";
            logger.warn("Camera capture request failed for {}: {}", thing.getUID(), reason);
            updateState(CHANNEL_CAPTURE_IMAGE, OnOffType.OFF);
            return new MutationResult(false, reason);
        }
    }

    @Override
    public Class<VerisureCamerasDTO> getVerisureThingClass() {
        return VerisureCamerasDTO.class;
    }

    @Override
    public void update(VerisureCamerasDTO thing) {
        updateCameraState(thing);
        updateStatus(ThingStatus.ONLINE);
    }

    private void updateCameraState(VerisureCamerasDTO camera) {
        String location = camera.getLocation();
        updateState(CHANNEL_LOCATION, location != null ? new StringType(location) : UnDefType.UNDEF);
        updateState(CHANNEL_IMAGE_CAPTURE_ALLOWED, OnOffType.from(camera.canCaptureImage()));
        updateTimeStamp(camera.getCaptureTime(), CHANNEL_TIMESTAMP);
        updateInstallationChannels(camera);

        String batteryStatus = camera.getBatteryStatus();
        updateState(CHANNEL_BATTERY_STATUS,
                batteryStatus != null ? OnOffType.from(VerisureBatteryStatusDTO.isLowBattery(batteryStatus))
                        : UnDefType.UNDEF);
        Integer batteryLevel = camera.getBatteryLevel();
        updateState(CHANNEL_BATTERY_LEVEL, batteryLevel != null ? new DecimalType(batteryLevel) : UnDefType.UNDEF);

        Map<String, String> extraProps = new HashMap<>();
        Integer width = camera.getImageWidth();
        Integer height = camera.getImageHeight();
        if (width != null && height != null) {
            extraProps.put("imageResolution", width + "x" + height);
        }
        updateCommonProperties(camera, extraProps);

        maybeDownloadImage(camera);
    }

    private void maybeDownloadImage(VerisureCamerasDTO camera) {
        if (!isLinked(CHANNEL_IMAGE)) {
            logger.debug("Skipping image download for camera {} because image channel is not linked", thing.getUID());
            return;
        }
        String contentUrl = camera.getContentUrl();
        if (contentUrl == null || contentUrl.isBlank()) {
            return;
        }
        String mediaId = camera.getMediaId();
        String key = (mediaId != null && !mediaId.isBlank()) ? mediaId : contentUrl;

        final boolean isNewImage;
        synchronized (cameraLock) {
            if (disposed || key.equals(lastDownloadedKey)) {
                return;
            }
            isNewImage = lastDownloadedKey != null;
            lastDownloadedKey = key;
            downloadGeneration++;
            final int currentGen = downloadGeneration;
            Future<?> existing = imageDownloadJob;
            if (existing != null && !existing.isDone()) {
                existing.cancel(true);
            }
            imageDownloadJob = scheduler.submit(
                    () -> downloadAndPublishImage(currentGen, key, contentUrl, camera.getContentType(), isNewImage));
        }
    }

    private void downloadAndPublishImage(int expectedGen, String key, String contentUrl,
            @Nullable String expectedContentType, boolean triggerNewImageEvent) {
        VerisureSession session = getSession();
        if (session == null) {
            resetKeyIfMatches(expectedGen, key);
            return;
        }
        logger.debug("Downloading image for camera {} (key={})", thing.getUID(), key);
        ImagePayload payload = session.downloadImage(contentUrl);
        synchronized (cameraLock) {
            if (disposed || expectedGen != downloadGeneration) {
                return;
            }
        }
        if (payload == null) {
            logger.debug("Failed to download image for camera {} (key={}); will retry on next update", thing.getUID(),
                    key);
            resetKeyIfMatches(expectedGen, key);
            return;
        }
        String mimeType = (expectedContentType != null && expectedContentType.startsWith("image/"))
                ? expectedContentType
                : payload.contentType();
        updateState(CHANNEL_IMAGE, new RawType(payload.data(), mimeType));
        logger.debug("Updated camera {} image channel ({} bytes, {})", thing.getUID(), payload.data().length, mimeType);
        if (triggerNewImageEvent) {
            updateTriggerChannel("NEW_IMAGE");
        }
    }

    private void resetKeyIfMatches(int expectedGen, String key) {
        synchronized (cameraLock) {
            if (!disposed && expectedGen == downloadGeneration && key.equals(lastDownloadedKey)) {
                lastDownloadedKey = null;
            }
        }
    }

    private void startCaptureStatusPolling(BigDecimal installationId, String deviceLabel, long requestId) {
        synchronized (cameraLock) {
            if (disposed) {
                return;
            }
            captureGeneration++;
            int currentGen = captureGeneration;
            ScheduledFuture<?> existing = capturePollJob;
            if (existing != null) {
                existing.cancel(true);
            }
            capturePollJob = scheduler.schedule(
                    () -> pollCaptureStatus(currentGen, installationId, deviceLabel, requestId, 1),
                    CAPTURE_POLL_INTERVAL_SECONDS, TimeUnit.SECONDS);
        }
    }

    private void pollCaptureStatus(int expectedGen, BigDecimal installationId, String deviceLabel, long requestId,
            int attempt) {
        synchronized (cameraLock) {
            if (disposed || expectedGen != captureGeneration) {
                return;
            }
        }
        VerisureSession session = getSession();
        if (session == null) {
            finishCapture(expectedGen, false);
            return;
        }
        JsonObject data = session.executeQueryData(
                VerisureGraphQL.cameraCaptureStatus(installationId.toString(), deviceLabel, requestId));
        String status = extractMediaRequestStatus(data);
        logger.debug("Camera {} capture status poll #{}/{} (requestId={}): {}", thing.getUID(), attempt,
                CAPTURE_MAX_POLLS, requestId, status);

        if (status != null) {
            String upper = status.toUpperCase(Locale.ROOT);
            if (TERMINAL_SUCCESS_STATUSES.contains(upper)) {
                finishCapture(expectedGen, true);
                return;
            }
            if (TERMINAL_FAILURE_STATUSES.contains(upper)) {
                logger.warn("Camera {} image capture failed with status {}", thing.getUID(), status);
                finishCapture(expectedGen, false);
                return;
            }
        }

        if (attempt >= CAPTURE_MAX_POLLS) {
            logger.debug("Camera {} capture status polling timed out after {} attempts; refreshing anyway",
                    thing.getUID(), attempt);
            finishCapture(expectedGen, true);
            return;
        }

        synchronized (cameraLock) {
            if (disposed || expectedGen != captureGeneration) {
                return;
            }
            capturePollJob = scheduler.schedule(
                    () -> pollCaptureStatus(expectedGen, installationId, deviceLabel, requestId, attempt + 1),
                    CAPTURE_POLL_INTERVAL_SECONDS, TimeUnit.SECONDS);
        }
    }

    private void finishCapture(int expectedGen, boolean refresh) {
        synchronized (cameraLock) {
            if (disposed || expectedGen != captureGeneration) {
                return;
            }
            capturePollJob = null;
        }
        updateState(CHANNEL_CAPTURE_IMAGE, OnOffType.OFF);
        if (refresh) {
            scheduleImmediateRefresh(0);
        }
    }

    private String resolveDeviceLabel(VerisureCamerasDTO camera) {
        String raw = camera.getRawDeviceLabel();
        if (raw != null && !raw.isBlank()) {
            return raw;
        }
        return config.getDeviceId();
    }

    private static @Nullable Long extractRequestId(@Nullable JsonObject data) {
        if (data != null && data.get("ContentProviderCaptureImageRequest") instanceof JsonObject reqObj) {
            JsonElement idElem = reqObj.get("requestId");
            if (idElem != null && idElem.isJsonPrimitive()) {
                try {
                    return idElem.getAsLong();
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private static @Nullable String extractMediaRequestStatus(@Nullable JsonObject data) {
        if (data != null && data.get("installation") instanceof JsonObject inst
                && inst.get("cameraContentProvider") instanceof JsonObject ccp
                && ccp.get("captureImageRequestStatus") instanceof JsonObject statusObj) {
            JsonElement elem = statusObj.get("mediaRequestStatus");
            if (elem != null && elem.isJsonPrimitive()) {
                return elem.getAsString();
            }
        }
        return null;
    }

    @Override
    public void updateTriggerChannel(String event) {
        logger.debug("VerisureCameraThingHandler trigger event {}", event);
        triggerChannel(CHANNEL_CAMERA_TRIGGER_CHANNEL, event);
    }
}
