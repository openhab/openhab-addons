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
package org.openhab.binding.ring.internal;

import static org.openhab.binding.ring.RingBindingConstants.*;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLConnection;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.util.StringUtil;
import org.openhab.core.OpenHAB;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.servlet.whiteboard.propertytypes.HttpWhiteboardServletName;
import org.osgi.service.servlet.whiteboard.propertytypes.HttpWhiteboardServletPattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.Servlet;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Main OSGi service and HTTP servlet for Ring Video
 *
 * @author Peter Mietlowski (zolakk) - Initial contribution
 * @author Ben Rosenblum - Updated for OH4 / New Maintainer
 * @author Leo Siepel - Protect access to video recordings
 */
@Component(service = { Servlet.class, RingVideoServlet.class }, immediate = true)
@HttpWhiteboardServletName(SERVLET_VIDEO_PATH)
@HttpWhiteboardServletPattern({ SERVLET_VIDEO_PATH, SERVLET_VIDEO_PATH + "/*" })
@NonNullByDefault
public class RingVideoServlet extends HttpServlet {
    private static final long serialVersionUID = -5592161948589682812L;
    private static final String OPENHAB_TOKEN_HEADER = "X-OPENHAB-TOKEN";

    private final Logger logger = LoggerFactory.getLogger(RingVideoServlet.class);
    private final AuthFilter authFilter;

    private final Map<ThingUID, Path> pathRegistrations = new ConcurrentHashMap<>();
    private final RingVideoStorage storage;
    private volatile List<Path> videoPaths = List.of();
    private @Nullable Future<?> migrationJob;

    @Activate
    public RingVideoServlet(@Reference AuthFilter authFilter) {
        this(authFilter,
                new RingVideoStorage(Path.of(OpenHAB.getConfigFolder()), Path.of(OpenHAB.getUserDataFolder())));
    }

    RingVideoServlet(AuthFilter authFilter, RingVideoStorage storage) {
        this.authFilter = authFilter;
        this.storage = storage;
    }

    @Activate
    protected void migrateDefaultRecordings() {
        migrationJob = ThreadPoolManager.getPool("ring").submit(() -> {
            try {
                storage.migrateDefaultRecordings();
            } catch (IOException e) {
                if (!Thread.currentThread().isInterrupted()) {
                    logger.warn("Ring could not move existing recordings out of the public HTML folder: {}",
                            e.getMessage());
                }
            }
        });
    }

    @Deactivate
    protected void deactivate() {
        Future<?> job = migrationJob;
        if (job != null) {
            job.cancel(true);
        }
    }

    public Path addVideoStoragePath(ThingUID thingUID, String configuredPath) throws IOException {
        Path path = storage.resolve(configuredPath);
        pathRegistrations.put(thingUID, path);
        determineAllVideoPaths();
        return path;
    }

    public void removeVideoStoragePath(ThingUID thingUID) {
        pathRegistrations.remove(thingUID);
        determineAllVideoPaths();
    }

    private synchronized void determineAllVideoPaths() {
        videoPaths = pathRegistrations.values().stream().distinct().toList();
    }

    @Override
    protected void doGet(@NonNullByDefault({}) HttpServletRequest request,
            @NonNullByDefault({}) HttpServletResponse response) throws ServletException, IOException {
        if (!authorize(authFilter, request, response)) {
            return;
        }
        String requestURI = request.getRequestURI();

        if (SERVLET_VIDEO_PATH.equals(requestURI)) {
            String responseString = """
                    <html lang="en-US">
                    <head>
                    <title>Ring - Video files</title>
                    </head>
                    <body>
                    <h1>Available video files:</h1>
                    """;

            responseString += videoPaths.stream().flatMap(path -> {
                try (Stream<Path> stream = Files.list(path)) {
                    return stream.filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)).toList()
                            .stream();
                } catch (IOException ignored) {
                    return Stream.empty();
                }
            }).map(file -> "<a href=\"" + SERVLET_VIDEO_PATH + "/"
                    + URLEncoder.encode(file.getFileName().toString(), StandardCharsets.UTF_8) + "\">"
                    + StringUtil.sanitizeXmlString(file.getFileName().toString()) + "</a><br>")
                    .collect(Collectors.joining());

            responseString += """
                    </body>
                    """;

            response.setContentType("text/html;charset=UTF-8");
            response.setStatus(HttpServletResponse.SC_OK);
            response.getWriter().println(responseString);
            return;
        }

        String downloadPrefix = SERVLET_VIDEO_PATH + "/";
        if (!requestURI.startsWith(downloadPrefix)) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        String filename;
        Path relativePath;
        try {
            filename = URLDecoder.decode(requestURI.substring(downloadPrefix.length()), StandardCharsets.UTF_8);
            relativePath = Path.of(filename);
        } catch (IllegalArgumentException e) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        if (filename.isEmpty() || filename.contains("/") || filename.contains("\\") || relativePath.getRoot() != null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        logger.debug("RingVideo: {} video '{}' requested", request.getMethod(), filename);

        Path fullPath = videoPaths.stream().map(p -> p.resolve(relativePath))
                .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).findFirst().orElse(null);

        if (fullPath != null) {
            String mimeType = URLConnection.guessContentTypeFromName(filename);
            String contentDisposition = String.format("attachment; filename=%s",
                    URLEncoder.encode(filename, StandardCharsets.UTF_8));
            response.setHeader("Content-Disposition", contentDisposition);
            response.setContentLength((int) Files.size(fullPath));
            response.setContentType(mimeType);

            try (OutputStream out = response.getOutputStream()) {
                Files.copy(fullPath, out);
                out.flush();
            } catch (IOException e) {
                // handle exception
                logger.warn("RingVideo: Unable to process request: {}", e.getMessage());
            }
        } else {
            logger.warn("RingVideo: File not found: {}", filename);
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private static boolean authorize(AuthFilter authFilter, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        boolean secure = request.isSecure();
        boolean credentialsPresented = request.getHeader(HttpHeaders.AUTHORIZATION) != null
                || request.getHeader(OPENHAB_TOKEN_HEADER) != null;
        if (!secure && credentialsPresented) {
            return rejectInsecure(response);
        }

        SecurityContext context;
        try {
            context = authFilter.getSecurityContext(request, false);
        } catch (AuthenticationException | IllegalArgumentException e) {
            context = null;
        }
        boolean anonymous = context instanceof AnonymousUserSecurityContext;
        if (anonymous && !credentialsPresented) {
            return true;
        }
        if (!secure) {
            return rejectInsecure(response);
        }
        if (context != null && !anonymous) {
            if (context.isUserInRole(Role.USER) || context.isUserInRole(Role.ADMIN)) {
                return true;
            }
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return false;
        }

        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"openHAB\", charset=\"UTF-8\"");
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        return false;
    }

    private static boolean rejectInsecure(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("text/plain;charset=UTF-8");
        response.getWriter().write("HTTPS is required");
        return false;
    }
}
