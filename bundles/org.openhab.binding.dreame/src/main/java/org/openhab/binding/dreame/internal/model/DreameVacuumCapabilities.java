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
package org.openhab.binding.dreame.internal.model;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Vacuum models with protocol mappings in the Home Assistant Dreame integration.
 *
 * <p>
 * The property and action addresses used by this binding are the common Dreame mappings. Optional capabilities are
 * detected from successful property responses, so unavailable model-specific features remain disabled.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
public final class DreameVacuumCapabilities {
    // Model identifiers derived from Tasshack/dreame-vacuum DEVICE_INFO, most recently checked at commit
    // f5b8472b8e2e4bb3dff7bc2a81a5fd594eca9585.
    private static final Set<String> SUPPORTED_MODELS = Set.copyOf(Arrays.asList("""
            dreame.vacuum.c102cn
            dreame.vacuum.c102gl
            dreame.vacuum.d103cn
            dreame.vacuum.d110ch
            dreame.vacuum.p2008
            dreame.vacuum.p2009
            dreame.vacuum.p2027
            dreame.vacuum.p2028
            dreame.vacuum.p2028a
            dreame.vacuum.p2029
            dreame.vacuum.p2036
            dreame.vacuum.p2041
            dreame.vacuum.p2041o
            dreame.vacuum.p2114a
            dreame.vacuum.p2114o
            dreame.vacuum.p2140
            dreame.vacuum.p2140a
            dreame.vacuum.p2140o
            dreame.vacuum.p2140p
            dreame.vacuum.p2140q
            dreame.vacuum.p2148o
            dreame.vacuum.p2149o
            dreame.vacuum.p2150a
            dreame.vacuum.p2150b
            dreame.vacuum.p2150o
            dreame.vacuum.p2156o
            dreame.vacuum.p2157
            dreame.vacuum.p2187
            dreame.vacuum.p2259
            dreame.vacuum.r2104
            dreame.vacuum.r2205
            dreame.vacuum.r2209
            dreame.vacuum.r2210
            dreame.vacuum.r2211o
            dreame.vacuum.r2212
            dreame.vacuum.r2215
            dreame.vacuum.r2216o
            dreame.vacuum.r2228
            dreame.vacuum.r2228d
            dreame.vacuum.r2228o
            dreame.vacuum.r2228z
            dreame.vacuum.r2232a
            dreame.vacuum.r2232b
            dreame.vacuum.r2232c
            dreame.vacuum.r2232d
            dreame.vacuum.r2233
            dreame.vacuum.r2235
            dreame.vacuum.r2240
            dreame.vacuum.r2243
            dreame.vacuum.r2246
            dreame.vacuum.r2247
            dreame.vacuum.r2250
            dreame.vacuum.r2251a
            dreame.vacuum.r2251o
            dreame.vacuum.r2253
            dreame.vacuum.r2253b
            dreame.vacuum.r2253c
            dreame.vacuum.r2253d
            dreame.vacuum.r2253m
            dreame.vacuum.r2253t
            dreame.vacuum.r2253u
            dreame.vacuum.r2253w
            dreame.vacuum.r2254
            dreame.vacuum.r2257o
            dreame.vacuum.r2260
            dreame.vacuum.r2263
            dreame.vacuum.r2273
            dreame.vacuum.r2273a
            dreame.vacuum.r2310
            dreame.vacuum.r2310a
            dreame.vacuum.r2310b
            dreame.vacuum.r2310d
            dreame.vacuum.r2310e
            dreame.vacuum.r2310f
            dreame.vacuum.r2310g
            dreame.vacuum.r2312
            dreame.vacuum.r2312a
            dreame.vacuum.r2313
            dreame.vacuum.r2316
            dreame.vacuum.r2316p
            dreame.vacuum.r2317
            dreame.vacuum.r2322
            dreame.vacuum.r2328
            dreame.vacuum.r2332
            dreame.vacuum.r2338
            dreame.vacuum.r2338a
            dreame.vacuum.r2338h
            dreame.vacuum.r2345a
            dreame.vacuum.r2345h
            dreame.vacuum.r2350
            dreame.vacuum.r2355
            dreame.vacuum.r2360
            dreame.vacuum.r2360w
            dreame.vacuum.r2361a
            dreame.vacuum.r2363
            dreame.vacuum.r2363a
            dreame.vacuum.r2363n
            dreame.vacuum.r2364
            dreame.vacuum.r2364a
            dreame.vacuum.r2367
            dreame.vacuum.r2375
            dreame.vacuum.r2377
            dreame.vacuum.r2380
            dreame.vacuum.r2380r
            dreame.vacuum.r2382a
            dreame.vacuum.r2382k
            dreame.vacuum.r2382r
            dreame.vacuum.r2383a
            dreame.vacuum.r2383k
            dreame.vacuum.r2385
            dreame.vacuum.r2385a
            dreame.vacuum.r2386
            dreame.vacuum.r2388
            dreame.vacuum.r2394a
            dreame.vacuum.r2394f
            dreame.vacuum.r2394j
            dreame.vacuum.r2394k
            dreame.vacuum.r2394l
            dreame.vacuum.r2394s
            dreame.vacuum.r2394u
            dreame.vacuum.r2398
            dreame.vacuum.r2401
            dreame.vacuum.r2401a
            dreame.vacuum.r2401h
            dreame.vacuum.r2401u
            dreame.vacuum.r2412
            dreame.vacuum.r2416
            dreame.vacuum.r2416a
            dreame.vacuum.r2416c
            dreame.vacuum.r2416f
            dreame.vacuum.r2416h
            dreame.vacuum.r2416n
            dreame.vacuum.r2421
            dreame.vacuum.r2422
            dreame.vacuum.r2422a
            dreame.vacuum.r2422b
            dreame.vacuum.r2423
            dreame.vacuum.r2423a
            dreame.vacuum.r2424
            dreame.vacuum.r2426
            dreame.vacuum.r2427
            dreame.vacuum.r2427a
            dreame.vacuum.r2427c
            dreame.vacuum.r2427r
            dreame.vacuum.r2430a
            dreame.vacuum.r2430u
            dreame.vacuum.r2432
            dreame.vacuum.r2432b
            dreame.vacuum.r2435
            dreame.vacuum.r2437
            dreame.vacuum.r2438a
            dreame.vacuum.r2438b
            dreame.vacuum.r2438i
            dreame.vacuum.r2438r
            dreame.vacuum.r2440
            dreame.vacuum.r2441
            dreame.vacuum.r2443
            dreame.vacuum.r24495
            dreame.vacuum.r2449a
            dreame.vacuum.r2449b
            dreame.vacuum.r2449k
            dreame.vacuum.r2450m
            dreame.vacuum.r2455
            dreame.vacuum.r2458a
            dreame.vacuum.r2458h
            dreame.vacuum.r2459a
            dreame.vacuum.r2459h
            dreame.vacuum.r2459k
            dreame.vacuum.r2462
            dreame.vacuum.r2462a
            dreame.vacuum.r2465a
            dreame.vacuum.r2465h
            dreame.vacuum.r2467
            dreame.vacuum.r2469a
            dreame.vacuum.r2469x
            dreame.vacuum.r2471
            dreame.vacuum.r2473
            dreame.vacuum.r2473s
            dreame.vacuum.r2475a
            dreame.vacuum.r2475h
            dreame.vacuum.r2475t
            dreame.vacuum.r2483
            dreame.vacuum.r2485
            dreame.vacuum.r2487
            dreame.vacuum.r2488
            dreame.vacuum.r2489
            dreame.vacuum.r2489a
            dreame.vacuum.r2489b
            dreame.vacuum.r2489c
            dreame.vacuum.r2489e
            dreame.vacuum.r2489f
            dreame.vacuum.r2489h
            dreame.vacuum.r2489j
            dreame.vacuum.r2489k
            dreame.vacuum.r2489l
            dreame.vacuum.r2489q
            dreame.vacuum.r2489s
            dreame.vacuum.r2489t
            dreame.vacuum.r2489u
            dreame.vacuum.r2489z
            dreame.vacuum.r2491
            dreame.vacuum.r2491a
            dreame.vacuum.r2492a
            dreame.vacuum.r2492b
            dreame.vacuum.r2492j
            dreame.vacuum.r2493
            dreame.vacuum.r2495
            dreame.vacuum.r2501
            dreame.vacuum.r2501p
            dreame.vacuum.r2502
            dreame.vacuum.r2504
            dreame.vacuum.r2505
            dreame.vacuum.r2505z
            dreame.vacuum.r2507
            dreame.vacuum.r2508
            dreame.vacuum.r2513
            dreame.vacuum.r2513a
            dreame.vacuum.r2513h
            dreame.vacuum.r2515
            dreame.vacuum.r2518
            dreame.vacuum.r2518f
            dreame.vacuum.r2518p
            dreame.vacuum.r2519a
            dreame.vacuum.r2520
            dreame.vacuum.r2525a
            dreame.vacuum.r2525e
            dreame.vacuum.r2525h
            dreame.vacuum.r2527
            dreame.vacuum.r2527a
            dreame.vacuum.r2527b
            dreame.vacuum.r2527g
            dreame.vacuum.r2527h
            dreame.vacuum.r2527j
            dreame.vacuum.r2527q
            dreame.vacuum.r2527t
            dreame.vacuum.r2527u
            dreame.vacuum.r2531
            dreame.vacuum.r2532a
            dreame.vacuum.r2532d
            dreame.vacuum.r2532h
            dreame.vacuum.r2532v
            dreame.vacuum.r2532w
            dreame.vacuum.r2532z
            dreame.vacuum.r2538a
            dreame.vacuum.r2538z
            dreame.vacuum.r2548
            dreame.vacuum.r2551a
            dreame.vacuum.r2551h
            dreame.vacuum.r2553
            dreame.vacuum.r2560
            dreame.vacuum.r2562a
            dreame.vacuum.r2562b
            dreame.vacuum.r2562c
            dreame.vacuum.r2562h
            dreame.vacuum.r2562k
            dreame.vacuum.r2562s
            dreame.vacuum.r2562t
            dreame.vacuum.r2562u
            dreame.vacuum.r2563b
            dreame.vacuum.r2563v
            dreame.vacuum.r2564b
            dreame.vacuum.r2564s
            dreame.vacuum.r2564z
            dreame.vacuum.r2565a
            dreame.vacuum.r2565v
            dreame.vacuum.r2566a
            dreame.vacuum.r2566h
            dreame.vacuum.r2567a
            dreame.vacuum.r2569c
            dreame.vacuum.r2571
            dreame.vacuum.r2572
            dreame.vacuum.r2573
            dreame.vacuum.r2574
            dreame.vacuum.r2575
            dreame.vacuum.r2576
            dreame.vacuum.r25799
            dreame.vacuum.r2579a
            dreame.vacuum.r2579c
            dreame.vacuum.r2579h
            dreame.vacuum.r2579k
            dreame.vacuum.r2580
            dreame.vacuum.r2581
            dreame.vacuum.r2582a
            dreame.vacuum.r2582c
            dreame.vacuum.r2582h
            dreame.vacuum.r2582k
            dreame.vacuum.r2584g
            dreame.vacuum.r500a
            dreame.vacuum.r5016
            dreame.vacuum.r501h
            dreame.vacuum.r5039a
            dreame.vacuum.r50485
            dreame.vacuum.r5048a
            dreame.vacuum.r5048h
            dreame.vacuum.r5089b
            dreame.vacuum.r510a
            dreame.vacuum.r5117
            dreame.vacuum.r5345b
            dreame.vacuum.r6001a
            dreame.vacuum.r9301
            dreame.vacuum.r9302
            dreame.vacuum.r9304
            dreame.vacuum.r9305
            dreame.vacuum.r9309a
            dreame.vacuum.r9311
            dreame.vacuum.r9312
            dreame.vacuum.r9316a
            dreame.vacuum.r9316h
            dreame.vacuum.r9316k
            dreame.vacuum.r9317a
            dreame.vacuum.r9401
            dreame.vacuum.r9406
            dreame.vacuum.r9408
            dreame.vacuum.r9416d
            dreame.vacuum.r9419
            dreame.vacuum.r9419a
            dreame.vacuum.r9419e
            dreame.vacuum.r9419h
            dreame.vacuum.r9419t
            dreame.vacuum.r9420
            dreame.vacuum.r9421
            dreame.vacuum.r9421t
            dreame.vacuum.r9422
            dreame.vacuum.r9425
            dreame.vacuum.r9426
            dreame.vacuum.r9426x
            dreame.vacuum.r9427h
            dreame.vacuum.r9428
            dreame.vacuum.r9430
            dreame.vacuum.r9434
            dreame.vacuum.r9434h
            dreame.vacuum.r9434j
            dreame.vacuum.r9434l
            dreame.vacuum.r9434v
            dreame.vacuum.r9441
            dreame.vacuum.r9445a
            dreame.vacuum.r9445d
            dreame.vacuum.r9445g
            dreame.vacuum.r9446a
            dreame.vacuum.r9446b
            dreame.vacuum.r9446c
            dreame.vacuum.r9446h
            dreame.vacuum.r9446j
            dreame.vacuum.r9446k
            dreame.vacuum.r9455
            dreame.vacuum.r9455z
            dreame.vacuum.r9461
            dreame.vacuum.r9471
            dreame.vacuum.r9471z
            dreame.vacuum.r9476
            dreame.vacuum.r9477
            dreame.vacuum.r9478
            dreame.vacuum.r9479
            dreame.vacuum.r9483
            dreame.vacuum.r9486
            dreame.vacuum.r9486z
            dreame.vacuum.r9487
            dreame.vacuum.r9488
            dreame.vacuum.r9489
            dreame.vacuum.r9490
            dreame.vacuum.r9491
            dreame.vacuum.r9493a
            dreame.vacuum.r9493c
            dreame.vacuum.r9493h
            dreame.vacuum.r9498
            dreame.vacuum.r9504a
            dreame.vacuum.r9506
            dreame.vacuum.r9507b
            dreame.vacuum.r9516
            dreame.vacuum.r9517
            dreame.vacuum.r9518
            dreame.vacuum.r9519
            dreame.vacuum.r9523a
            dreame.vacuum.r9523b
            dreame.vacuum.r9523c
            dreame.vacuum.r9523h
            dreame.vacuum.r9523k
            dreame.vacuum.r9524a
            dreame.vacuum.r9524b
            dreame.vacuum.r9524c
            dreame.vacuum.r9524h
            dreame.vacuum.r9524k
            dreame.vacuum.r95285
            dreame.vacuum.r9528a
            dreame.vacuum.r9528h
            dreame.vacuum.r9533a
            dreame.vacuum.r9533h
            dreame.vacuum.r9533t
            dreame.vacuum.r9535a
            dreame.vacuum.r9535h
            dreame.vacuum.r9540n
            dreame.vacuum.r9542a
            dreame.vacuum.r9542b
            dreame.vacuum.r9542t
            dreame.vacuum.r95475
            dreame.vacuum.r9547a
            dreame.vacuum.r9547c
            dreame.vacuum.r9547h
            dreame.vacuum.r9547k
            dreame.vacuum.r9548
            dreame.vacuum.r9551
                        """.strip().split("\\R")));

    // State-schema capabilities synchronized with Tasshack/dreame-vacuum DEVICE_INFO at commit
    // 8556ef85132c3d73a5288dd00738636392dac633.
    private static final Set<String> OLD_STATE_MODELS = prefixedModels("""
            p2008 p2009 p2027 p2028 p2028a p2029 p2036 p2041 p2041o p2114a p2114o p2140 p2140a p2140o
            p2140p p2140q p2148o p2149o p2150a p2150b p2150o p2156o p2157 p2187 p2259 r2104 r2205 r2209
            r2210 r2211o r2216o r2228 r2228d r2228o r2228z r2232a r2232b r2232c r2232d r2233 r2240 r2243
            r2246 r2247 r2250 r2251a r2251o r2254 r2257o r2260 r2312 r2312a r2322 r2328 r2380 r2380r r2388
            r2458a r2458h r2459a r2459h r2459k r2459r r2463r r2471 r2478r r2478v r2567a r2567r r2569c
            r2569r r2570
            """);

    // Models without the MOP_PAD_LIFTING capability in Tasshack/dreame-vacuum DEVICE_INFO at commit
    // 8556ef85132c3d73a5288dd00738636392dac633. Models with a self-wash base are detected at runtime through 4/25.
    private static final Set<String> NON_LIFTING_MODELS = prefixedModels("""
            p2008 p2009 p2027 p2028 p2028a p2029 p2036 p2041 p2041o p2140 p2140a p2140o p2140p p2140q
            p2148o p2150a p2150b p2150o p2156o p2157 p2187 p2259 r2104 r2205 r2209 r2211o r2240 r2243 r2250
            r2254 r2260 r2312 r2312a r2322 r2328 r2380 r2380r r2388 r2422 r2422a r2422b r2423 r2423a r2438a
            r2438b r2438i r2438r r2458a r2458h r2459a r2459h r2459k r2563b r2563v r2564b r2564s r2564z r2565a
            r2565v r2566a r2566h r2567a r2569c r9523a r9523b r9523c r9523h r9523k r9524a r9524b r9524c r9524h
            r9524k
            """);

    // Models with the MOPPING_AFTER_SWEEPING capability in Tasshack/dreame-vacuum DEVICE_INFO at commit
    // 8556ef85132c3d73a5288dd00738636392dac633. Mop-pad lifting alone is not enough (for example p2114a).
    private static final Set<String> MOPPING_AFTER_SWEEPING_MODELS = prefixedModels("""
            c102cn c102gl d103cn d110ch r2212 r2215 r2235 r2253 r2253b r2253c r2253d r2253m r2253t r2253u r2253w
            r2263 r2273 r2273a r2310 r2310a r2310b r2310d r2310e r2310f r2310g r2313 r2316 r2316p r2317 r2332
            r2338 r2338a r2338h r2345a r2345h r2350 r2355 r2360 r2360w r2361a r2367 r2375 r2377 r2385 r2385a
            r2386 r2394a r2394f r2394j r2394k r2394l r2394s r2394u r2398 r2401 r2401a r2401h r2401u r2412 r2416
            r2416a r2416c r2416f r2416h r2416n r2421 r2424 r2426 r2427 r2427a r2427c r2427r r2430a r2430u r2432
            r2432b r2435 r2437 r2440 r2441 r2443 r24495 r2449a r2449b r2449k r2450m r2455 r2462 r2462a r2465a
            r2465h r2467 r2469a r2469x r2473 r2473s r2475a r2475h r2475t r2483 r2485 r2487 r2488 r2489 r2489a
            r2489b r2489c r2489e r2489f r2489h r2489j r2489k r2489l r2489q r2489s r2489t r2489u r2489z r2491
            r2491a r2492a r2492b r2492j r2493 r2495 r2501 r2501p r2502 r2504 r2505 r2505z r2507 r2508 r2513
            r2513a r2513h r2515 r2518 r2518f r2518p r2519a r2520 r2525a r2525e r2525h r2527 r2527a r2527b r2527g
            r2527h r2527j r2527q r2527t r2527u r2531 r2532a r2532d r2532h r2532v r2532z r2538a r2538z r2548
            r2551a r2551h r2553 r2560 r2562a r2562b r2562c r2562h r2562k r2562s r2562t r2562u r2571 r2572 r2573
            r2574 r2575 r2576 r25799 r2579a r2579c r2579h r2579k r2580 r2581 r2582a r2582c r2582h r2582k r2584g
            r500a r5016 r501h r5039a r5089b r510a r5117 r6001a r9301 r9302 r9304 r9305 r9309a r9311 r9312 r9316a
            r9316h r9316k r9317a r9401 r9406 r9408 r9416d r9419 r9419a r9419e r9419h r9419t r9420 r9421 r9421t
            r9422 r9425 r9426 r9426x r9427h r9428 r9430 r9434 r9434h r9434j r9434l r9434v r9441 r9445a r9445d
            r9445g r9446a r9446c r9446h r9446k r9455 r9455z r9461 r9471 r9471z r9476 r9477 r9478 r9479 r9483
            r9486 r9486z r9487 r9488 r9489 r9490 r9491 r9493a r9493c r9493h r9498 r9504a r9506 r9507b r9516
            r9517 r9518 r9519 r95285 r9528a r9528h r9533a r9533h r9533t r9535a r9535h r9540n r95475 r9547a
            r9547c r9547h r9547k r9548 r9551
            """);

    private static final Map<String, Integer> MOPPING_AFTER_SWEEPING_MIN_FIRMWARE = Map
            .ofEntries(Map.entry("dreame.vacuum.r2215", 1513), Map.entry("dreame.vacuum.r2235", 1513));

    private static final Map<String, Integer> NEW_STATE_MIN_FIRMWARE = Map.ofEntries(
            Map.entry("dreame.vacuum.r2253", 1051), Map.entry("dreame.vacuum.r2263", 1051),
            Map.entry("dreame.vacuum.r2273", 1051), Map.entry("dreame.vacuum.r2273a", 1051),
            Map.entry("dreame.vacuum.r2313", 1019), Map.entry("dreame.vacuum.r2316", 1019),
            Map.entry("dreame.vacuum.r2316p", 1019), Map.entry("dreame.vacuum.r2317", 1114),
            Map.entry("dreame.vacuum.r2332", 5), Map.entry("dreame.vacuum.r2355", 1019),
            Map.entry("dreame.vacuum.r2360", 1019), Map.entry("dreame.vacuum.r2360w", 1019),
            Map.entry("dreame.vacuum.r2367", 5), Map.entry("dreame.vacuum.r2386", 1114),
            Map.entry("dreame.vacuum.r2398", 1019), Map.entry("dreame.vacuum.r2421", 1019));

    private DreameVacuumCapabilities() {
    }

    public static boolean isSupported(DreameDevice device) {
        return isSupported(device.model());
    }

    public static boolean isSupported(String model) {
        return SUPPORTED_MODELS.contains(model);
    }

    public static boolean usesNewStateSchema(DreameDevice device) {
        String model = device.model();
        if (OLD_STATE_MODELS.contains(model)) {
            return false;
        }
        Integer minimum = NEW_STATE_MIN_FIRMWARE.get(model);
        return minimum == null || firmwareBuild(device.version()) >= minimum;
    }

    /**
     * Mopping after sweeping (cleaning mode 3): the robot sweeps first with lifted mop pads, then mops. Unknown or
     * unparsable firmware builds count as too old for models that need a minimum build.
     */
    public static boolean supportsMoppingAfterSweeping(DreameDevice device) {
        String model = device.model();
        if (!MOPPING_AFTER_SWEEPING_MODELS.contains(model)) {
            return false;
        }
        Integer minimum = MOPPING_AFTER_SWEEPING_MIN_FIRMWARE.get(model);
        return minimum == null || firmwareBuild(device.version()) >= minimum;
    }

    public static boolean usesReversedCleaningMode(DreameDevice device, boolean selfWashBase) {
        return selfWashBase || !NON_LIFTING_MODELS.contains(device.model());
    }

    private static Set<String> prefixedModels(String models) {
        Set<String> result = new HashSet<>();
        for (String model : models.strip().split("\\s+")) {
            result.add("dreame.vacuum." + model);
        }
        return Set.copyOf(result);
    }

    private static int firmwareBuild(String version) {
        int separator = version.lastIndexOf('_');
        String build = separator >= 0 ? version.substring(separator + 1) : version;
        try {
            return Integer.parseInt(build);
        } catch (NumberFormatException e) {
            return 1;
        }
    }
}
