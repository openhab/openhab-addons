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
package org.openhab.binding.mhiwfrac.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;

/**
 * Tests of {@link WfracDevice} against a {@link FakeUnit}: enrolment and account management (V1, V2, "aws"),
 * firmware changes, deregistration, polling and commands.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
class WfracDeviceTest {
    private static final String MAC = FakeUnit.MAC;

    static final class MapStore implements WfracDevice.Store {
        final Map<String, String> map = new HashMap<>();

        @Override
        public @Nullable String get(String key) {
            return map.get(key);
        }

        @Override
        public void put(Map<String, String> values) {
            map.putAll(values);
        }
    }

    /** Store of an enrolled device: own-uuid, MAC known, the given account mode. */
    private static MapStore registered(@Nullable String mode, boolean fallback) {
        MapStore s = new MapStore();
        s.map.put(WfracDevice.K_AIRCON_ID, MAC);
        s.map.put(WfracDevice.K_OPERATOR_ID, "own-uuid");
        s.map.put(WfracDevice.K_MAC, MAC);
        if (mode != null) {
            s.map.put(WfracDevice.K_ACCOUNT_MODE, mode);
        }
        s.map.put(WfracDevice.K_ACCOUNT_FALLBACK, Boolean.toString(fallback));
        return s;
    }

    private static WfracDevice device(FakeUnit unit, MapStore store) {
        return new WfracDevice(unit, store, MAC, "own-uuid", 1000, "Europe/Berlin");
    }

    private static WfracDevice newDevice(FakeUnit unit, MapStore store) {
        return new WfracDevice(unit, store, "", "own-uuid", 1000, "Europe/Berlin");
    }

    private static Changes power(boolean on) {
        Changes c = new Changes();
        c.power = on;
        return c;
    }

    private static Changes target(double temperature) {
        Changes c = new Changes();
        c.targetTemperature = temperature;
        return c;
    }

    /** A unit that accepts no account ("aws" mode). */
    private static void awsUnit(FakeUnit u) {
        u.mcu = "200";
        u.wireless = "025";
        u.awsOnly = true;
        u.accounts = new ArrayList<>(List.of("app-uuid"));
    }

    private static void updateToV2(FakeUnit u, boolean awsOnly) {
        u.mcu = "222";
        u.wireless = "033";
        u.awsOnly = awsOnly;
        u.accounts = new ArrayList<>(List.of(MAC));
    }

    private static AirconState state(WfracDevice.PollResult r) {
        AirconState s = r.state;
        assertNotNull(s, "state");
        return s;
    }

    static JsonObject last(FakeUnit u, String command) {
        JsonObject o = u.last(command);
        assertNotNull(o, command + " sent");
        return o;
    }

    static void assertV2Write(FakeUnit u) {
        JsonObject w = last(u, "setAirconStat");
        assertEquals("2.0", w.get("apiVer").getAsString(), "apiVer");
        assertEquals(MAC, w.get("operatorId").getAsString(), "operatorId");
        assertEquals(0, w.has("opemode") ? w.get("opemode").getAsInt() : null, "opemode");
    }

    @Test
    void enrollV1() throws Exception {
        FakeUnit u = new FakeUnit();
        MapStore s = new MapStore();
        WfracDevice d = newDevice(u, s);
        assertFalse(d.isEnrolled());

        d.enroll();

        assertTrue(d.isEnrolled());
        assertEquals(AccountMode.V1, d.accountMode());
        assertTrue(u.accounts.contains("own-uuid"), "account registered");
        assertEquals(MAC, s.map.get(WfracDevice.K_AIRCON_ID));
        assertEquals("v1", s.map.get(WfracDevice.K_ACCOUNT_MODE));
        assertEquals("131", s.map.get(WfracDevice.K_MCU));
        d.apply(power(true));
        assertFalse(u.sets.isEmpty(), "write accepted");
        assertEquals("own-uuid", last(u, "setAirconStat").get("operatorId").getAsString());
    }

    @Test
    void enrollV2() throws Exception {
        FakeUnit u = new FakeUnit();
        u.mcu = "222";
        u.wireless = "033";
        WfracDevice d = newDevice(u, new MapStore());

        d.enroll();

        assertEquals(AccountMode.V2, d.accountMode());
        assertFalse(d.accountFallback());
        assertTrue(u.accounts.contains(MAC), "MAC used as account");
        d.apply(power(true));
        assertV2Write(u);
    }

    @Test
    void enrollTwiceRegistersOnce() throws Exception {
        FakeUnit u = new FakeUnit();
        WfracDevice d = newDevice(u, new MapStore());
        d.enroll();
        d.enroll();
        assertEquals(1, u.commands("updateAccountInfo").size());
    }

    @Test
    void enrollWithoutAccountAdoptsAws() throws Exception {
        FakeUnit u = new FakeUnit();
        awsUnit(u);
        WfracDevice d = newDevice(u, new MapStore());

        d.enroll();
        WfracDevice.PollResult r = d.apply(target(23.0));

        assertEquals(AccountMode.AWS, d.accountMode());
        JsonObject w = last(u, "setAirconStat");
        assertEquals("1.0", w.get("apiVer").getAsString());
        assertEquals("aws", w.get("operatorId").getAsString());
        assertEquals(46, u.c4);
        assertEquals(23.0, state(r).targetTemperature);
    }

    @Test
    void v2UnitRegisteredAndWrittenInV2() throws Exception {
        FakeUnit u = new FakeUnit();
        u.mcu = "142";
        MapStore s = registered(null, false);
        WfracDevice d = device(u, s);

        d.poll();
        d.apply(power(true));

        assertV2Write(u);
        assertEquals("v2", s.map.get(WfracDevice.K_ACCOUNT_MODE));
    }

    @Test
    void firmwareUpdateWhileRunningSwitchesToV2() throws Exception {
        FakeUnit u = new FakeUnit();
        WfracDevice d = device(u, registered("v1", false));
        d.poll();

        u.mcu = "142";
        d.poll();

        assertEquals(AccountMode.V2, d.accountMode());
        assertTrue(u.accounts.contains(MAC), "MAC registered");
    }

    @Test
    void httpsRefusalOnWriteSwitchesToV2() throws Exception {
        FakeUnit u = new FakeUnit();
        u.mcu = "222";
        u.httpsRefusal = true;
        WfracDevice d = device(u, registered("v1", true));

        d.apply(power(true));

        assertEquals(AccountMode.V2, d.accountMode());
        assertFalse(u.sets.isEmpty(), "write done");
    }

    @Test
    void refusedWriteFallsBackToAwsAndStays() throws Exception {
        FakeUnit u = new FakeUnit();
        awsUnit(u);
        WfracDevice d = device(u, registered("v1", false));

        d.apply(power(true));
        assertEquals(AccountMode.AWS, d.accountMode());
        assertFalse(u.sets.isEmpty(), "write done");
        assertEquals("aws", last(u, "setAirconStat").get("operatorId").getAsString());

        d.poll();
        assertEquals(AccountMode.AWS, d.accountMode(), "stays aws");
        d.apply(power(false));
        assertEquals("aws", last(u, "setAirconStat").get("operatorId").getAsString());
    }

    @Test
    void awsReadsKeepOwnOperatorId() throws Exception {
        FakeUnit u = new FakeUnit();
        awsUnit(u);
        WfracDevice d = device(u, registered("aws", true));
        d.poll();
        assertNotEquals("aws", last(u, "getAirconStat").get("operatorId").getAsString());
    }

    @Test
    void firmwareUpdateLeavesAwsForV2() throws Exception {
        FakeUnit u = new FakeUnit();
        awsUnit(u);
        MapStore s = registered("aws", true);
        WfracDevice d = device(u, s);
        d.poll(); // stores 025/200
        assertEquals(AccountMode.AWS, d.accountMode());

        updateToV2(u, false);
        d.poll();

        assertEquals(AccountMode.V2, d.accountMode());
        assertFalse(d.accountFallback(), "fallback cleared");
        assertEquals("v2", s.map.get(WfracDevice.K_ACCOUNT_MODE));
        d.apply(target(23.0));
        assertV2Write(u);
        assertEquals(46, u.c4);
    }

    @Test
    void awsWriteRefusedWith20RecoversToV2() throws Exception {
        FakeUnit u = new FakeUnit();
        updateToV2(u, false);
        WfracDevice d = device(u, registered("aws", true));

        d.apply(power(true));

        assertEquals(AccountMode.V2, d.accountMode());
        assertFalse(u.sets.isEmpty(), "write done");
        assertV2Write(u);
    }

    @Test
    void v2WritesEvenWhenRegistrationRefused() throws Exception {
        FakeUnit u = new FakeUnit();
        updateToV2(u, true);
        WfracDevice d = device(u, registered("aws", true));

        d.apply(power(true));
        assertEquals(AccountMode.V2, d.accountMode());
        assertFalse(u.sets.isEmpty(), "write done");
        assertV2Write(u);

        d.apply(power(false));
        assertV2Write(u);
    }

    @Test
    void deregisterV1DeletesAccount() throws Exception {
        FakeUnit u = new FakeUnit();
        u.accounts.add("own-uuid");
        WfracDevice d = device(u, registered("v1", false));
        d.poll();

        d.deregister();

        assertFalse(u.accounts.contains("own-uuid"));
    }

    @Test
    void deregisterV2KeepsSharedAccount() {
        FakeUnit u = new FakeUnit();
        u.mcu = "142";
        u.accounts.add(MAC);
        WfracDevice d = device(u, registered("v2", false));

        d.deregister();

        assertTrue(u.accounts.contains(MAC), "shared account kept");
        assertTrue(u.commands("deleteAccountInfo").isEmpty(), "no delete sent");
    }

    @Test
    void deregisterAwsSendsNoDelete() {
        FakeUnit u = new FakeUnit();
        awsUnit(u);
        WfracDevice d = device(u, registered("aws", true));

        d.deregister();

        assertTrue(u.commands("deleteAccountInfo").isEmpty());
    }

    @Test
    void legacyBusReportsCommandedValues() throws Exception {
        FakeUnit u = new FakeUnit();
        u.legacyBus = true;
        u.accounts.add("own-uuid");
        WfracDevice d = device(u, registered("v1", false));
        d.poll();
        Changes c = new Changes();
        c.vaneHorizontal = "left";
        c.auto3d = true;

        d.apply(c); // includes a poll (1st mismatch)
        WfracDevice.PollResult r = d.poll(); // 2nd mismatch -> legacy

        assertTrue(d.byte12Legacy(), "legacy detected");
        assertEquals("left", state(r).vaneHorizontal, "horizontal vane reported from the command");
        assertTrue(state(r).auto3d, "3D auto reported from the command");
        d.apply(target(22.0));
        byte[] sent = u.sets.get(u.sets.size() - 1);
        assertEquals(0x0E, sent[12] & 0x0F, "left + 3D auto sent again");
        assertEquals(0x10, sent[11] & 0xFF, "horizontal position left");
    }

    @Test
    void extendedBusNotFlagged() throws Exception {
        FakeUnit u = new FakeUnit();
        u.accounts.add("own-uuid");
        WfracDevice d = device(u, registered("v1", false));
        d.poll();
        Changes c = new Changes();
        c.vaneHorizontal = "left";
        c.auto3d = true;

        d.apply(c);
        d.poll();
        d.poll();

        assertFalse(d.byte12Legacy());
    }

    @Test
    void energyRunReported() throws Exception {
        FakeUnit u = new FakeUnit();
        WfracDevice d = device(u, registered("v1", false));
        u.energy = 0.75;
        assertEquals(0.75, state(d.poll()).energyRunKwh);
    }

    @Test
    void failureCounterAndReset() throws Exception {
        FakeUnit u = new FakeUnit();
        WfracDevice d = device(u, registered("v1", false));
        d.poll();

        u.fail = true;
        for (int i = 0; i < 3; i++) {
            assertThrows(IOException.class, d::poll);
        }
        assertEquals(3, d.consecutiveFailures());

        u.fail = false;
        d.poll();
        assertEquals(0, d.consecutiveFailures());
    }

    @Test
    void commandsMergeWithCurrentState() throws Exception {
        FakeUnit u = new FakeUnit();
        u.accounts.add("own-uuid");
        // unit: heat (0x10) + running (0x01), fan medium, 22 °C
        u.c2 = 0x11;
        u.c3 = 0x02;
        u.c4 = 44;
        WfracDevice d = device(u, registered("v1", false));
        Changes c = new Changes();
        c.fan = "high";
        c.merge(target(21.5));

        AirconState s = state(d.apply(c));

        assertEquals("heat", s.mode, "mode kept");
        assertTrue(s.power, "power kept");
        assertEquals("high", s.fan, "fan changed");
        assertEquals(21.5, s.targetTemperature, "target changed");
        assertEquals(1, u.sets.size(), "one write for the merged changes");
    }

    @Test
    void v1LearnsOperatorWhenOwnMissing() throws Exception {
        FakeUnit u = new FakeUnit(); // accounts: app-uuid only, own-uuid unknown
        MapStore s = registered("v1", false);
        WfracDevice d = device(u, s);

        d.poll();

        assertEquals("app-uuid", d.operatorId());
        assertEquals("app-uuid", s.map.get(WfracDevice.K_OPERATOR_ID));
        assertEquals("true", s.map.get(WfracDevice.K_OPERATOR_BORROWED));
    }

    @Test
    void deregisterKeepsBorrowedAccount() throws Exception {
        FakeUnit u = new FakeUnit(); // accounts: app-uuid only
        MapStore s = registered("v1", false);
        device(u, s).poll(); // takes over app-uuid

        WfracDevice restarted = device(u, s); // e.g. after an openHAB restart
        assertTrue(restarted.operatorBorrowed());
        restarted.deregister();

        assertTrue(u.accounts.contains("app-uuid"), "the app's account is kept");
        assertTrue(u.commands("deleteAccountInfo").isEmpty(), "no delete sent");
    }

    @Test
    void deregisterBeforeEnrolmentSendsNothing() {
        FakeUnit u = new FakeUnit();
        WfracDevice d = newDevice(u, new MapStore());

        d.deregister();

        assertTrue(u.commands("deleteAccountInfo").isEmpty());
    }
}
