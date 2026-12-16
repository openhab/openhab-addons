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
package org.openhab.binding.speedtest.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.speedtest.internal.dto.ResultContainer;

import com.google.gson.Gson;

/**
 * Tests for {@link SpeedtestOutputParser}.
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
class SpeedtestOutputParserTest {
    private static final String NL = System.lineSeparator();
    private static final String RESULT = "{\"type\":\"result\",\"timestamp\":\"2026-10-02T10:00:00Z\","
            + "\"ping\":{\"jitter\":1.0,\"latency\":10.0},\"isp\":\"Example ISP\","
            + "\"server\":{\"id\":1,\"name\":\"Example\",\"location\":\"Test City\"},\"result\":{\"persisted\":false}}";

    private final Gson gson = new Gson();

    @Test
    void emptyOutputReturnsNull() {
        assertNull(SpeedtestOutputParser.parse("", gson));
        assertNull(SpeedtestOutputParser.parse("  " + NL, gson));
    }

    @Test
    void resultIsReturned() {
        ResultContainer container = SpeedtestOutputParser.parse(RESULT + NL, gson);
        assertNotNull(container);
        assertEquals("result", container.getType());
        assertEquals("Example ISP", container.getIsp());
    }

    @Test
    void resultPrecededByLogLinesIsReturned() {
        String output = "{\"type\":\"log\",\"timestamp\":\"2026-10-02T10:00:00Z\","
                + "\"message\":\"Error: [11] Cannot read from socket: Resource temporarily unavailable\","
                + "\"level\":\"error\"}" + NL + RESULT + NL;
        ResultContainer container = SpeedtestOutputParser.parse(output, gson);
        assertNotNull(container);
        assertEquals("result", container.getType());
    }

    @Test
    void singleJsonErrorLogIsReturnedAsFailure() {
        String output = "{\"type\":\"log\",\"timestamp\":\"2026-10-02T10:00:00Z\","
                + "\"message\":\"Error: [-2] Protocol error: Did not receive HELLO\",\"level\":\"error\"}" + NL;
        ResultContainer container = SpeedtestOutputParser.parse(output, gson);
        assertNotNull(container);
        assertEquals("log", container.getType());
        assertEquals("error", container.getLevel());
        assertEquals("Error: [-2] Protocol error: Did not receive HELLO", container.getMessage());
    }

    @Test
    void singleJsonErrorLogMessageIsSanitized() {
        String output = "{\"type\":\"log\",\"message\":\"Error:\\n  <b>failed</b>  " + "x".repeat(400)
                + "\",\"level\":\"error\"}";
        ResultContainer container = SpeedtestOutputParser.parse(output, gson);
        assertNotNull(container);
        String message = container.getMessage();
        assertNotNull(message);
        assertTrue(message.startsWith("Error: failed x"));
        assertEquals(SpeedtestOutputParser.MAX_MESSAGE_LENGTH + 3, message.length());
    }

    @Test
    void multipleJsonErrorLogsAreCombined() {
        String output = "{\"type\":\"log\",\"message\":\"Configuration - Couldn't resolve host name\","
                + "\"level\":\"error\"}" + NL
                + "{\"type\":\"log\",\"message\":\"Configuration - Could not retrieve or read configuration\","
                + "\"level\":\"error\"}" + NL;
        ResultContainer container = SpeedtestOutputParser.parse(output, gson);
        assertNotNull(container);
        assertEquals("log", container.getType());
        assertEquals(
                "Configuration - Couldn't resolve host name; Configuration - Could not retrieve or read configuration",
                container.getMessage());
    }

    @Test
    void plainTextRateLimitIsReturnedAsFailure() {
        // Output as reported in 2021 (CLI version unknown), with an HTML error page
        String output = "[2026-10-02 10:00:00.000] [error] Limit reached:" + NL + "<html>" + NL
                + "<head><title>429 Too Many Requests</title></head>" + NL
                + "<body><center><h1>429 Too Many Requests</h1></center><hr><center>openresty</center></body>" + NL
                + "</html>" + NL;
        ResultContainer container = SpeedtestOutputParser.parse(output, gson);
        assertNotNull(container);
        assertEquals("log", container.getType());
        assertEquals("error", container.getLevel());
        String message = container.getMessage();
        assertNotNull(message);
        assertTrue(message.startsWith("[2026-10-02 10:00:00.000] [error] Limit reached: 429 Too Many Requests"));
        assertFalse(message.contains("<"));
    }

    @Test
    void plainTextRateLimitFromCli12IsReturnedAsFailure() {
        // Output captured from Speedtest CLI 1.2 with -f json, when the rate limit was hit
        String output = "[2026-12-15 11:52:22.827] [error] Limit reached:" + NL + NL
                + "Too many requests received. You may run the Speedtest CLI on a single computer for personal,"
                + " non-commercial use only. For commercial licensing, visit https://www.ookla.com/speedtest-embedded."
                + NL;
        ResultContainer container = SpeedtestOutputParser.parse(output, gson);
        assertNotNull(container);
        assertEquals("log", container.getType());
        assertEquals("error", container.getLevel());
        String message = container.getMessage();
        assertNotNull(message);
        assertEquals("[2026-12-15 11:52:22.827] [error] Limit reached: Too many requests received. You may run the"
                + " Speedtest CLI on a single computer for personal, non-commercial use only. For commercial licensing,"
                + " visit https://www.ookla.com/speedtest-embedded.", message);
        assertTrue(SpeedtestOutputParser.isRateLimited(message));
    }

    @Test
    void informationalLogWithoutResultIsReturnedAsFailure() {
        String output = "{\"type\":\"log\",\"message\":\"Server Selection - Trying another server\","
                + "\"level\":\"info\"}";
        ResultContainer container = SpeedtestOutputParser.parse(output, gson);
        assertNotNull(container);
        assertEquals("log", container.getType());
        assertEquals("error", container.getLevel());
        assertEquals("Server Selection - Trying another server", container.getMessage());
    }

    @Test
    void unknownServerIsRecognized() {
        assertTrue(SpeedtestOutputParser.isUnknownServer("Configuration - No servers defined (NoServersException)"));
        assertFalse(SpeedtestOutputParser
                .isUnknownServer("Server Selection - Failed to find a working test server. (NoServers)"));
    }

    @Test
    void statusArgumentSurvivesCoreArgumentParsing() {
        String argument = SpeedtestOutputParser.toStatusArgument("[2026-12-15 11:52:22.827] [error] Limit reached:"
                + " Too many requests received. You may run the Speedtest CLI on a single computer for personal,"
                + " non-commercial use only. \"Error\" [1]");
        assertEquals("Limit reached: Too many requests received. You may run the Speedtest CLI on a single computer"
                + " for personal; non-commercial use only. 'Error' (1)", argument);
        assertFalse(argument.matches(".*[\\[\\],\"].*"));
        assertEquals(SpeedtestOutputParser.MAX_STATUS_ARGUMENT_LENGTH + 3,
                SpeedtestOutputParser.toStatusArgument("x".repeat(500)).length());
    }

    @Test
    void longMessagesAreTruncated() {
        String message = SpeedtestOutputParser.sanitize("x".repeat(1000));
        assertEquals(SpeedtestOutputParser.MAX_MESSAGE_LENGTH + 3, message.length());
    }
}
