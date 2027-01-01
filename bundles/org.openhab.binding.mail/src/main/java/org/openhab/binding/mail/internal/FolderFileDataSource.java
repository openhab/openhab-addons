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
package org.openhab.binding.mail.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.util.Set;

import javax.activation.DataSource;
import javax.activation.FileTypeMap;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link FolderFileDataSource} provides the content of a file in a folder or one of its subfolders.
 *
 * Each time the content is read, the file is opened relative to the folder and without following symbolic links.
 * Replacing the file or a subfolder after the path was checked can therefore not lead to a file outside of the folder.
 *
 * @author Kai Kreuzer - Initial contribution
 */
@NonNullByDefault
class FolderFileDataSource implements DataSource {
    private final Path folder;
    private final Path file;

    /**
     * Create a new FolderFileDataSource
     *
     * @param folder real path of the folder
     * @param file real path of the file, which has to be in the folder or one of its subfolders
     */
    FolderFileDataSource(Path folder, Path file) {
        this.folder = folder;
        this.file = file;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        try (DirectoryStream<Path> directory = Files.newDirectoryStream(folder)) {
            if (directory instanceof SecureDirectoryStream<Path> secureDirectory) {
                return Channels.newInputStream(open(secureDirectory, folder.relativize(file)));
            }
        }

        // Not all platforms support secure directory streams, macOS and Windows do not. Checking the path again after
        // opening the file detects a replaced subfolder, unless it is restored between these two steps.
        InputStream content = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
        boolean unchanged = false;
        try {
            unchanged = file.equals(file.toRealPath());
        } finally {
            if (!unchanged) {
                content.close();
            }
        }
        if (!unchanged) {
            throw new IOException("Path of attachment " + file.toUri() + " has changed");
        }
        return content;
    }

    private static SeekableByteChannel open(SecureDirectoryStream<Path> directory, Path path) throws IOException {
        if (path.getNameCount() == 1) {
            return directory.newByteChannel(path, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
        }
        try (SecureDirectoryStream<Path> subfolder = directory.newDirectoryStream(path.getName(0),
                LinkOption.NOFOLLOW_LINKS)) {
            return open(subfolder, path.subpath(1, path.getNameCount()));
        }
    }

    @Override
    public OutputStream getOutputStream() throws IOException {
        throw new IOException("Attachments are read-only");
    }

    @Override
    public String getContentType() {
        return FileTypeMap.getDefaultFileTypeMap().getContentType(getName());
    }

    @Override
    public String getName() {
        return file.getFileName().toString();
    }
}
