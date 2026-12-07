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
package org.openhab.binding.verisure.internal.dto;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.THING_TYPE_CAMERA;

import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The camera devices of the Verisure System.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureCamerasDTO extends VerisureBaseThingDTO {

    private boolean visibleOnCard;
    private boolean initiallyConfigured;
    private boolean imageCaptureAllowed;
    private boolean imageCaptureAllowedByArmstate;
    private @Nullable String mediaId;
    private @Nullable String contentUrl;
    private @Nullable String thumbnailUrl;
    private @Nullable String contentType;
    private @Nullable String captureTime;
    private @Nullable Integer imageWidth;
    private @Nullable Integer imageHeight;

    @Override
    public ThingTypeUID getThingTypeUID() {
        return THING_TYPE_CAMERA;
    }

    public boolean isVisibleOnCard() {
        return visibleOnCard;
    }

    public void setVisibleOnCard(boolean visibleOnCard) {
        this.visibleOnCard = visibleOnCard;
    }

    public boolean isInitiallyConfigured() {
        return initiallyConfigured;
    }

    public void setInitiallyConfigured(boolean initiallyConfigured) {
        this.initiallyConfigured = initiallyConfigured;
    }

    public boolean isImageCaptureAllowed() {
        return imageCaptureAllowed;
    }

    public void setImageCaptureAllowed(boolean imageCaptureAllowed) {
        this.imageCaptureAllowed = imageCaptureAllowed;
    }

    public boolean isImageCaptureAllowedByArmstate() {
        return imageCaptureAllowedByArmstate;
    }

    public void setImageCaptureAllowedByArmstate(boolean imageCaptureAllowedByArmstate) {
        this.imageCaptureAllowedByArmstate = imageCaptureAllowedByArmstate;
    }

    public boolean canCaptureImage() {
        return imageCaptureAllowed && imageCaptureAllowedByArmstate;
    }

    public @Nullable String getMediaId() {
        return mediaId;
    }

    public void setMediaId(@Nullable String mediaId) {
        this.mediaId = mediaId;
    }

    public @Nullable String getContentUrl() {
        return contentUrl;
    }

    public void setContentUrl(@Nullable String contentUrl) {
        this.contentUrl = contentUrl;
    }

    public @Nullable String getThumbnailUrl() {
        return thumbnailUrl;
    }

    public void setThumbnailUrl(@Nullable String thumbnailUrl) {
        this.thumbnailUrl = thumbnailUrl;
    }

    public @Nullable String getContentType() {
        return contentType;
    }

    public void setContentType(@Nullable String contentType) {
        this.contentType = contentType;
    }

    public @Nullable String getCaptureTime() {
        return captureTime;
    }

    public void setCaptureTime(@Nullable String captureTime) {
        this.captureTime = captureTime;
    }

    public @Nullable Integer getImageWidth() {
        return imageWidth;
    }

    public void setImageWidth(@Nullable Integer imageWidth) {
        this.imageWidth = imageWidth;
    }

    public @Nullable Integer getImageHeight() {
        return imageHeight;
    }

    public void setImageHeight(@Nullable Integer imageHeight) {
        this.imageHeight = imageHeight;
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), visibleOnCard, initiallyConfigured, imageCaptureAllowed,
                imageCaptureAllowedByArmstate, mediaId, contentUrl, thumbnailUrl, contentType, captureTime, imageWidth,
                imageHeight);
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) {
            return true;
        }
        if (!super.equals(obj) || obj == null || getClass() != obj.getClass()) {
            return false;
        }
        VerisureCamerasDTO other = (VerisureCamerasDTO) obj;
        return visibleOnCard == other.visibleOnCard && initiallyConfigured == other.initiallyConfigured
                && imageCaptureAllowed == other.imageCaptureAllowed
                && imageCaptureAllowedByArmstate == other.imageCaptureAllowedByArmstate
                && Objects.equals(mediaId, other.mediaId) && Objects.equals(contentUrl, other.contentUrl)
                && Objects.equals(thumbnailUrl, other.thumbnailUrl) && Objects.equals(contentType, other.contentType)
                && Objects.equals(captureTime, other.captureTime) && Objects.equals(imageWidth, other.imageWidth)
                && Objects.equals(imageHeight, other.imageHeight);
    }
}
