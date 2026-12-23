<!-- Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved. -->

# JetStream 3 on GraalJS, GraalWasm and V8

Run these examples in Bash from `graal-js`. On first use, mx downloads and patches JetStream 3.0.

## Run the native standalone

Build GraalJS with Wasm support, list the workloads and run one JavaScript and one Wasm benchmark.

```bash
mx --env ce-js-bench build --dependencies=GRAALJS_NATIVE_STANDALONE
native=(--js=graal-js --js-config=default --jvm=js-standalone --jvm-config=native)
mx --env ce-js-bench benchmark --list jetstream3 -- "${native[@]}"

workloads='jetstream3:*[richards,8bitbench-wasm]'
mx --env ce-js-bench benchmark --results-file jetstream3.json "$workloads" -- "${native[@]}"
```

Set `workloads='jetstream3:*'` for all 75 [shell workloads](https://browserbench.org/JetStream3.0/in-depth.html),
including 12 Wasm workloads, or `workloads=jetstream3:richards` for a single benchmark.

To skip the build, set `JS_NATIVE_STANDALONE_HOME` to an unpacked CE or EE standalone with Wasm
and replace `--jvm=js-standalone` with `--jvm=js-prebuilt-standalone` in the examples.

By default, mx records JetStream’s score as `throughput` and phase times as `latency` in milliseconds.
For iterative workloads, JetStream’s `Average` includes every iteration after the first, including warmup.

## Measure steady-state performance

Use the same [iteration schedule](ci-min-iterations.json) for both engines. For V8, set `V8` to the
path of the `d8` executable or put `d8` on `PATH`.

```bash
profile=(--single-realm --profile --min-iterations-file benchmarks/jetstream3/ci-min-iterations.json)
mx --env ce-js-bench benchmark --tracker=rsspercentiles --results-file graaljs.json \
    "$workloads" -- "${native[@]}" -- "${profile[@]}"
mx --env ce-js-bench benchmark --tracker=rsspercentiles --results-file v8.json \
    "$workloads" -- --js=v8 --js-config=default -- "${profile[@]}"
```

For each repeatable component, `--profile` records every iteration as `warmup` and the mean after
warmup as `time`, both in milliseconds. In the schedule, `warmup` sets how many initial iterations
to exclude from the mean and `measured` sets the minimum number to average. Any extra iterations
required by JetStream count toward the mean. Omitted fields inherit from `*`.

With `--single-realm`, each component runs in a fresh process.
On Linux, `--tracker=rsspercentiles` measures the workload processes and reports P99 RSS as `max-rss` in MB.

## Measure interpreter latency

Disable compilation for both JS and Wasm and run two iterations per repeatable component.

```bash
mx --env ce-js-bench benchmark --tracker=rsspercentiles --results-file interpreter.json \
    "$workloads" -- --js=graal-js --js-config=interpreter --jvm=js-standalone --jvm-config=native \
    -- --single-realm --iteration-count 2 --worst-case-count 1
```

Read `latency` with `metric.object=First` for the first invocation and `metric.object=Average` for the
second. `First` includes initialization inside the timed invocation. Setup before the timer is excluded.

## Run the patched CLI without mx

Set `JS_NATIVE_STANDALONE_HOME` to a native standalone with Wasm. Apply the same
[patch](jetstream-3.0.patch) as mx to include fixes for [CLI parameters](https://github.com/WebKit/JetStream/commit/cf1ab5ed91cb4514ebeb31004215e4c1d6d300e5),
[Worst](https://github.com/WebKit/JetStream/pull/338) and [Babylon.js cleanup](https://github.com/WebKit/JetStream/pull/340).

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

For the full shell suite, omit `--test=8bitbench-wasm` and add `--wasm.LegacyExceptions --wasm.Threads --wasm.UseUnsafeMemory`
before `-f`. mx selects these flags automatically.
