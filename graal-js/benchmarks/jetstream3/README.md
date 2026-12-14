<!-- Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved. -->

# JetStream 3 on GraalJS, GraalWasm and V8

Run these commands from the `graal-js` suite directory. The mx `jetstream3` suite discovers the 75 default shell workloads through the pinned JetStream 3.0 `cli.js --dump-test-list`. This includes all 12 default Wasm workloads. The two browser Worker workloads, `bomb-workers` and `segmentation`, require the browser profile. The first run downloads and verifies the benchmark archive. [Upstream default selection](https://github.com/WebKit/JetStream/blob/06785cf861ac44855f168cbbe829278c2802e6de/JetStreamDriver.js#L3257-L3269) · [Benchmark descriptions](https://browserbench.org/JetStream3.0/in-depth.html)

## Run the upstream benchmark

```bash
mx --env ce-js-bench build --dependencies=GRAALJS_NATIVE_STANDALONE
native=(--js=graal-js --js-config=default --jvm=js-standalone --jvm-config=native)
mx --env ce-js-bench benchmark --tracker=rsspercentiles --results-file jetstream3.json 'jetstream3:*' -- "${native[@]}"
```

The wildcard starts each workload in a fresh shell. mx records its official dimensionless score as `throughput` (unit `#`) and its named phase times as `latency` in milliseconds. For ordinary iterative workloads, upstream `Average` is the mean of **all iterations after the first**, including any compilation during those iterations. The CLI JSON contains aggregates. It omits the ordered samples, their start times and process memory. [Pinned scoring code](https://github.com/WebKit/JetStream/blob/06785cf861ac44855f168cbbe829278c2802e6de/JetStreamDriver.js#L1490-L1529)

## Run workloads in separate processes

Add `--single-realm` to the suite arguments (after the second `--`) with a GraalJS standalone or V8. Each engine runs the pinned CLI as coordinator and executes each component in the main realm of a fresh process of that same engine. Select `--js-config=interpreter` and `--iteration-count 2 --worst-case-count 1` for GraalJS interpreter measurements.

```bash
workloads='jetstream3:*[richards,Sunspider,8bitbench-wasm]'
profile=(--single-realm --profile --min-iterations-file benchmarks/jetstream3/ci-min-iterations.json)
mx --env ce-js-bench benchmark --tracker=rsspercentiles --results-file graaljs.json \
    "$workloads" -- "${native[@]}" -- "${profile[@]}"
mx --env ce-js-bench benchmark --tracker=rsspercentiles --results-file v8.json \
    "$workloads" -- --js=v8 --js-config=default -- "${profile[@]}"
```

mx applies [the JetStream 3.0 patch](jetstream-3.0.patch) to a private build directory keyed by archive and patch digests. It carries the existing [CLI parameter-map fix](https://github.com/WebKit/JetStream/commit/cf1ab5ed91cb4514ebeb31004215e4c1d6d300e5) and [Worst comparator fix](https://github.com/WebKit/JetStream/pull/338) for this release. All engines receive measurement settings as CLI arguments. With process isolation, mx passes the resolved workload command to the coordinator as a JSON argument vector (`--child-command`) and provides a private directory (`--workload-launcher-dir`). At `ShellScripts.run`, the coordinator serializes the ordered scripts, generated timing loop and validator, and preload descriptors. GraalJS uses `$EXEC` to send this request on stdin. V8's `os.system` takes an argument vector and the child reads the request from a UTF-8 file. Both engines start the [workload shell](component.js) directly or through the mx RSS poller. Only the coordinator enables its engine's process-spawning option.

The Babylon.js scene workloads dispose the previous engine between iterations. Both the scene and startup workloads give Babylon’s deferred callbacks a turn before JetStream times the next iteration. [Upstream Babylon.js fixes](https://github.com/WebKit/JetStream/pull/340)

The workload reads ordinary preloads from the pinned archive and receives the decompressed bytes for compressed preloads. GraalJS evaluates each source as a separate script with `load({name, script})` in the process’s main realm. V8 uses `Realm.eval(Realm.current(), source)` there. Top-level declarations persist across scripts and relative imports resolve from the release directory. The coordinator checks the exit status and the single result record before passing timings to JetStream for scoring and group aggregation.

Results record `extra.jetstream3-isolation=process` with `--single-realm` and `extra.jetstream3-isolation=realm` by default. With `--tracker=rsspercentiles`, mx samples only the workload shell's process session, including startup, reading and parsing the source payload, and execution. For a group, mx pools raw RSS polls across the sequential component sessions before mx computes its standard percentiles and P99 `max-rss`. Longer components contribute more samples. `--tracker=none` also works. Request transfer and process launch occur outside the upstream iteration timers. This changes cold execution state relative to an in-process driver.

## Measure steady state and warmup

```bash
mx --env ce-js-bench benchmark --tracker=rsspercentiles --results-file profile.json \
    'jetstream3:*' -- "${native[@]}" -- --single-realm --profile --min-iterations-file benchmarks/jetstream3/ci-min-iterations.json
```

The profile records each repeatable component's timed invocations as mx `warmup` points in milliseconds, starting at iteration zero. It reports the arithmetic mean of all iterations after that component's warmup cutoff as `time` for each fork. The `metric.average-over` field records how many iterations contributed. Grouped workloads have a separate `metric.object` for each component. Single-shot `typescript-lib` and phase-based `WSL` report their upstream phase times.

The `--profile` option defaults to a floor of 120 iterations and preserves larger upstream counts. Use `--min-iterations` to select a different floor, or `--min-iterations-file` for workload-specific overrides. For a longer trace, pass a higher floor after the second `--`.

```bash
mx --env ce-js-bench benchmark --default-fork-count 3 --results-file longer.json \
    jetstream3:8bitbench-wasm -- "${native[@]}" -- --single-realm --profile --min-iterations 240
```

The optimized CI profile uses the same [iteration schedule](ci-min-iterations.json) on GraalJS and V8. `warmup` is the number of initial iterations to skip. `measured` is the minimum number to average. Each repeatable component runs the larger of its upstream iteration count and `warmup + measured`. Any extra upstream iterations contribute to the mean. For example, a 100 + 20 schedule on a component with 150 upstream iterations averages iterations 101–150.

A workload can override either field or both. Omitted fields inherit from `*`, which sets 100 warmup and at least 20 measured iterations in CI. Without an explicit split, mx derives the minimum measured count from its standard averaging window for the requested total and uses the remaining iterations as warmup.

These workloads use wider windows because recurring slow iterations make their peak means sensitive to where the window ends. GraalJS and V8 use the same counts.

| Workload | Warmup iterations | Iterations averaged for peak `time` |
| --- | ---: | --- |
| `multi-inspector-code-load` | 100 | 101–180 (80 iterations) |
| `splay` | 100 | 101–180 (80 iterations) |
| `babylonjs-startup-es6` | 60 | 61–120 (60 iterations) |
| `proxy-vue` | 2,000 | 2,001–2,260 (260 iterations) |

In both optimized weekly V8 runs, `proxy-vue` had a long iteration about every 260 iterations. The wider window covers a full observed cycle.

Babylon.js startup keeps its 120-iteration budget. Its typical iteration time had settled by the start of the scoring window in the calibration traces. Occasional long iterations still count in full toward the mean.

`proxy-mobx` uses 5,500 warmup iterations and averages iterations 5,501–5,520. In three 8,000-iteration CI forks per edition, this window was within 2.3% of the mean for the final 2,000 iterations on both CE and EE. Warmup took 27–29 seconds on native CE and 21 seconds on native EE.

For `jsdom-d3-startup`, the CI profile collects 15 iterations, as on upstream, and scores the final six. The workload changes its bundle every two iterations to defeat code caching. Native CE, native EE and V8 traces support 110 total iterations for Kotlin Compose and Transformers.js BERT and 340 for TSF. The final 20 iterations form the scoring window for each.

For `Air`, `Basic`, `Box2D`, `crypto`, `Dart-flute-todomvc-wasm` and `FlightPlanner`, the profile averages 20 iterations after a workload-specific warmup. In three longer CI forks on each of native CE and EE, all 36 scoring windows were within 2.3% of the mean over the final quarter of their respective traces. Dart uses 550 warmup iterations because all six traces showed a slowdown around iterations 401–440.

`dotnet-interp-wasm` uses the default 120-iteration floor. Its post-warmup mean includes recurring long iterations.

## Measure interpreter execution

The CE and EE interpreter jobs run each shell workload in a fresh native process with JS and Wasm compilation disabled. Ordinary iterative components execute twice: one warmup invocation, retained as First, followed by one measured invocation, reported as both Average and Worst. Phase-based workloads such as WSL retain their upstream execution model. Use the same options and tracker to reproduce the CE job locally.

```bash
mx --env ce-js-bench benchmark --default-fork-count 1 --tracker=rsspercentiles --results-file interpreter.json \
    'jetstream3:*' -- --js=graal-js --js-config=interpreter --jvm=js-standalone --jvm-config=native \
    -- --single-realm --iteration-count 2 --worst-case-count 1
```

- **First-iteration latency** (`metric.name=latency`, `metric.object=First`) uses JetStream’s timer around the first `runIteration(0)`, including initialization performed inside that call. Sunspider reports the sum of its components’ first iterations. WSL reports its `Stdlib` and `MainRun` phases. [Synchronous timer](https://github.com/WebKit/JetStream/blob/06785cf861ac44855f168cbbe829278c2802e6de/JetStreamDriver.js#L946-L969) · [Asynchronous timer](https://github.com/WebKit/JetStream/blob/06785cf861ac44855f168cbbe829278c2802e6de/JetStreamDriver.js#L1590-L1618)
- **Repeat-execution latency** (`metric.name=latency`, `metric.object=Average`) times the second invocation, excluding first-invocation initialization costs. Worst has the same value because it uses this single sample. Initialization before the iteration timer, including async `init()`, is outside both First and Average.

V8 comparisons run in the optimized jobs. The pinned d8 build hides `WebAssembly` under `--jitless`, so interpreter jobs cover CE and EE only, not V8.

Iteration policy and profiling are independent of VM configuration. Supply `--iteration-count` and `--worst-case-count` together to override the upstream counts; the latter must be positive and smaller than the total count. Alternatively use `--min-iterations` and/or `--min-iterations-file` to preserve the upstream schedule as a floor. Exact counts and floors cannot be combined. Add `--profile` to either schedule to collect iteration samples and their post-warmup mean. Custom schedules do not publish an official JetStream score.

## Measure process memory

Optimized and interpreter CI jobs use mx’s `rsspercentiles` tracker. On Linux it samples the launched shell's process session about every 100 ms, sums resident sizes per sample, and emits `rss` percentiles in MB. mx copies P99 to `max-rss`. Use `rss` with `metric.percentile=100` for the highest observed sample. Short spikes can fall between samples. If the shell exits before the tracker samples it, mx omits RSS for that workload. Its timing results are still recorded. The wildcard invocation gives each workload a fresh process and one memory profile covering startup, loading, compilation and execution. Compare like schedules and VM configurations.

The separate GraalWasm `wasm-memory:go-hello` benchmark measures retained heap across module loading and export lookup with forced GC and `wasm.MemoryOverheadMode`. JetStream runs the application in a native shell, so its RSS also covers compiled code, runtime data and resident Wasm linear memory. The two metrics answer different questions.

## Select a VM or workload

- For interpreter measurements replace `--js-config=default` with `--js-config=interpreter`. This runs the native standalone with `--engine.Compilation=false` for both JS and Wasm.
- To use an unpacked native CE or EE distribution with Wasm, set `JS_NATIVE_STANDALONE_HOME` to its root and select `--jvm=js-prebuilt-standalone --jvm-config=native`. mx records the edition, runtime version and available language/compiler revisions from its release file. The enterprise CI job uses its existing EE standalone artifact. To build EE from matching source checkouts, use `--env ee-js-bench` in the source-build commands above.
- For V8 select `--js=v8 --js-config=default`. JetStream 3 CI uses Linux amd64 d8 15.8.62.91, built from revision `db963f4202f1e24069ef3a2b554cf0dfad110756` on the stable 15.8 branch. The existing Octane, JetStream 2 and Web Tooling jobs retain V8 13.2.152.20. For local runs, set `V8` to the path of a matching d8 executable or put d8 on the search path.
- To list workloads use `mx --env ce-js-bench benchmark --list jetstream3 -- "${native[@]}"`. Replace `*` with a workload name for a single run. To keep several named workloads in separate processes, use mx selection such as `'jetstream3:*[Basic,8bitbench-wasm]'`.

## CI jobs and results

CE and EE each run two weekly Linux amd64 jobs. The optimized job runs the steady-state profile on the native standalone and then on V8 on the same machine. The interpreter job runs the 1+1 schedule on the native standalone. Both weekly jobs use `--single-realm`. Each workload component runs in a fresh shell process, including the V8 components in the optimized job. [GraalJS CI](../../ci.jsonnet)

Each edition also provides an on-demand `jetstream3-upstream` job for reporting official scores. It runs the upstream schedule with realm isolation on the compilation-enabled native standalone and V8 on the same benchmark machine, using the authors' iteration counts without profile hooks or iteration overrides. It publishes official scores, named phase times and sampled process memory. These jobs have `ondemand` and `bench` targets and do not run weekly.

All results use `bench-suite=jetstream3`. The `extra.jetstream3-mode` field distinguishes measurement schedules; `guest-vm-config` independently distinguishes optimizing and interpreter execution. The requested options are recorded in `config.run-flags`.

| `extra.jetstream3-mode` | Published metrics |
| --- | --- |
| `profile` | Post-warmup mean per repeatable component (`time`), upstream phase times (`latency`), process `max-rss` |
| `custom` (CI interpreter: 1+1) | First, Average, Worst or workload phases (`latency`), process `max-rss` when sampled |

The on-demand upstream jobs and the first local command above record `extra.jetstream3-mode=upstream` and publish the official workload score as `throughput`, alongside phase times and process memory. Weekly CI does not run this schedule.

For JetStream's first iteration, select `metric.name=latency` and `metric.object=First`. Weekly CI reports mx's P99 `max-rss` in MB. To reproduce the weekly results file, add `--include-metrics=latency,time,max-rss` immediately after `benchmark` in the local commands. Omit the filter to include the individual profile iterations and the full RSS percentiles when diagnosing a change.

## Run the patched CLI directly

Starting in `graal-js`, with `JS_NATIVE_STANDALONE_HOME` set to a native standalone with Wasm, run the following commands.

```bash
scripts="$PWD/benchmarks/jetstream3"
revision=06785cf861ac44855f168cbbe829278c2802e6de
cd "$(mktemp -d)"
curl -fL "https://github.com/WebKit/JetStream/archive/$revision.tar.gz" -o jetstream.tar.gz
tar -xzf jetstream.tar.gz
cd "JetStream-$revision"
git --work-tree=. apply "$scripts/jetstream-3.0.patch"
"$JS_NATIVE_STANDALONE_HOME/bin/js" --experimental-options --js.testV8-mode --js.webassembly \
    -f cli.js -- --test=8bitbench-wasm --dump-json-results
```

For direct GraalJS runs add `--wasm.LegacyExceptions` for Dart Flute TodoMVC, Kotlin Compose and both .NET workloads. Add `--wasm.Threads --wasm.UseUnsafeMemory` for Transformers.js BERT. mx applies these flags automatically. To run the shell set together, enable all three flags and omit `--test`.

In this example the patched driver creates a fresh GraalJS realm for each component with `loadWithNewGlobal` and evaluates the workload with that realm’s `load` function. The internal `js.testV8-mode` option exposes `setTimeout` in each realm.
