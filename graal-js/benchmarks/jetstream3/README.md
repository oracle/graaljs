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

## Measure steady state and warmup

```bash
mx --env ce-js-bench benchmark --tracker=rsspercentiles --results-file profile.json \
    'jetstream3:*' -- "${native[@]}" -- --profile --min-iterations-file benchmarks/jetstream3/ci-min-iterations.json
```

The profile records each repeatable component's timed invocations as mx `warmup` points in milliseconds, starting at iteration zero. Grouped workloads have a separate `metric.object` for each component. Single-shot `typescript-lib` and phase-based `WSL` report their upstream phase times. The profile reports the mean of the final iteration times for each repeatable component in each fork as `time`, which reflects peak performance assuming all those iterations occur after warmup.

The `--profile` option defaults to a floor of 120 iterations and preserves larger upstream counts. Use `--min-iterations` to select a different floor, or `--min-iterations-file` for workload-specific overrides. For a longer trace, pass a higher floor after the second `--`.

```bash
mx --env ce-js-bench benchmark --default-fork-count 3 --results-file longer.json \
    jetstream3:8bitbench-wasm -- "${native[@]}" -- --profile --min-iterations 240
```

The optimized CI profile uses the same [iteration floors](ci-min-iterations.json) on both engines. The file sets a default with `*` and overrides it by workload name. The CI profile collects 15 iterations of `jsdom-d3-startup`, as on upstream. The workload changes its bundle every two iterations to defeat code caching. Native CE, native EE and V8 traces support 110 total iterations for Kotlin Compose and Transformers.js BERT and 340 for TSF. The final 20 iterations form the scoring window for each.

Interpret the trailing mean with care for `Dart-flute-todomvc-wasm` and `dotnet-interp-wasm`. Native CI traces showed late speedups for Dart and recurring long iterations for .NET. Both use the default 120-iteration floor.

## Measure interpreter execution

The CE and EE interpreter jobs run each shell workload in a fresh native process with JS and Wasm compilation disabled. Ordinary iterative components execute twice: one warmup invocation, retained as First, followed by one measured invocation, reported as both Average and Worst. Phase-based workloads such as WSL retain their upstream execution model. Use the same options and tracker to reproduce the CE job locally.

```bash
mx --env ce-js-bench benchmark --default-fork-count 1 --tracker=rsspercentiles --results-file interpreter.json \
    'jetstream3:*' -- --js=graal-js --js-config=interpreter --jvm=js-standalone --jvm-config=native \
    -- --iteration-count 2 --worst-case-count 1
```

- **First-iteration latency** (`metric.name=latency`, `metric.object=First`) uses JetStream’s timer around the first `runIteration(0)`, including initialization performed inside that call. Sunspider reports the sum of its components’ first iterations. WSL reports its `Stdlib` and `MainRun` phases. [Synchronous timer](https://github.com/WebKit/JetStream/blob/06785cf861ac44855f168cbbe829278c2802e6de/JetStreamDriver.js#L946-L969) · [Asynchronous timer](https://github.com/WebKit/JetStream/blob/06785cf861ac44855f168cbbe829278c2802e6de/JetStreamDriver.js#L1590-L1618)
- **Repeat-execution latency** (`metric.name=latency`, `metric.object=Average`) times the second invocation, excluding first-invocation initialization costs. Worst has the same value because it uses this single sample. Initialization before the iteration timer, including async `init()`, is outside both First and Average.

V8 comparisons run in the optimized jobs. The pinned d8 build hides `WebAssembly` under `--jitless`, so interpreter jobs cover CE and EE only, not V8.

Iteration policy and profiling are independent of VM configuration. Supply `--iteration-count` and `--worst-case-count` together to override the upstream counts; the latter must be positive and smaller than the total count. Alternatively use `--min-iterations` and/or `--min-iterations-file` to preserve the upstream schedule as a floor. Exact counts and floors cannot be combined. Add `--profile` to either schedule to collect iteration samples and a trailing mean. Custom schedules do not publish an official JetStream score.

## Measure process memory

Optimized and interpreter CI jobs use mx’s `rsspercentiles` tracker. On Linux it samples the launched shell's process session about every 100 ms, sums resident sizes per sample, and emits `rss` percentiles in MB. mx copies P99 to `max-rss`. Use `rss` with `metric.percentile=100` for the highest observed sample. Short spikes can fall between samples. If the shell exits before the tracker samples it, mx omits RSS for that workload. Its timing results are still recorded. The wildcard invocation gives each workload a fresh process and one memory profile covering startup, loading, compilation and execution. Compare like schedules and VM configurations.

The separate GraalWasm `wasm-memory:go-hello` benchmark measures retained heap across module loading and export lookup with forced GC and `wasm.MemoryOverheadMode`. JetStream runs the application in a native shell, so its RSS also covers compiled code, runtime data and resident Wasm linear memory. The two metrics answer different questions.

## Select a VM or workload

- For interpreter measurements replace `--js-config=default` with `--js-config=interpreter`. This runs the native standalone with `--engine.Compilation=false` for both JS and Wasm.
- To use an unpacked native CE or EE distribution with Wasm, set `JS_NATIVE_STANDALONE_HOME` to its root and select `--jvm=js-prebuilt-standalone --jvm-config=native`. mx records the edition, runtime version and available language/compiler revisions from its release file. The enterprise CI job uses its existing EE standalone artifact. To build EE from matching source checkouts, use `--env ee-js-bench` in the source-build commands above.
- For V8 select `--js=v8 --js-config=default`. JetStream 3 CI uses Linux amd64 d8 15.8.62.91, built from revision `db963f4202f1e24069ef3a2b554cf0dfad110756` on the stable 15.8 branch. The existing Octane, JetStream 2 and Web Tooling jobs retain V8 13.2.152.20. For local runs, set `V8` to the path of a matching d8 executable or put d8 on the search path.
- To list workloads use `mx --env ce-js-bench benchmark --list jetstream3 -- "${native[@]}"`. Replace `*` with a workload name for a single run. To keep several named workloads in separate processes, use mx selection such as `'jetstream3:*[Basic,8bitbench-wasm]'`.

## CI jobs and results

CE and EE each run two weekly Linux amd64 jobs. The optimized job runs the steady-state profile on the native standalone and then on V8 on the same machine. The interpreter job runs the 1+1 schedule on the native standalone. Each invocation starts one fresh process per workload and engine. [GraalJS CI](../../ci.jsonnet)

Each edition also provides an on-demand `jetstream3-upstream` job for reporting official scores. It runs the upstream schedule on the compilation-enabled native standalone and V8 on the same benchmark machine, using the authors' iteration counts without profile hooks or iteration overrides. It publishes official scores, named phase times and sampled process memory. These jobs have `ondemand` and `bench` targets and do not run weekly.

All results use `bench-suite=jetstream3`. The `extra.jetstream3-mode` field distinguishes measurement schedules; `guest-vm-config` independently distinguishes optimizing and interpreter execution. The requested options are recorded in `config.run-flags`.

| `extra.jetstream3-mode` | Published metrics |
| --- | --- |
| `profile` | Trailing mean per repeatable component (`time`), upstream phase times (`latency`), process `max-rss` |
| `custom` (CI interpreter: 1+1) | First, Average, Worst or workload phases (`latency`), process `max-rss` when sampled |

The on-demand upstream jobs and the first local command above record `extra.jetstream3-mode=upstream` and publish the official workload score as `throughput`, alongside phase times and process memory. Weekly CI does not run this schedule.

For JetStream's first iteration, select `metric.name=latency` and `metric.object=First`. Weekly CI reports mx's P99 `max-rss` in MB. To reproduce the weekly results file, add `--include-metrics=latency,time,max-rss` immediately after `benchmark` in the local commands. Omit the filter to include the individual profile iterations and the full RSS percentiles when diagnosing a change.

## Run the upstream CLI directly

Starting in `graal-js`, with `JS_NATIVE_STANDALONE_HOME` set to a native standalone with Wasm, run the following commands.

```bash
scripts="$PWD/benchmarks/jetstream3"
revision=06785cf861ac44855f168cbbe829278c2802e6de
cd "$(mktemp -d)"
curl -fL "https://github.com/WebKit/JetStream/archive/$revision.tar.gz" -o jetstream.tar.gz
tar -xzf jetstream.tar.gz
cd "JetStream-$revision"
"$JS_NATIVE_STANDALONE_HOME/bin/js" --experimental-options --js.testV8-mode --js.webassembly --js.v8-realm-builtin \
    -f "$scripts/shell.js" -f cli.js -- --test=8bitbench-wasm --dump-json-results
```

For direct GraalJS runs add `--wasm.LegacyExceptions` for Dart Flute TodoMVC, Kotlin Compose and both .NET workloads. Add `--wasm.Threads --wasm.UseUnsafeMemory` for Transformers.js BERT. mx applies these flags automatically. To run the shell set together, enable all three flags and omit `--test`.

GraalJS enables its d8-compatible `Realm` API so the upstream harness creates and loads workload realms through the same shell path on both engines. The internal `js.testV8-mode` option exposes `setTimeout` in each realm.
