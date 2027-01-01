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
    // Dreame and MOVA model identifiers also sourced from https://dv.tasshack.com/guide/more/supported-devices.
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
            dreame.vacuum.r2235a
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
            dreame.vacuum.r23646
            dreame.vacuum.r2364a
            dreame.vacuum.r2367
            dreame.vacuum.r2375
            dreame.vacuum.r2377
            dreame.vacuum.r2380
            dreame.vacuum.r2380r
            dreame.vacuum.r2382a
            dreame.vacuum.r2382k
            dreame.vacuum.r2382r
            dreame.vacuum.r2383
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
            dreame.vacuum.r24162
            dreame.vacuum.r2416a
            dreame.vacuum.r2416c
            dreame.vacuum.r2416f
            dreame.vacuum.r2416h
            dreame.vacuum.r2416n
            dreame.vacuum.r2421
            dreame.vacuum.r2422
            dreame.vacuum.r2422a
            dreame.vacuum.r2422b
            dreame.vacuum.r2422c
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
            dreame.vacuum.r2459r
            dreame.vacuum.r2462
            dreame.vacuum.r2462a
            dreame.vacuum.r2463r
            dreame.vacuum.r2465a
            dreame.vacuum.r2465b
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
            dreame.vacuum.r2478r
            dreame.vacuum.r2478v
            dreame.vacuum.r2483
            dreame.vacuum.r2485
            dreame.vacuum.r2487
            dreame.vacuum.r2488
            dreame.vacuum.r2489
            dreame.vacuum.r24896
            dreame.vacuum.r24898
            dreame.vacuum.r2489a
            dreame.vacuum.r2489b
            dreame.vacuum.r2489c
            dreame.vacuum.r2489d
            dreame.vacuum.r2489e
            dreame.vacuum.r2489f
            dreame.vacuum.r2489h
            dreame.vacuum.r2489j
            dreame.vacuum.r2489k
            dreame.vacuum.r2489l
            dreame.vacuum.r2489p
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
            dreame.vacuum.r2501l
            dreame.vacuum.r2501p
            dreame.vacuum.r2502
            dreame.vacuum.r2504
            dreame.vacuum.r2505
            dreame.vacuum.r2505z
            dreame.vacuum.r2507
            dreame.vacuum.r2508
            dreame.vacuum.r2513
            dreame.vacuum.r25135
            dreame.vacuum.r2513a
            dreame.vacuum.r2513f
            dreame.vacuum.r2513h
            dreame.vacuum.r2513k
            dreame.vacuum.r2513p
            dreame.vacuum.r2513u
            dreame.vacuum.r2515
            dreame.vacuum.r2518
            dreame.vacuum.r2518a
            dreame.vacuum.r2518f
            dreame.vacuum.r2518j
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
            dreame.vacuum.r25513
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
            dreame.vacuum.r25642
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
            dreame.vacuum.r25856
            dreame.vacuum.r25857
            dreame.vacuum.r25858
            dreame.vacuum.r25859
            dreame.vacuum.r500a
            dreame.vacuum.r500b
            dreame.vacuum.r500b1
            dreame.vacuum.r500c
            dreame.vacuum.r500c1
            dreame.vacuum.r500da
            dreame.vacuum.r500n
            dreame.vacuum.r500vh
            dreame.vacuum.r500vp
            dreame.vacuum.r500xb
            dreame.vacuum.r500yb
            dreame.vacuum.r500yc
            dreame.vacuum.r500ye
            dreame.vacuum.r500yt
            dreame.vacuum.r500za
            dreame.vacuum.r500zc
            dreame.vacuum.r500zh
            dreame.vacuum.r500zk
            dreame.vacuum.r5016
            dreame.vacuum.r501ba
            dreame.vacuum.r501bc
            dreame.vacuum.r501bk
            dreame.vacuum.r501bt
            dreame.vacuum.r501da
            dreame.vacuum.r501h
            dreame.vacuum.r501he
            dreame.vacuum.r501s
            dreame.vacuum.r501st
            dreame.vacuum.r501t
            dreame.vacuum.r501tt
            dreame.vacuum.r501ua
            dreame.vacuum.r501uh
            dreame.vacuum.r501uw
            dreame.vacuum.r501vr
            dreame.vacuum.r501vt
            dreame.vacuum.r501w
            dreame.vacuum.r501wu
            dreame.vacuum.r5020a
            dreame.vacuum.r5021a
            dreame.vacuum.r5021b
            dreame.vacuum.r5021c
            dreame.vacuum.r5021h
            dreame.vacuum.r5021k
            dreame.vacuum.r5021s
            dreame.vacuum.r5021t
            dreame.vacuum.r5021u
            dreame.vacuum.r5022a
            dreame.vacuum.r5023a
            dreame.vacuum.r5023e
            dreame.vacuum.r5024b
            dreame.vacuum.r5024t
            dreame.vacuum.r5025b
            dreame.vacuum.r5025t
            dreame.vacuum.r502ca
            dreame.vacuum.r502k3
            dreame.vacuum.r502ka
            dreame.vacuum.r502ke
            dreame.vacuum.r502la
            dreame.vacuum.r502le
            dreame.vacuum.r502lh
            dreame.vacuum.r502mf
            dreame.vacuum.r502mn
            dreame.vacuum.r502mt
            dreame.vacuum.r502va
            dreame.vacuum.r5039
            dreame.vacuum.r50391
            dreame.vacuum.r50393
            dreame.vacuum.r50395
            dreame.vacuum.r50397
            dreame.vacuum.r50398
            dreame.vacuum.r50399
            dreame.vacuum.r5039a
            dreame.vacuum.r5039e
            dreame.vacuum.r5039f
            dreame.vacuum.r5039h
            dreame.vacuum.r5039r
            dreame.vacuum.r5039w
            dreame.vacuum.r50485
            dreame.vacuum.r5048a
            dreame.vacuum.r5048h
            dreame.vacuum.r5049
            dreame.vacuum.r50573
            dreame.vacuum.r5057a
            dreame.vacuum.r5057k
            dreame.vacuum.r5057r
            dreame.vacuum.r5061
            dreame.vacuum.r5061a
            dreame.vacuum.r5061e
            dreame.vacuum.r50625
            dreame.vacuum.r5062a
            dreame.vacuum.r5062h
            dreame.vacuum.r5062k
            dreame.vacuum.r5064t
            dreame.vacuum.r5064u
            dreame.vacuum.r5082a
            dreame.vacuum.r5082c
            dreame.vacuum.r5085
            dreame.vacuum.r50855
            dreame.vacuum.r5089b
            dreame.vacuum.r5089u
            dreame.vacuum.r5090a
            dreame.vacuum.r5099
            dreame.vacuum.r5099a
            dreame.vacuum.r5099e
            dreame.vacuum.r5099g
            dreame.vacuum.r5099h
            dreame.vacuum.r5099k
            dreame.vacuum.r5104h
            dreame.vacuum.r5109f
            dreame.vacuum.r510a
            dreame.vacuum.r510b
            dreame.vacuum.r510b1
            dreame.vacuum.r510c
            dreame.vacuum.r510c1
            dreame.vacuum.r510n
            dreame.vacuum.r5117
            dreame.vacuum.r512g
            dreame.vacuum.r5139
            dreame.vacuum.r51395
            dreame.vacuum.r5149
            dreame.vacuum.r5185
            dreame.vacuum.r51855
            dreame.vacuum.r5189j
            dreame.vacuum.r5189u
            dreame.vacuum.r520b
            dreame.vacuum.r520b1
            dreame.vacuum.r520c
            dreame.vacuum.r520c1
            dreame.vacuum.r520n
            dreame.vacuum.r522kf
            dreame.vacuum.r5239f
            dreame.vacuum.r5299
            dreame.vacuum.r530jb
            dreame.vacuum.r530ua
            dreame.vacuum.r53148
            dreame.vacuum.r5314a
            dreame.vacuum.r5314s
            dreame.vacuum.r5314z
            dreame.vacuum.r531ra
            dreame.vacuum.r531rh
            dreame.vacuum.r53456
            dreame.vacuum.r5345b
            dreame.vacuum.r5345e
            dreame.vacuum.r540ga
            dreame.vacuum.r540jb
            dreame.vacuum.r540tb
            dreame.vacuum.r54125
            dreame.vacuum.r5412a
            dreame.vacuum.r5412v
            dreame.vacuum.r54136
            dreame.vacuum.r5413a
            dreame.vacuum.r5413v
            dreame.vacuum.r542q
            dreame.vacuum.r6001a
            dreame.vacuum.r6011
            dreame.vacuum.r6012
            dreame.vacuum.r6015a
            dreame.vacuum.r6016
            dreame.vacuum.r6017b
            dreame.vacuum.r6017q
            dreame.vacuum.r6018a
            dreame.vacuum.r6018c
            dreame.vacuum.r6047a
            dreame.vacuum.r60u2k
            dreame.vacuum.r6101h
            dreame.vacuum.r6111
            dreame.vacuum.r6112
            dreame.vacuum.r6116
            dreame.vacuum.r6117j
            dreame.vacuum.r6216
            dreame.vacuum.r63013
            dreame.vacuum.r63014
            dreame.vacuum.r63015
            dreame.vacuum.r63017
            dreame.vacuum.r6301a
            dreame.vacuum.r6301h
            dreame.vacuum.r6301r
            dreame.vacuum.r6301t
            dreame.vacuum.r6301v
            dreame.vacuum.r64015
            dreame.vacuum.r64017
            dreame.vacuum.r64018
            dreame.vacuum.r6401c
            dreame.vacuum.r6401k
            dreame.vacuum.r6401r
            dreame.vacuum.r6401v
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
            dreame.vacuum.r94345
            dreame.vacuum.r94346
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
            dreame.vacuum.r9508b
            dreame.vacuum.r9513
            dreame.vacuum.r9515a
            dreame.vacuum.r9515e
            dreame.vacuum.r9516
            dreame.vacuum.r9517
            dreame.vacuum.r9518
            dreame.vacuum.r9519
            dreame.vacuum.r95239
            dreame.vacuum.r9523a
            dreame.vacuum.r9523b
            dreame.vacuum.r9523c
            dreame.vacuum.r9523h
            dreame.vacuum.r9523k
            dreame.vacuum.r9523t
            dreame.vacuum.r9523u
            dreame.vacuum.r95249
            dreame.vacuum.r9524a
            dreame.vacuum.r9524b
            dreame.vacuum.r9524c
            dreame.vacuum.r9524h
            dreame.vacuum.r9524j
            dreame.vacuum.r9524k
            dreame.vacuum.r9524m
            dreame.vacuum.r95265
            dreame.vacuum.r95266
            dreame.vacuum.r95267
            dreame.vacuum.r9526a
            dreame.vacuum.r9526c
            dreame.vacuum.r9526h
            dreame.vacuum.r9526k
            dreame.vacuum.r9527
            dreame.vacuum.r95275
            dreame.vacuum.r95276
            dreame.vacuum.r95277
            dreame.vacuum.r95278
            dreame.vacuum.r95279
            dreame.vacuum.r9527a
            dreame.vacuum.r9527f
            dreame.vacuum.r9527v
            dreame.vacuum.r95285
            dreame.vacuum.r9528a
            dreame.vacuum.r9528h
            dreame.vacuum.r9533a
            dreame.vacuum.r9533h
            dreame.vacuum.r9533t
            dreame.vacuum.r9535a
            dreame.vacuum.r9535h
            dreame.vacuum.r9535n
            dreame.vacuum.r9537a
            dreame.vacuum.r9537h
            dreame.vacuum.r95385
            dreame.vacuum.r9538a
            dreame.vacuum.r9538b
            dreame.vacuum.r9538c
            dreame.vacuum.r9538e
            dreame.vacuum.r9538h
            dreame.vacuum.r9538k
            dreame.vacuum.r9538l
            dreame.vacuum.r9538t
            dreame.vacuum.r9538u
            dreame.vacuum.r9540n
            dreame.vacuum.r95425
            dreame.vacuum.r9542a
            dreame.vacuum.r9542b
            dreame.vacuum.r9542h
            dreame.vacuum.r9542t
            dreame.vacuum.r95475
            dreame.vacuum.r95476
            dreame.vacuum.r9547a
            dreame.vacuum.r9547c
            dreame.vacuum.r9547h
            dreame.vacuum.r9547k
            dreame.vacuum.r9548
            dreame.vacuum.r9551
            mova.vacuum.r2430
            mova.vacuum.r2430a
            mova.vacuum.r2430u
            mova.vacuum.r2432b
            mova.vacuum.r2462a
            mova.vacuum.r2475a
            mova.vacuum.r2475h
            mova.vacuum.r2475t
            mova.vacuum.r24916
            mova.vacuum.r2491a
            mova.vacuum.r2519a
            mova.vacuum.r2525a
            mova.vacuum.r2525e
            mova.vacuum.r2525h
            mova.vacuum.r2533h
            mova.vacuum.r2534h
            mova.vacuum.r2535
            mova.vacuum.r2561
            mova.vacuum.r2567a
            mova.vacuum.r2569c
            mova.vacuum.r2570
            mova.vacuum.r2582a
            mova.vacuum.r2582c
            mova.vacuum.r2582h
            mova.vacuum.r2582k
            mova.vacuum.r2587a
            mova.vacuum.r2587h
            mova.vacuum.r2599
            mova.vacuum.r2599h
            mova.vacuum.r2599k
            mova.vacuum.r2599u
            mova.vacuum.r5730
            mova.vacuum.r5730c
            mova.vacuum.r5732a
            mova.vacuum.r5747
            mova.vacuum.r5765h
            mova.vacuum.r5765k
            mova.vacuum.r5765p
            mova.vacuum.r5765q
            mova.vacuum.r5765u
            mova.vacuum.r5766
            mova.vacuum.r5766h
            mova.vacuum.r5766k
            mova.vacuum.r5766q
            mova.vacuum.r5769
            mova.vacuum.r57695
            mova.vacuum.r57698
            mova.vacuum.r5769a
            mova.vacuum.r5769f
            mova.vacuum.r5769g
            mova.vacuum.r5769h
            mova.vacuum.r5769q
            mova.vacuum.r5769t
            mova.vacuum.r5770
            mova.vacuum.r5770a
            mova.vacuum.r5770g
            mova.vacuum.r5770h
            mova.vacuum.r5770q
            mova.vacuum.r5770t
            mova.vacuum.r5871
            mova.vacuum.r58715
            mova.vacuum.r590q
            mova.vacuum.r590qf
            mova.vacuum.r5977a
            mova.vacuum.r5977c
            mova.vacuum.r5977f
            mova.vacuum.r5977g
            mova.vacuum.r5977h
            mova.vacuum.r5977k
            mova.vacuum.r5977t
            mova.vacuum.r5978a
            mova.vacuum.r5978h
            mova.vacuum.r5978q
            mova.vacuum.r59795
            mova.vacuum.r59796
            mova.vacuum.r59797
            mova.vacuum.r59799
            mova.vacuum.r5979a
            mova.vacuum.r5979f
            mova.vacuum.r5979g
            mova.vacuum.r5979h
            mova.vacuum.r5979t
            mova.vacuum.r5979u
            mova.vacuum.r67095
            mova.vacuum.r6709a
            mova.vacuum.r6709c
            mova.vacuum.r6709g
            mova.vacuum.r6709h
            mova.vacuum.r6710a
            mova.vacuum.r6710g
            mova.vacuum.r6710h
            mova.vacuum.r6710t
            mova.vacuum.r9416
            mova.vacuum.r94165
            mova.vacuum.r9416d
            mova.vacuum.r9427
            mova.vacuum.r9427h
            mova.vacuum.r9427x
            mova.vacuum.r9473
            mova.vacuum.r9473e
            mova.vacuum.r9474
            mova.vacuum.r94745
            mova.vacuum.r9480
            mova.vacuum.r9482
            mova.vacuum.r9503
            mova.vacuum.r95046
            mova.vacuum.r95049
            mova.vacuum.r9504a
            mova.vacuum.r95406
            mova.vacuum.r9540a
            mova.vacuum.r9540h
            mova.vacuum.r9540k
            mova.vacuum.r9540n
            mova.vacuum.r9540u
            mova.vacuum.r9543
            mova.vacuum.r9543a
            mova.vacuum.r9543b
            mova.vacuum.r95445
            mova.vacuum.r9544a
            mova.vacuum.r9544b
            mova.vacuum.r9544t
            mova.vacuum.r9549
                        """.strip().split("\\R")));

    // Model capabilities from Tasshack/dreame-vacuum DEVICE_INFO at commit
    // fb5d3754fa1cef4247f6506cae5dd6731cbf0477. The reference looks up both Dreame and MOVA by model suffix.
    private static final Set<String> OLD_STATE_MODELS = Set.copyOf(Arrays.asList("""
            p2008 p2009 p2027 p2028 p2028a p2029 p2036 p2041 p2041o p2114a p2114o p2140 p2140a p2140o p2140p
            p2140q p2148o p2149o p2150a p2150b p2150o p2156o p2157 p2187 p2259 r2104 r2205 r2209 r2210 r2211o
            r2216o r2228 r2228d r2228o r2228z r2232a r2232b r2232c r2232d r2233 r2240 r2243 r2246 r2247 r2250
            r2251a r2251o r2254 r2257o r2260 r2312 r2312a r2322 r2328 r2380 r2380r r2388 r2458a r2458h r2459a
            r2459h r2459k r2459r r2463r r2471 r2478r r2478v r2567a r2569c r2570
            """.strip().split("\\s+")));

    // Neither MOP_PAD_LIFTING nor MOP_PAD_LIFTING_PLUS is present for these models.
    // The existing runtime fallback still detects a self-wash base through property 4/25.
    private static final Set<String> NON_LIFTING_MODELS = Set.copyOf(Arrays.asList("""
            p2008 p2009 p2027 p2028 p2028a p2029 p2036 p2041 p2041o p2140 p2140a p2140o p2140p p2140q p2148o
            p2150a p2150b p2150o p2156o p2157 p2187 p2259 r2104 r2205 r2209 r2211o r2240 r2243 r2250 r2254 r2260
            r2312 r2312a r2322 r2328 r2380 r2380r r2388 r2422 r2422a r2422b r2422c r2423 r2423a r2438a r2438b
            r2438i r2438r r2458a r2458h r2459a r2459h r2459k r2459r r2463r r2478r r2478v r2563b r2563v r25642
            r2564b r2564s r2564z r2565a r2565v r2566a r2566h r2567a r2569c r2570 r53148 r5314a r5314s r5314z
            r531ra r531rh r54125 r5412a r5412v r54136 r5413a r5413v r63013 r63014 r63015 r63017 r6301a r6301h
            r6301r r6301t r6301v r64015 r64017 r64018 r6401c r6401k r6401r r6401v r95239 r9523a r9523b r9523c
            r9523h r9523k r9523t r9523u r95249 r9524a r9524b r9524c r9524h r9524j r9524k r9524m r95265 r95266
            r95267 r9526a r9526c r9526h r9526k r9527 r95275 r95276 r95277 r95278 r95279 r9527a r9527f r9527v
            r9537a r9537h
            """.strip().split("\\s+")));

    private static final Map<String, Integer> NEW_STATE_MIN_FIRMWARE = Map.ofEntries(Map.entry("r2253", 1051),
            Map.entry("r2263", 1051), Map.entry("r2273", 1051), Map.entry("r2273a", 1051), Map.entry("r2313", 1019),
            Map.entry("r2316", 1019), Map.entry("r2316p", 1019), Map.entry("r2317", 1114), Map.entry("r2332", 5),
            Map.entry("r2355", 1019), Map.entry("r2360", 1019), Map.entry("r2360w", 1019), Map.entry("r2367", 5),
            Map.entry("r2386", 1114), Map.entry("r2398", 1019), Map.entry("r2421", 1019));

    // Models with the MOPPING_AFTER_SWEEPING capability in the same DEVICE_INFO.
    // Mop-pad lifting alone is not enough (for example p2114a).
    private static final Set<String> MOPPING_AFTER_SWEEPING_MODELS = Set.copyOf(Arrays.asList("""
            c102cn c102gl d103cn d110ch r2212 r2215 r2235 r2235a r2253 r2253b r2253c r2253d r2253m r2253t r2253u r2253w
            r2263 r2273 r2273a r2310 r2310a r2310b r2310d r2310e r2310f r2310g r2313 r2316 r2316p r2317 r2332 r2338
            r2338a r2338h r2345a r2345h r2350 r2355 r2360 r2360w r2361a r2367 r2375 r2377 r2385 r2385a r2386 r2394a
            r2394f r2394j r2394k r2394l r2394s r2394u r2398 r2401 r2401a r2401h r2401u r2412 r2416 r24162 r2416a r2416c
            r2416f r2416h r2416n r2421 r2424 r2426 r2427 r2427a r2427c r2427r r2430 r2430a r2430u r2432 r2432b r2435
            r2437 r2440 r2441 r2443 r24495 r2449a r2449b r2449k r2450m r2455 r2462 r2462a r2465a r2465b r2465h r2467
            r2469a r2469x r2473 r2473s r2475a r2475h r2475t r2483 r2485 r2487 r2488 r2489 r24896 r24898 r2489a r2489b
            r2489c r2489d r2489e r2489f r2489h r2489j r2489k r2489l r2489p r2489q r2489s r2489t r2489u r2489z r2491
            r24916 r2491a r2492a r2492b r2492j r2493 r2495 r2501 r2501l r2501p r2502 r2504 r2505 r2505z r2507 r2508
            r2513 r25135 r2513a r2513f r2513h r2513k r2513p r2513u r2515 r2518 r2518a r2518f r2518j r2518p r2519a r2520
            r2525a r2525e r2525h r2527 r2527a r2527b r2527g r2527h r2527j r2527q r2527t r2527u r2531 r2532a r2532d
            r2532h r2532v r2532w r2532z r2535 r2538a r2538z r2548 r25513 r2551a r2551h r2553 r2560 r2561 r2562a r2562b
            r2562c r2562h r2562k r2562s r2562t r2562u r2571 r2572 r2573 r2574 r2575 r2576 r25799 r2579a r2579c r2579h
            r2579k r2580 r2581 r2582a r2582c r2582h r2582k r2584g r25856 r25857 r25858 r25859 r2587a r2587h r2599 r2599h
            r2599k r2599u r500a r500b r500b1 r500c r500c1 r500da r500n r500vh r500vp r500xb r500yb r500yc r500ye r500yt
            r500za r500zc r500zh r500zk r5016 r501ba r501bc r501bk r501bt r501da r501h r501he r501s r501st r501t r501tt
            r501ua r501uh r501uw r501vr r501vt r501w r501wu r5020a r5021a r5021b r5021c r5021h r5021k r5021s r5021t
            r5021u r5022a r5023a r5023e r5024b r5024t r5025b r5025t r502ca r502k3 r502ka r502ke r502la r502le r502lh
            r502mf r502mn r502mt r502va r5039 r50391 r50393 r50395 r50397 r50398 r50399 r5039a r5039e r5039f r5039h
            r5039r r5039w r50485 r5048a r5048h r5049 r50573 r5057a r5057k r5057r r5061 r5061a r5061e r50625 r5062a
            r5062h r5062k r5064t r5064u r5082a r5082c r5085 r50855 r5089b r5089u r5090a r5099 r5099a r5099e r5099g
            r5099h r5099k r5104h r5109f r510a r510b r510b1 r510c r510c1 r510n r5117 r512g r5139 r51395 r5149 r5185
            r51855 r5189j r5189u r520b r520b1 r520c r520c1 r520n r522kf r5239f r5299 r542q r5730 r5730c r5732a r5747
            r5765h r5765k r5765p r5765q r5765u r5766 r5766h r5766k r5766q r5769 r57695 r57698 r5769a r5769f r5769g
            r5769h r5769q r5769t r5770 r5770a r5770g r5770h r5770q r5770t r5871 r58715 r590q r590qf r5977a r5977c r5977f
            r5977g r5977h r5977k r5977t r5978a r5978h r5978q r59795 r59796 r59797 r59799 r5979a r5979f r5979g r5979h
            r5979t r5979u r6001a r6011 r6012 r6015a r6016 r6017b r6017q r6018a r6018c r6047a r60u2k r6101h r6111 r6112
            r6116 r6117j r6216 r67095 r6709a r6709c r6709g r6709h r6710a r6710g r6710h r6710t r9301 r9302 r9304 r9305
            r9309a r9311 r9312 r9316a r9316h r9316k r9317a r9401 r9406 r9408 r9416 r94165 r9416d r9419 r9419a r9419e
            r9419h r9419t r9420 r9421 r9421t r9422 r9425 r9426 r9426x r9427 r9427h r9427x r9428 r9430 r9434 r94345
            r94346 r9434h r9434j r9434l r9434v r9441 r9445a r9445d r9445g r9446a r9446b r9446c r9446h r9446j r9446k
            r9455 r9455z r9461 r9471 r9471z r9473 r9473e r9474 r94745 r9476 r9477 r9478 r9479 r9480 r9482 r9483 r9486
            r9486z r9487 r9488 r9489 r9490 r9491 r9493a r9493c r9493h r9498 r9503 r95046 r95049 r9504a r9506 r9507b
            r9508b r9513 r9515a r9515e r9516 r9517 r9518 r9519 r95285 r9528a r9528h r9533a r9533h r9533t r9535a r9535h
            r9535n r95385 r9538a r9538b r9538c r9538e r9538h r9538k r9538l r9538t r9538u r95406 r9540a r9540h r9540k
            r9540n r9540u r9543 r9543a r9543b r95445 r9544a r9544b r9544t r95475 r95476 r9547a r9547c r9547h r9547k
            r9548 r9549 r9551
            """.strip().split("\\s+")));

    private static final Map<String, Integer> MOPPING_AFTER_SWEEPING_MIN_FIRMWARE = Map.of("r2215", 1513, "r2235", 1513,
            "r2235a", 1513);

    private DreameVacuumCapabilities() {
    }

    public static boolean isSupported(DreameDevice device) {
        return isSupported(device.model());
    }

    public static boolean isSupported(String model) {
        return SUPPORTED_MODELS.contains(model);
    }

    public static boolean usesNewStateSchema(DreameDevice device) {
        String model = modelSuffix(device);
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
        String model = modelSuffix(device);
        if (!MOPPING_AFTER_SWEEPING_MODELS.contains(model)) {
            return false;
        }
        Integer minimum = MOPPING_AFTER_SWEEPING_MIN_FIRMWARE.get(model);
        return minimum == null || firmwareBuild(device.version()) >= minimum;
    }

    public static boolean usesReversedCleaningMode(DreameDevice device, boolean selfWashBase) {
        return selfWashBase || !NON_LIFTING_MODELS.contains(modelSuffix(device));
    }

    private static String modelSuffix(DreameDevice device) {
        String model = device.model();
        return model.substring(model.lastIndexOf('.') + 1);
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
