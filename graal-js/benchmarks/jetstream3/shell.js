/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */

// Load before upstream cli.js on both shells. Intercept driver loading once to
// apply upstream bug fixes, then configure iteration floors and optional profiling.
const shellLoad = load;
globalThis.load = function(path) {
    if (path === "./utils/params.js" && globalThis.JetStreamParamsSource) {
        // params.js consumes its map. cli.js still needs its own flags for --dump-test-list.
        // Fixed on upstream main, but absent from the pinned JetStream3.0 branch:
        // https://github.com/WebKit/JetStream/commit/cf1ab5ed91cb4514ebeb31004215e4c1d6d300e5
        globalThis.JetStreamParamsSource = new Map(JetStreamParamsSource);
    }
    if (path !== "./JetStreamDriver.js") {
        return shellLoad(path);
    }
    globalThis.load = shellLoad;
    const driver = read(path);
    // Equal timings must compare as zero so Worst selects the slowest samples.
    // https://github.com/WebKit/JetStream/pull/338
    const sort = "results.sort((a, b) => a < b ? 1 : -1);";
    if (!driver.includes(sort)) {
        throw new Error("Recheck the timing comparator for this JetStream revision");
    }
    const source = driver.replace(sort, "results.sort((a, b) => b - a);");
    // Script evaluation keeps the driver's lexical bindings visible to cli.js.
    Realm.eval(Realm.current(), source);

    const profile = typeof jetStreamProfile !== "undefined" && jetStreamProfile;
    const floors = typeof jetStreamIterationFloors === "undefined" ? {} : jetStreamIterationFloors;
    if (!profile && !Object.keys(floors).length) {
        return;
    }

    // Apply floors and profile repeated operations within each grouped workload.
    // Single-shot workloads and legacy Wasm/WSL phase timers keep their execution model.
    const series = {};
    for (const parent of JetStream.benchmarks) {
        series[parent.name] = {};
        for (const bench of parent.benchmarks || [parent]) {
            if (bench instanceof DefaultBenchmark && bench.iterations > 1) {
                const floor = floors[parent.name] ?? floors["*"] ?? bench.iterations;
                bench.iterations = Math.max(bench.iterations, floor);
                if (!profile) {
                    continue;
                }
                series[parent.name][bench.name] = [];
                const process = bench.processResults;
                bench.processResults = function(results) {
                    process.call(this, results);
                    // Our --custom-post-iteration-code hook records raw start/end
                    // times in timeline. Keep these per component for the trailing mean.
                    series[parent.name][bench.name] = Array.from(results.timeline, ([start, end]) => [start, end - start]);
                };
            }
        }
    }
    if (!profile) {
        return;
    }
    const dump = JetStream.dumpJSONResultsIfNeeded;
    JetStream.dumpJSONResultsIfNeeded = function() {
        dump.call(this);
        // Preserve upstream JSON and emit the additional samples on a separate line.
        print("JetStreamSamples " + JSON.stringify(series));
    };
};
