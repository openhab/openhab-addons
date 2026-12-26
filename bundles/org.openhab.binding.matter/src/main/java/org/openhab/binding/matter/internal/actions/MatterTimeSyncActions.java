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
package org.openhab.binding.matter.internal.actions;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.matter.internal.MatterBindingConstants;
import org.openhab.binding.matter.internal.client.MatterErrorCode;
import org.openhab.binding.matter.internal.client.MatterRequestException;
import org.openhab.binding.matter.internal.controller.MatterControllerClient;
import org.openhab.binding.matter.internal.handler.NodeHandler;
import org.openhab.binding.matter.internal.util.MatterTimeSynchronization;
import org.openhab.binding.matter.internal.util.TranslationService;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.ActionOutputs;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

/**
 * The {@link MatterTimeSyncActions} exposes clock related actions for Matter nodes that implement the Time
 * Synchronization cluster.
 *
 * @author Maciej Pham - Initial contribution
 */
@NonNullByDefault
@ThingActionsScope(name = "matter-time")
public class MatterTimeSyncActions implements ThingActions {
    private static final long ACTION_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(60);

    private final Logger logger = LoggerFactory.getLogger(getClass());
    protected @Nullable NodeHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = handler instanceof NodeHandler nodeHandler ? nodeHandler : null;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @RuleAction(label = MatterBindingConstants.THING_ACTION_LABEL_NODE_SYNCHRONIZE_TIME, description = MatterBindingConstants.THING_ACTION_DESC_NODE_SYNCHRONIZE_TIME)
    public @ActionOutputs({
            @ActionOutput(name = "result", label = MatterBindingConstants.THING_ACTION_LABEL_NODE_SYNCHRONIZE_TIME_RESULT, type = "java.lang.String") }) String synchronizeTime() {
        NodeHandler handler = this.handler;
        TranslationService translationService = handler == null ? null : handler.getTranslationService();
        if (handler != null && translationService != null) {
            MatterControllerClient client = handler.getClient();
            if (client != null) {
                long deadlineNanos = System.nanoTime() + ACTION_TIMEOUT_NANOS;
                try {
                    MatterTimeSynchronization.Capabilities capabilities = MatterTimeSynchronization.capabilities(client,
                            handler.getNodeId(), handler.getTimeSynchronizationCluster(), deadlineNanos);
                    MatterTimeSynchronization.synchronize(client, handler.getNodeId(), handler.getTimeZone(),
                            Clock.systemUTC(), capabilities, deadlineNanos);
                    return translationService.getTranslation(MatterBindingConstants.THING_ACTION_RESULT_SUCCESS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    logger.debug("Failed to synchronize time for node {}", handler.getNodeId(), e);
                    return errorText(e, translationService);
                } catch (ExecutionException | TimeoutException | JsonParseException e) {
                    logger.debug("Failed to synchronize time for node {}", handler.getNodeId(), e);
                    return errorText(e, translationService);
                }
            }
        }
        return noHandlerText(translationService);
    }

    @RuleAction(label = MatterBindingConstants.THING_ACTION_LABEL_NODE_READ_DEVICE_TIME, description = MatterBindingConstants.THING_ACTION_DESC_NODE_READ_DEVICE_TIME)
    public @ActionOutputs({
            @ActionOutput(name = "utcDate", label = MatterBindingConstants.THING_ACTION_LABEL_NODE_READ_DEVICE_TIME_UTC_DATE, type = "java.lang.String"),
            @ActionOutput(name = "localDate", label = MatterBindingConstants.THING_ACTION_LABEL_NODE_READ_DEVICE_TIME_LOCAL_DATE, type = "java.lang.String"),
            @ActionOutput(name = "timeZone", label = MatterBindingConstants.THING_ACTION_LABEL_NODE_READ_DEVICE_TIME_TIME_ZONE, type = "java.lang.String"),
            @ActionOutput(name = "daylightSaving", label = MatterBindingConstants.THING_ACTION_LABEL_NODE_READ_DEVICE_TIME_DAYLIGHT_SAVING, type = "java.lang.String"),
            @ActionOutput(name = "status", label = MatterBindingConstants.THING_ACTION_LABEL_NODE_READ_DEVICE_TIME_STATUS, type = "java.lang.String") }) Map<String, Object> readDeviceTime() {
        NodeHandler handler = this.handler;
        TranslationService translationService = handler == null ? null : handler.getTranslationService();
        if (handler != null && translationService != null) {
            MatterControllerClient client = handler.getClient();
            if (client != null) {
                long deadlineNanos = System.nanoTime() + ACTION_TIMEOUT_NANOS;
                try {
                    MatterTimeSynchronization.Capabilities capabilities = MatterTimeSynchronization.capabilities(client,
                            handler.getNodeId(), handler.getTimeSynchronizationCluster(), deadlineNanos);
                    JsonObject diagnostics = MatterTimeSynchronization.readTimeSynchronizationData(client,
                            handler.getNodeId(), capabilities, deadlineNanos);
                    return MatterTimeSynchronization.readableValues(diagnostics, translationService::getTranslation);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    logger.debug("Failed to read device time for node {}", handler.getNodeId(), e);
                    return errorResult(e, translationService);
                } catch (ExecutionException | TimeoutException | JsonParseException e) {
                    logger.debug("Failed to read device time for node {}", handler.getNodeId(), e);
                    return errorResult(e, translationService);
                }
            }
        }
        return noHandlerResult(translationService);
    }

    // Rules DSL compatibility wrappers; the @RuleAction instance methods remain the only exposed UI actions.
    public static String synchronizeTime(ThingActions actions) {
        return ((MatterTimeSyncActions) actions).synchronizeTime();
    }

    public static Map<String, Object> readDeviceTime(ThingActions actions) {
        return ((MatterTimeSyncActions) actions).readDeviceTime();
    }

    private Map<String, Object> noHandlerResult(@Nullable TranslationService translationService) {
        return errorResult(noHandlerText(translationService));
    }

    private Map<String, Object> errorResult(Exception e, TranslationService translationService) {
        return errorResult(errorText(e, translationService));
    }

    /**
     * A failed read has no device sample, so it reports the failure without any readable date values or diagnostics.
     */
    private Map<String, Object> errorResult(String message) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", message);
        return result;
    }

    private String noHandlerText(@Nullable TranslationService translationService) {
        return translationService == null ? "No Matter node handler"
                : translationService.getTranslation(MatterBindingConstants.THING_ACTION_RESULT_NO_HANDLER);
    }

    private String errorText(Exception e, TranslationService translationService) {
        if (e.getCause() instanceof MatterRequestException requestException) {
            MatterErrorCode errorCode = requestException.getErrorCode();
            if (errorCode != null) {
                return translationService.getTranslation(errorCode.getTranslationKey());
            }
        }
        return Objects.requireNonNull(Optional.ofNullable(e.getLocalizedMessage()).orElse(e.toString()));
    }
}
