/*
 * Copyright (c) 2022, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * The Universal Permissive License (UPL), Version 1.0
 *
 * Subject to the condition set forth below, permission is hereby granted to any
 * person obtaining a copy of this software, associated documentation and/or
 * data (collectively the "Software"), free of charge and under any and all
 * copyright rights in the Software, and any and all patent rights owned or
 * freely licensable by each licensor hereunder covering either (i) the
 * unmodified Software as contributed to or provided by such licensor, or (ii)
 * the Larger Works (as defined below), to deal in both
 *
 * (a) the Software, and
 *
 * (b) any piece of software and/or hardware listed in the lrgrwrks.txt file if
 * one is included with the Software each a "Larger Work" to which the Software
 * is contributed by such licensors),
 *
 * without restriction, including without limitation the rights to copy, create
 * derivative works of, display, perform, and distribute the Software and make,
 * use, sell, offer for sale, import, export, have made, and have sold the
 * Software and the Larger Work(s), and to sublicense the foregoing rights on
 * either these or other terms.
 *
 * This license is subject to the following condition:
 *
 * The above copyright notice and either this complete permission notice or at a
 * minimum a reference to the UPL must be included in all copies or substantial
 * portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.oracle.truffle.js.test.runtime;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.time.zone.ZoneRulesProvider;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;

/**
 * Simple implementation of {@code ZoneRulesProvider} for testing purposes. The data provided by
 * this implementation have nothing to do with the real tzdb data.
 */
public class SimpleZoneRulesProvider extends ZoneRulesProvider {

    static final String VARIABLE_OFFSET_ZONE_ID = "Test/VariableOffset";
    static final String NON_TEMPORAL_ZONE_ID = "Test~FixedOffset";

    @Override
    protected Set<String> provideZoneIds() {
        Set<String> zoneIds = new HashSet<>(Arrays.asList(TimeZone.getAvailableIDs()));
        zoneIds.remove("Europe/Kyiv");
        zoneIds.remove("Europe/Paris");
        zoneIds.add(VARIABLE_OFFSET_ZONE_ID);
        zoneIds.add(NON_TEMPORAL_ZONE_ID);
        return zoneIds;
    }

    @Override
    protected ZoneRules provideRules(String zoneId, boolean forCaching) {
        ZoneOffset offset = ZoneOffset.ofHours(7);
        if (VARIABLE_OFFSET_ZONE_ID.equals(zoneId)) {
            ZoneOffsetTransition transition = ZoneOffsetTransition.of(LocalDateTime.of(2000, 1, 1, 0, 0), offset, ZoneOffset.ofHours(8));
            return ZoneRules.of(offset, offset, List.of(), List.of(transition), List.of());
        }
        return ZoneRules.of(offset);
    }

    @Override
    protected NavigableMap<String, ZoneRules> provideVersions(String zoneId) {
        NavigableMap<String, ZoneRules> map = new TreeMap<>();
        map.put("theOnlyVersion", provideRules(zoneId, false));
        return map;
    }

}
