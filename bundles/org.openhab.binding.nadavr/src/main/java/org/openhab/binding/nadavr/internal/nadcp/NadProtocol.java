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
package org.openhab.binding.nadavr.internal.nadcp;

import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.NAD_EQUALS_OPERATOR;
import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.NAD_QUERY;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.nadavr.internal.NadException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link NadProtocol} formats the messages sent to a NAD receiver and parses the messages it sends.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadProtocol {

    // Prefix, variable, operator, value; the variable can contain dots, e.g. "Tuner.FM.Frequency=105.7"
    private static final Pattern NAD_FULL_MESSAGE_PATTERN = Pattern
            .compile("^(.[^.]+)\\.(.[^=\\?\\+\\-]+)([=\\?\\+\\-])(.*)$", Pattern.CASE_INSENSITIVE);
    // A query without a variable, e.g. "Main?"
    private static final Pattern NAD_PREFIX_QUERY_PATTERN = Pattern.compile("^(.[^.]+)(\\?)", Pattern.CASE_INSENSITIVE);

    /**
     * @return the message as sent to the device, between carriage returns. A value of "?" makes it a query, and
     *         "+" or "-" a step.
     */
    public static String createNADCommand(NadMessage msg) {
        String data;
        if (NAD_QUERY.equals(msg.getOperator()) || NAD_QUERY.equals(msg.getValue())) {
            data = msg.getPrefix() + "." + msg.getVariable() + NAD_QUERY;
        } else if (NAD_EQUALS_OPERATOR.equals(msg.getOperator())
                && ("+".equals(msg.getValue()) || "-".equals(msg.getValue()))) {
            data = msg.getPrefix() + "." + msg.getVariable() + msg.getValue();
        } else {
            data = msg.getPrefix() + "." + msg.getVariable() + msg.getOperator() + msg.getValue();
        }
        // The leading carriage return ends any partial command the device may still have
        return "\r" + data + "\r";
    }

    /**
     * Parses a message from the device, which ends with its line terminator.
     *
     * @return the message, or an empty message for a blank line
     * @throws NadException if the message is not in the NAD protocol format
     */
    public static NadMessage validateResponse(byte[] receivedMessage) throws NadException {
        Logger logger = LoggerFactory.getLogger(NadProtocol.class);
        String prefix = "";
        String variable = "";
        String operator = "";
        String value = "";
        String message = "";
        if (receivedMessage.length >= 1) {
            message = new String(receivedMessage, 0, receivedMessage.length - 1, StandardCharsets.US_ASCII);
        } else {
            throw new NadException("The received message is empty");
        }

        logger.trace("Received message: *{}*", message);
        message = message.trim();
        if (message.isEmpty()) {
            return new NadMessage.MessageBuilder().prefix(NadCommand.EMPTY_COMMAND.getPrefix())
                    .variable(NadCommand.EMPTY_COMMAND.getVariable()).operator(NadCommand.EMPTY_COMMAND.getOperator())
                    .value(NadCommand.EMPTY_COMMAND.getValue()).build();
        }
        Matcher match = NAD_FULL_MESSAGE_PATTERN.matcher(message);
        if (match.matches()) {
            prefix = match.group(1);
            variable = match.group(2);
            operator = match.group(3);
            value = match.group(4).stripTrailing();
            return new NadMessage.MessageBuilder().prefix(prefix).variable(variable).operator(operator).value(value)
                    .build();
        } else {
            Matcher matchPrefix = NAD_PREFIX_QUERY_PATTERN.matcher(message);
            if (matchPrefix.matches()) {
                prefix = matchPrefix.group(1);
                operator = matchPrefix.group(2);
                return new NadMessage.MessageBuilder().prefix(prefix).variable(variable).operator(operator).value(value)
                        .build();
            } else {
                throw new NadException(
                        "Skipping NAD response message, it is not in a valid message format (<prefix> . <variable> <operator> <value>): "
                                + message);
            }
        }
    }
}
