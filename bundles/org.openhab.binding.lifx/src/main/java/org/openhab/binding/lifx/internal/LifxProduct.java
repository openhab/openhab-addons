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
package org.openhab.binding.lifx.internal;

import static org.openhab.binding.lifx.internal.LifxProduct.Feature.*;
import static org.openhab.binding.lifx.internal.LifxProduct.TemperatureRange.*;
import static org.openhab.binding.lifx.internal.LifxProduct.Vendor.LIFX;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * Enumerates the LIFX products, their IDs and feature set.
 *
 * @see <a href="https://lan.developer.lifx.com/docs/lifx-products">
 *      https://lan.developer.lifx.com/docs/lifx-products</a>
 *
 * @author Wouter Born - Initial contribution
 * @author Wouter Born - Add temperature ranges and simplify feature definitions
 * @author Wouter Born - Update product catalogue and light identification
 */
@NonNullByDefault
public enum LifxProduct {

    PRODUCT_1(1, "LIFX Original 1000", new Features(TR_2500_9000, COLOR)),
    PRODUCT_2(2, "LIFX Original 1000", new Features(TR_2500_9000, COLOR)),
    PRODUCT_3(3, "LIFX Color 650", new Features(TR_2500_9000, COLOR)),
    PRODUCT_10(10, "LIFX White 800 (Low Voltage)", new Features(TR_2700_6500)),
    PRODUCT_11(11, "LIFX White 800 (High Voltage)", new Features(TR_2700_6500)),
    PRODUCT_12(12, "LIFX White OEM A19 (Low Voltage)", new Features(TR_2700_2700)),
    PRODUCT_13(13, "LIFX White OEM A19 (High Voltage)", new Features(TR_2700_2700)),
    PRODUCT_14(14, "LIFX Carbon Prototype", new Features(TR_2500_9000, COLOR)),
    PRODUCT_15(15, "LIFX Color 1000", new Features(TR_2700_6500, COLOR)),
    PRODUCT_18(18, "LIFX White 900 BR30 (Low Voltage)", new Features(TR_2700_6500)),
    PRODUCT_19(19, "LIFX White 900 BR30 (High Voltage)", new Features(TR_2700_6500)),
    PRODUCT_20(20, "LIFX Color 1000 BR30", new Features(TR_2500_9000, COLOR)),
    PRODUCT_21(21, "LIFX GU10", new Features(TR_2500_9000, COLOR)),
    PRODUCT_22(22, "LIFX Color 1000", new Features(TR_2500_9000, COLOR)),
    PRODUCT_23(23, "LIFX A19", new Features(TR_2500_9000, COLOR)),
    PRODUCT_24(24, "LIFX BR30", new Features(TR_2500_9000, COLOR)),
    PRODUCT_25(25, "LIFX A19 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED)),
    PRODUCT_26(26, "LIFX BR30 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED)),
    PRODUCT_27(27, "LIFX A19", new Features(TR_2500_9000, COLOR), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_28(28, "LIFX BR30", new Features(TR_2500_9000, COLOR), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_29(29, "LIFX A19 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_30(30, "LIFX BR30 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_31(31, "LIFX Z", new Features(TR_2500_9000, COLOR, MULTIZONE)),
    PRODUCT_32(32, "LIFX Z", new Features(TR_2500_9000, COLOR, MULTIZONE), //
            new Upgrade(2, 77, new Features(EXTENDED_MULTIZONE)), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_33(33, "LIFX Downlight", new Features(TR_2500_9000, COLOR)),
    PRODUCT_36(36, "LIFX Downlight", new Features(TR_2500_9000, COLOR), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_37(37, "LIFX Downlight", new Features(TR_2500_9000, COLOR), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_38(38, "LIFX Beam", new Features(TR_2500_9000, COLOR, MULTIZONE), //
            new Upgrade(2, 77, new Features(EXTENDED_MULTIZONE)), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_39(39, "LIFX Downlight White to Warm", new Features(TR_2500_9000), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_40(40, "LIFX Downlight", new Features(TR_2500_9000, COLOR), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_43(43, "LIFX A19", new Features(TR_2500_9000, COLOR), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_44(44, "LIFX BR30", new Features(TR_2500_9000, COLOR), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_45(45, "LIFX A19 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_46(46, "LIFX BR30 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED), //
            new Upgrade(2, 80, new Features(TR_1500_9000))),
    PRODUCT_49(49, "LIFX Mini Color", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_50(50, "LIFX Mini White to Warm", new Features(TR_1500_4000), //
            new Upgrade(3, 42, new Features(TR_1500_6500)), //
            new Upgrade(3, 70, new Features(TR_1500_9000))),
    PRODUCT_51(51, "LIFX Mini White", new Features(TR_2700_2700)),
    PRODUCT_52(52, "LIFX GU10", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_53(53, "LIFX GU10", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_54(54, "LIFX GU10 White", new Features(TR_2700_2700)),
    PRODUCT_55(55, "LIFX Tile", new Features(TR_2500_9000, CHAIN, COLOR, MATRIX, TILE_EFFECT)),
    PRODUCT_56(56, "LIFX Beam", new Features(TR_2500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE)),
    PRODUCT_57(57, "LIFX Candle", new Features(TR_2500_9000, COLOR, MATRIX), //
            new Upgrade(3, 50, new Features(TR_1500_9000))),
    PRODUCT_59(59, "LIFX Mini Color", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_60(60, "LIFX Mini White to Warm", new Features(TR_1500_4000), //
            new Upgrade(3, 42, new Features(TR_1500_6500)), //
            new Upgrade(3, 70, new Features(TR_1500_9000))),
    PRODUCT_61(61, "LIFX Mini White", new Features(TR_2700_2700)),
    PRODUCT_62(62, "LIFX A19", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 50, new Features(TR_1500_9000))),
    PRODUCT_63(63, "LIFX BR30", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 50, new Features(TR_1500_9000))),
    PRODUCT_64(64, "LIFX A19 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED), //
            new Upgrade(3, 50, new Features(TR_1500_9000))),
    PRODUCT_65(65, "LIFX BR30 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED), //
            new Upgrade(3, 50, new Features(TR_1500_9000))),
    PRODUCT_66(66, "LIFX Mini White", new Features(TR_2700_2700)),
    PRODUCT_67(67, "LIFX Candle White to Warm", new Features(TR_2200_6500)),
    PRODUCT_68(68, "LIFX Candle", new Features(TR_2500_9000, COLOR, MATRIX), //
            new Upgrade(3, 50, new Features(TR_1500_9000))),
    PRODUCT_70(70, "LIFX Switch", new Features(BUTTONS, RELAYS)),
    PRODUCT_71(71, "LIFX Switch", new Features(BUTTONS, RELAYS)),
    PRODUCT_72(72, "LIFX A19", new Features(TR_1500_9000, COLOR)),
    PRODUCT_81(81, "LIFX Candle White to Warm", new Features(TR_2200_6500)),
    PRODUCT_82(82, "LIFX Filament Clear", new Features(TR_2200_2200)),
    PRODUCT_84(84, "LIFX Switch", new Features(BUTTONS, RELAYS)),
    PRODUCT_85(85, "LIFX Filament Amber", new Features(TR_2000_2000)),
    PRODUCT_86(86, "LIFX Filament Smokey", new Features(TR_2200_2200)),
    PRODUCT_87(87, "LIFX Mini White", new Features(TR_2700_2700)),
    PRODUCT_88(88, "LIFX Mini White", new Features(TR_2700_2700)),
    PRODUCT_89(89, "LIFX Switch", new Features(BUTTONS, RELAYS)),
    PRODUCT_90(90, "LIFX Clean", new Features(TR_2500_9000, COLOR, HEV), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_91(91, "LIFX Color", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_92(92, "LIFX Color", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_93(93, "LIFX A19", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_94(94, "LIFX BR30", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_96(96, "LIFX Candle White to Warm", new Features(TR_2200_6500)),
    PRODUCT_97(97, "LIFX A19", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_98(98, "LIFX BR30", new Features(TR_2500_9000, COLOR), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_99(99, "LIFX Clean", new Features(TR_2500_9000, COLOR, HEV), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_100(100, "LIFX Filament Clear", new Features(TR_2200_2200)),
    PRODUCT_101(101, "LIFX Filament Amber", new Features(TR_2000_2000)),
    PRODUCT_102(102, "LIFX Filament Smokey", new Features(TR_2200_2200)),
    PRODUCT_109(109, "LIFX A19 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_110(110, "LIFX BR30 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_111(111, "LIFX A19 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_112(112, "LIFX BR30 Night Vision", new Features(TR_2500_9000, COLOR, INFRARED), //
            new Upgrade(3, 42, new Features(TR_1500_9000))),
    PRODUCT_113(113, "LIFX Mini White to Warm", new Features(TR_1500_4000), //
            new Upgrade(3, 42, new Features(TR_1500_6500)), //
            new Upgrade(3, 70, new Features(TR_1500_9000))),
    PRODUCT_114(114, "LIFX Mini White to Warm", new Features(TR_1500_4000), //
            new Upgrade(3, 42, new Features(TR_1500_6500)), //
            new Upgrade(3, 70, new Features(TR_1500_9000))),
    PRODUCT_115(115, "LIFX Switch", new Features(BUTTONS, RELAYS)),
    PRODUCT_116(116, "LIFX Switch", new Features(BUTTONS, RELAYS)),
    PRODUCT_117(117, "LIFX Z", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_118(118, "LIFX Z", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_119(119, "LIFX Beam", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_120(120, "LIFX Beam", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_121(121, "LIFX Downlight", new Features(TR_1500_9000, COLOR)),
    PRODUCT_122(122, "LIFX Downlight", new Features(TR_1500_9000, COLOR)),
    PRODUCT_123(123, "LIFX Color", new Features(TR_1500_9000, COLOR)),
    PRODUCT_124(124, "LIFX Color", new Features(TR_1500_9000, COLOR)),
    PRODUCT_125(125, "LIFX White to Warm", new Features(TR_1500_9000)),
    PRODUCT_126(126, "LIFX White to Warm", new Features(TR_1500_9000)),
    PRODUCT_127(127, "LIFX White", new Features(TR_2700_2700)),
    PRODUCT_128(128, "LIFX White", new Features(TR_2700_2700)),
    PRODUCT_129(129, "LIFX Color", new Features(TR_1500_9000, COLOR)),
    PRODUCT_130(130, "LIFX Color", new Features(TR_1500_9000, COLOR)),
    PRODUCT_131(131, "LIFX White to Warm", new Features(TR_1500_9000)),
    PRODUCT_132(132, "LIFX White to Warm", new Features(TR_1500_9000)),
    PRODUCT_133(133, "LIFX White", new Features(TR_2700_2700)),
    PRODUCT_134(134, "LIFX White", new Features(TR_2700_2700)),
    PRODUCT_135(135, "LIFX GU10", new Features(TR_1500_9000, COLOR)),
    PRODUCT_136(136, "LIFX GU10", new Features(TR_1500_9000, COLOR)),
    PRODUCT_137(137, "LIFX Candle", new Features(TR_1500_9000, COLOR, MATRIX)),
    PRODUCT_138(138, "LIFX Candle", new Features(TR_1500_9000, COLOR, MATRIX)),
    PRODUCT_141(141, "LIFX Neon", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_142(142, "LIFX Neon", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_143(143, "LIFX String", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_144(144, "LIFX String", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_151(151, "LIFX Outdoor Neon", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE)),
    PRODUCT_152(152, "LIFX Outdoor Neon", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE)),
    PRODUCT_153(153, "LIFX PAR38", new Features(TR_1500_9000, COLOR)),
    PRODUCT_154(154, "LIFX PAR38", new Features(TR_1500_9000, COLOR)),
    PRODUCT_155(155, "LIFX Sunshine", new Features(TR_1500_9000, COLOR)),
    PRODUCT_156(156, "LIFX A21 1000lm", new Features(TR_1500_9000, COLOR)),
    PRODUCT_161(161, "LIFX Outdoor Neon", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_162(162, "LIFX Outdoor Neon", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_163(163, "LIFX A19", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_164(164, "LIFX BR30", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_165(165, "LIFX A19", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_166(166, "LIFX BR30", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_167(167, "LIFX Downlight", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_168(168, "LIFX Downlight", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_169(169, "LIFX A21 1600lm", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_170(170, "LIFX A21 1600lm", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_171(171, "LIFX Round Spot", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_172(172, "LIFX Round Spot", new Features(TR_1500_9000, COLOR, MATRIX)),
    PRODUCT_173(173, "LIFX Round Path", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_174(174, "LIFX Square Path", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_175(175, "LIFX PAR38", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_176(176, "LIFX Ceiling 15\"", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_177(177, "LIFX Ceiling 15\"", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_178(178, "LIFX Downlight", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_179(179, "LIFX Downlight", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_180(180, "LIFX Downlight", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_181(181, "LIFX Color", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_182(182, "LIFX Color", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_185(185, "LIFX Candle", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_186(186, "LIFX Candle", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_187(187, "LIFX Candle", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_188(188, "LIFX Candle", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_191(191, "LIFX Everyday A19", new Features(TR_2700_6500, COLOR)),
    PRODUCT_192(192, "LIFX Everyday A19", new Features(TR_2700_6500, COLOR)),
    PRODUCT_201(201, "LIFX Ceiling 13x26\"", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_202(202, "LIFX Ceiling 13x26\"", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_203(203, "LIFX String", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_204(204, "LIFX String", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_205(205, "LIFX Neon", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_206(206, "LIFX Neon", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_207(207, "LIFX Everyday Lightstrip",
            new Features(TR_2500_6500, BUTTONS, COLOR, EXTENDED_MULTIZONE, MULTIZONE)),
    PRODUCT_208(208, "LIFX Everyday Lightstrip",
            new Features(TR_2500_6500, BUTTONS, COLOR, EXTENDED_MULTIZONE, MULTIZONE)),
    PRODUCT_211(211, "LIFX Everyday Outdoor Permanent",
            new Features(TR_2700_6500, COLOR, EXTENDED_MULTIZONE, MULTIZONE)),
    PRODUCT_213(213, "LIFX Outdoor Permanent", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_214(214, "LIFX Outdoor Permanent", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_215(215, "LIFX B10 Candle", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_216(216, "LIFX B10 Candle", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_217(217, "LIFX T10 Candle", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_218(218, "LIFX T10 Candle", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_219(219, "LIFX Luna", new Features(TR_1500_9000, BUTTONS, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_220(220, "LIFX Luna", new Features(TR_1500_9000, BUTTONS, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_221(221, "LIFX Round Spot", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_222(222, "LIFX Round Path", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_223(223, "LIFX Downlight", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_224(224, "LIFX Downlight", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_225(225, "LIFX PAR38", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_226(226, "LIFX Dimmer Switch", new Features(BUTTONS, RELAYS)),
    PRODUCT_229(229, "LIFX Round Path", new Features(TR_1000_10000, COLOR, MATRIX)),
    PRODUCT_259(259, "LIFX Round Path", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_260(260, "LIFX Round Path", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_261(261, "LIFX Round Spot", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_262(262, "LIFX Round Spot", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_263(263, "LIFX Ultra Trio Floor Lamp", new Features(TR_1500_9000, BUTTONS, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_264(264, "LIFX Ultra Trio Floor Lamp", new Features(TR_1500_9000, BUTTONS, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_265(265, "LIFX Ceiling 13\"", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_266(266, "LIFX Ceiling 13\"", new Features(TR_1500_9000, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_267(267, "LIFX Mirror", new Features(TR_1500_9000, BUTTONS, COLOR, MATRIX), //
            new Upgrade(4, 200, new Features(TR_1000_10000))),
    PRODUCT_268(268, "LIFX Mirror", new Features(TR_1500_9000, BUTTONS, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_269(269, "LIFX Color", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_270(270, "LIFX Color", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_271(271, "LIFX Color", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_272(272, "LIFX Color", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_273(273, "LIFX Color", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_274(274, "LIFX Color", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_275(275, "LIFX Luna", new Features(TR_1500_9000, BUTTONS, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_276(276, "LIFX Luna", new Features(TR_1500_9000, BUTTONS, COLOR, MATRIX), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_279(279, "LIFX Outdoor Permanent", new Features(TR_1500_9000, COLOR, EXTENDED_MULTIZONE, MULTIZONE), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_280(280, "LIFX A21 1600lm", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_281(281, "LIFX A21 1600lm", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_282(282, "LIFX PAR38", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_283(283, "LIFX PAR38", new Features(TR_1500_9000, COLOR), //
            new Upgrade(4, 148, new Features(TR_1000_10000))),
    PRODUCT_300(300, "LIFX Everyday Outdoor Permanent",
            new Features(TR_2700_6500, COLOR, EXTENDED_MULTIZONE, MULTIZONE)),
    PRODUCT_317(317, "LIFX Ultra Color", new Features(TR_1000_10000, COLOR)),
    PRODUCT_318(318, "LIFX Ultra Color", new Features(TR_1000_10000, COLOR));

    /**
     * Enumerates the product features.
     */
    public enum Feature {
        BUTTONS,
        CHAIN,
        COLOR,
        EXTENDED_MULTIZONE,
        HEV,
        INFRARED,
        MATRIX,
        MULTIZONE,
        RELAYS,
        TILE_EFFECT
    }

    /**
     * Enumerates the product vendors.
     */
    public enum Vendor {
        LIFX(1, "LIFX");

        private final int id;
        private final String name;

        Vendor(int id, String name) {
            this.id = id;
            this.name = name;
        }

        public int getID() {
            return id;
        }

        public String getName() {
            return name;
        }
    }

    /**
     * Enumerates the color temperature ranges of lights.
     */
    public enum TemperatureRange {
        /**
         * When the temperature range is not defined for {@link Upgrade}s it is inherited from the most
         * recent firmware version.
         */
        NONE(0, 0),

        /**
         * 1000-10000K
         */
        TR_1000_10000(1000, 10000),

        /**
         * 1500-4000K
         */
        TR_1500_4000(1500, 4000),

        /**
         * 1500-6500K
         */
        TR_1500_6500(1500, 6500),

        /**
         * 1500-9000K
         */
        TR_1500_9000(1500, 9000),

        /**
         * 2000-2000K
         */
        TR_2000_2000(2000, 2000),

        /**
         * 2100-2100K
         */
        TR_2100_2100(2100, 2100),

        /**
         * 2200-2200K
         */
        TR_2200_2200(2200, 2200),

        /**
         * 2200-6500K
         */
        TR_2200_6500(2200, 6500),

        /**
         * 2500-6500K
         */
        TR_2500_6500(2500, 6500),

        /**
         * 2500-9000K
         */
        TR_2500_9000(2500, 9000),

        /**
         * 2700-2700K
         */
        TR_2700_2700(2700, 2700),

        /**
         * 2700-6500K
         */
        TR_2700_6500(2700, 6500);

        private final int minimum;
        private final int maximum;

        TemperatureRange(int minimum, int maximum) {
            this.minimum = minimum;
            this.maximum = maximum;
        }

        /**
         * The minimum color temperature in degrees Kelvin.
         *
         * @return minimum color temperature (K)
         */
        public int getMinimum() {
            return minimum;
        }

        /**
         * The maximum color temperature in degrees Kelvin.
         *
         * @return maximum color temperature (K)
         */
        public int getMaximum() {
            return maximum;
        }

        /**
         * The color temperature range in degrees Kelvin.
         *
         * @return difference between maximum and minimum color temperature values
         */
        public int getRange() {
            return maximum - minimum;
        }
    }

    public static class Features {
        private TemperatureRange temperatureRange;
        private Set<Feature> features;

        private Features(Feature... features) {
            this(NONE, features);
        }

        private Features(Features other) {
            this(other.temperatureRange, other.features);
        }

        private Features(TemperatureRange temperatureRange, Feature... features) {
            this.temperatureRange = temperatureRange;
            this.features = Set.of(features);
        }

        private Features(TemperatureRange temperatureRange, Set<Feature> features) {
            this.temperatureRange = temperatureRange;
            this.features = Set.copyOf(features);
        }

        public TemperatureRange getTemperatureRange() {
            return temperatureRange;
        }

        public boolean hasFeature(Feature feature) {
            return features.contains(feature);
        }

        public void update(Features other) {
            temperatureRange = other.temperatureRange;
            features = other.features;
        }
    }

    static class Upgrade {
        final long major;
        final long minor;
        final Features features;

        private Upgrade(long major, long minor, Features features) {
            this.major = major;
            this.minor = minor;
            this.features = features;
        }
    }

    private final Vendor vendor;
    private final long id;
    private final String name;
    private final Features features;
    private final List<Upgrade> upgrades;

    LifxProduct(long id, String name, Features features, Upgrade... upgrades) {
        this(LIFX, id, name, features, upgrades);
    }

    LifxProduct(Vendor vendor, long id, String name, Features features, Upgrade... upgrades) {
        this.vendor = vendor;
        this.id = id;
        this.name = name;
        this.features = features;
        this.upgrades = List.of(upgrades);
    }

    @Override
    public String toString() {
        return name;
    }

    public Vendor getVendor() {
        return vendor;
    }

    public long getID() {
        return id;
    }

    public String getName() {
        return name;
    }

    /**
     * Returns the features of the initial product firmware version.
     *
     * @return the initial features
     */
    public Features getFeatures() {
        return new Features(features);
    }

    /**
     * Returns the features for a specific product firmware version.
     *
     * @param version the firmware version
     * @return the composite features of all firmware upgrades for the given major and minor firmware version
     */
    public Features getFeatures(String version) {
        if (upgrades.isEmpty() || !version.contains(".")) {
            return new Features(features);
        }

        String[] majorMinorVersion = version.split("\\.");
        long major = Long.parseLong(majorMinorVersion[0]);
        long minor = Long.parseLong(majorMinorVersion[1]);

        TemperatureRange temperatureRange = features.temperatureRange;
        Set<Feature> features = new HashSet<>(this.features.features);

        for (Upgrade upgrade : upgrades) {
            if (upgrade.major < major || (upgrade.major == major && upgrade.minor <= minor)) {
                Features upgradeFeatures = upgrade.features;
                if (upgradeFeatures.temperatureRange != NONE) {
                    temperatureRange = upgradeFeatures.temperatureRange;
                }
                features.addAll(upgradeFeatures.features);
            } else {
                break;
            }
        }

        return new Features(temperatureRange, features);
    }

    public ThingTypeUID getThingTypeUID() {
        if (hasFeature(COLOR)) {
            if (hasFeature(HEV)) {
                return LifxBindingConstants.THING_TYPE_COLORHEVLIGHT;
            } else if (hasFeature(INFRARED)) {
                return LifxBindingConstants.THING_TYPE_COLORIRLIGHT;
            } else if (hasFeature(MULTIZONE)) {
                return LifxBindingConstants.THING_TYPE_COLORMZLIGHT;
            } else if (hasFeature(TILE_EFFECT)) {
                return LifxBindingConstants.THING_TYPE_TILELIGHT;
            } else {
                return LifxBindingConstants.THING_TYPE_COLORLIGHT;
            }
        } else {
            return LifxBindingConstants.THING_TYPE_WHITELIGHT;
        }
    }

    private boolean hasFeature(Feature feature) {
        return features.hasFeature(feature);
    }

    /**
     * Returns a product that has the given thing type UID.
     *
     * @param uid a thing type UID
     * @return a product that has the given thing type UID
     * @throws IllegalArgumentException when <code>uid</code> is not a valid LIFX thing type UID
     */
    public static LifxProduct getLikelyProduct(ThingTypeUID uid) throws IllegalArgumentException {
        for (LifxProduct product : LifxProduct.values()) {
            if (product.getThingTypeUID().equals(uid)) {
                return product;
            }
        }

        throw new IllegalArgumentException(uid + " is not a valid product thing type UID");
    }

    /**
     * Returns the product that has the given product ID.
     *
     * @param id the product ID
     * @return the product that has the given product ID
     * @throws IllegalArgumentException when <code>id</code> is not a valid LIFX product ID
     */
    public static LifxProduct getProductFromProductID(long id) throws IllegalArgumentException {
        for (LifxProduct product : LifxProduct.values()) {
            if (product.id == id) {
                return product;
            }
        }

        throw new IllegalArgumentException(id + " is not a valid product ID");
    }

    List<Upgrade> getUpgrades() {
        return upgrades;
    }

    public boolean isLight() {
        return features.getTemperatureRange() != NONE;
    }
}
