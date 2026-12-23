#
# ----------------------------------------------------------------------------------------------------
#
# Copyright (c) 2007, 2026, Oracle and/or its affiliates. All rights reserved.
# DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
#
# This code is free software; you can redistribute it and/or modify it
# under the terms of the GNU General Public License version 2 only, as
# published by the Free Software Foundation.  Oracle designates this
# particular file as subject to the "Classpath" exception as provided
# by Oracle in the LICENSE file that accompanied this code.
#
# This code is distributed in the hope that it will be useful, but WITHOUT
# ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
# FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
# version 2 for more details (a copy is included in the LICENSE file that
# accompanied this code).
#
# You should have received a copy of the GNU General Public License version
# 2 along with this work; if not, write to the Free Software Foundation,
# Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
#
# Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
# or visit www.oracle.com if you need additional information or have any
# questions.
#
# ----------------------------------------------------------------------------------------------------
import argparse
import functools
import hashlib
import json
import math
import os
import re
import shutil
import tempfile
from pathlib import Path

import mx, mx_benchmark, mx_graal_js, mx_polybench, mx_sdk_vm
from mx_benchmark import GuestVm
from mx_benchmark import JMHDistBenchmarkSuite
from mx_benchmark import add_bm_suite
from mx_sdk_benchmark import GraalVm
from mx_sdk_vm_ng import is_enterprise
from mx_util import FunctionHookAdapter

from os.path import join

_suite = mx.suite('graal-js')


class StandaloneHostVm(GraalVm):
    def __init__(self, host_vm_name: str, host_vm_config_name: str, standalone_dist_name: str, launcher_name: str, extra_launcher_args=None):
        self._standalone_dist_name = standalone_dist_name
        self._launcher_name = launcher_name
        super().__init__(host_vm_name, host_vm_config_name, extra_java_args=None, extra_launcher_args=extra_launcher_args)

    def post_process_command_line_args(self, suiteArgs):
        return suiteArgs

    def home(self):
        return mx.dependency(self._standalone_dist_name).get_output()

    def generate_java_command(self, args):
        return [join(self.home(), 'bin', self._launcher_name)] + args

    def dimensions(self, cwd, args, code, out):
        return {
            'host-vm': 'graalvm-ee' if is_enterprise() else 'graalvm-ce'
        }

    def extract_vm_info(self, args=None):
        pass


class PrebuiltStandaloneHostVm(StandaloneHostVm):
    def home(self):
        home = os.environ.get('JS_NATIVE_STANDALONE_HOME')
        if not home:
            mx.abort("Set JS_NATIVE_STANDALONE_HOME to a native GraalJS standalone")
        return home

    def dimensions(self, cwd, args, code, out):
        release = mx_sdk_vm.parse_release_file(join(self.home(), 'release'))
        dims = {
            'host-vm': 'graalvm-ee' if mx_sdk_vm.ee_implementor(self.home()) else 'graalvm-ce',
            'extra.standalone-version': release['GRAALVM_VERSION'],
        }
        for suite, info in json.loads(release.get('COMMIT_INFO', '{}')).items():
            if suite in ('graal-js', 'wasm', 'compiler', 'graal-enterprise'):
                dims['extra.standalone-' + suite + '-revision'] = info['commit.rev']
        return dims


class GraalJsVm(GuestVm):
    def __init__(self, config_name, options, host_vm=None):
        super().__init__(host_vm=host_vm)
        self._config_name = config_name
        self._options = options

    def name(self):
        return 'graal-js'

    def config_name(self):
        return self._config_name

    def config_vm_args(self):
        return self._options

    def hosting_registry(self):
        return mx_benchmark.java_vm_registry

    def with_host_vm(self, host_vm):
        return self.__class__(self.config_name(), self._options, host_vm)

    def run_aux_cache(self, cwd, args, runs, extra_args):
        assert not self._options
        cache_file = join(cwd, self.bmSuite.currently_running_benchmark() + '.img')
        for _ in range(runs):
            code, out, _ = self.host_vm().run_launcher('js', ['--experimental-options', '--engine.TraceCache', '--engine.Cache=' + cache_file] + extra_args + args, cwd)
            if code != 0:
                return code, out, {}
        return self.host_vm().run_launcher('js', ['--experimental-options', '--engine.CacheLoad=' + cache_file] + args, cwd)

    def run(self, cwd, args):
        if hasattr(self.host_vm(), 'run_launcher'):
            if self.config_name() == 'trace-cache':
                return self.run_aux_cache(cwd, args, 1, [])
            if self.config_name() == 'trace-cache-3-runs':
                return self.run_aux_cache(cwd, args, 3, [])
            if self.config_name() == 'trace-cache-10-runs':
                return self.run_aux_cache(cwd, args, 10, [])
            if self.config_name() == 'trace-cache-executed':
                return self.run_aux_cache(cwd, args, 1, ['--engine.CacheCompile=executed'])
            else:
                return self.host_vm().run_launcher('js', self.config_vm_args() + args, cwd)
        else:
            return self.host_vm().run(cwd, mx_graal_js.graaljs_cmd_line(self.config_vm_args() + args))

def register_js_vms():
    for config_name, options, priority in [
        ('default', [], 10),
        ('interpreter', ['--experimental-options', '--engine.Compilation=false'], 1),
        ('trace-cache', [], -1),
        ('trace-cache-3-runs', [], -2),
        ('trace-cache-10-runs', [], -3),
        ('trace-cache-executed', [], -4),
    ]:
        if mx.suite('js-benchmarks', fatalIfMissing=False):
            import mx_js_benchmarks
            mx_js_benchmarks.add_vm(GraalJsVm(config_name, options), _suite, priority)
        mx_benchmark.js_vm_registry.add_vm(GraalJsVm(config_name, options), _suite, priority)

    for (host_vm_name, host_vm_config_name, standalone_dist_name, launcher_name, launcher_args, priority) in add_vm_config_variants([
        ('js-standalone', 'jvm', 'graal-js:GRAALJS_JVM_STANDALONE', 'js', [], 10),
        ('js-standalone', 'native', 'graal-js:GRAALJS_NATIVE_STANDALONE', 'js', [], 10),
    ]):
        vm = StandaloneHostVm(host_vm_name, host_vm_config_name, standalone_dist_name, launcher_name, launcher_args)
        mx_benchmark.java_vm_registry.add_vm(vm, _suite, priority)

    mx_benchmark.java_vm_registry.add_vm(PrebuiltStandaloneHostVm('js-prebuilt-standalone', 'native', None, 'js'), _suite, -10)

def add_vm_config_variants(host_vm_configs):
    return [
        (host_vm_name, host_vm_config_name + suffix, standalone_dist_name, launcher_name, launcher_args + extra_launcher_args, 0 if suffix else priority)
        for (suffix, extra_launcher_args) in [
            ('', []),
            ('-no-truffle-compilation', ['--experimental-options', '--engine.Compilation=false']),
            ('-3-compiler-threads', ['--engine.CompilerThreads=3']),
            ('-no-splitting', ['--experimental-options', '--engine.Splitting=false']),
            ('-no-comp-oops', ['--vm.XX:-UseCompressedOops']),
        ]
        for (host_vm_name, host_vm_config_name, standalone_dist_name, launcher_name, launcher_args, priority) in host_vm_configs
    ]

class JMHDistGraalJsBenchmarkSuite(JMHDistBenchmarkSuite):
    def name(self):
        return "js-interop-jmh"

    def group(self):
        return "Graal"

    def subgroup(self):
        return "graal-js"

add_bm_suite(JMHDistGraalJsBenchmarkSuite())

class V8Vm(mx_benchmark.OutputCapturingVm):
    def __init__(self):
        self._version = None
        super().__init__()

    def name(self):
        return 'v8'

    def executable(self):
        return os.getenv('V8', 'd8')

    def config_name(self):
        return 'default'

    def config_vm_args(self):
        return []

    def post_process_command_line_args(self, suiteArgs):
        return suiteArgs

    def run_vm(self, args, out=None, err=None, cwd=None, nonZeroIsFatal=False):
        # Also apply mx tracker hooks so RSS tracking wraps the d8 process.
        cmd = mx.apply_command_mapper_hooks([self.executable()] + args, self.command_mapper_hooks)
        return mx.run(cmd, out=out, err=err, cwd=cwd, nonZeroIsFatal=nonZeroIsFatal)

    def dimensions(self, cwd, args, code, out):
        return {
            'extra.v8-version': self.version(),
        }

    def version(self):
        if self._version is None:
            out = mx.LinesOutputCapture()
            mx.run([self.executable(), '-e', 'print(version())'], out=out)
            self._version = out.lines[0]
        return self._version


mx_benchmark.js_vm_registry.add_vm(V8Vm(), _suite, -10)


class JetStream3ResultsRule(mx_benchmark.Rule):
    def __init__(self, benchmarks, mode, schedules):
        self.benchmarks = benchmarks
        self.mode = mode
        self.schedules = schedules

    @staticmethod
    def _point(name, metric, value, obj=None, iteration=0):
        if type(value) not in (int, float) or not math.isfinite(value) or value < 0 or (metric == "throughput" and value == 0):
            raise ValueError(f"Invalid JetStream {metric} for {name}: {value}")
        point = {
            "benchmark": name, "metric.name": metric, "metric.value": float(value),
            "metric.unit": "#" if metric == "throughput" else "ms",
            "metric.type": "numeric", "metric.better": "higher" if metric == "throughput" else "lower",
            "metric.score-function": "id", "metric.iteration": iteration,
        }
        if obj is not None:
            point["metric.object"] = obj
        return point

    @staticmethod
    def samples(text):
        prefix = 'JetStreamSamples '
        traces = [line[len(prefix):] for line in text.splitlines() if line.startswith(prefix)]
        if len(traces) != 1:
            raise ValueError("Expected one JetStream profile trace")
        return json.loads(traces[0])

    def parse(self, text):
        reports = [line for line in text.splitlines() if line.startswith('{"JetStream3.0":')]
        if len(reports) != 1:
            raise ValueError("Expected one JetStream JSON report")
        results = json.loads(reports[0])["JetStream3.0"]["tests"]
        if set(results) != set(self.benchmarks):
            raise ValueError("JetStream result names differ from the selected workloads")
        series = {}
        if self.mode == 'profile':
            series = self.samples(text)
            if set(series) != set(results):
                raise ValueError("JetStream trace names differ from the JSON report")
        points = []
        for name, result in results.items():
            if self.mode == 'upstream':
                score, = result["metrics"]["Score"]["current"]
                points.append(self._point(name, "throughput", score))
            for phase, data in result["tests"].items():
                duration, = data["metrics"]["Time"]["current"]
                point = self._point(name, "latency", duration, phase)
                points.append(point)
            for child, samples in series.get(name, {}).items():
                if not samples:
                    raise ValueError(f"No iteration times for {name}/{child}")
                # Average each component independently because grouped workloads
                # restart iteration numbering.
                start = previous = samples[0][0]
                for i, (timestamp, duration) in enumerate(samples):
                    if not math.isfinite(timestamp) or timestamp < previous:
                        raise ValueError(f"Invalid iteration timestamp for {name}/{child}")
                    point = self._point(name, "warmup", duration, child, i)
                    point["extra.iteration-start-ms"] = timestamp - start
                    points.append(point)
                    previous = timestamp
                warmup, minimum_measured = self.schedules.get(name, self.schedules['*'])
                measured = samples[warmup:]
                if len(measured) < minimum_measured:
                    raise ValueError(f"Expected at least {minimum_measured} samples after {warmup} warmup iterations "
                                     f"for {name}/{child}, got {len(measured)}")
                average = sum(duration for _, duration in measured) / len(measured)
                point = self._point(name, "time", average, child)
                point["metric.average-over"] = len(measured)
                points.append(point)
        return points


class JetStream3BenchmarkSuite(mx_benchmark.VmBenchmarkSuite, mx_benchmark.AveragingBenchmarkMixin):
    def name(self):
        return 'jetstream3'

    def defaultSuiteVersion(self):
        return '3.0'

    def group(self):
        return 'Graal'

    def subgroup(self):
        return 'graal-js'

    def get_vm_registry(self):
        return mx_benchmark.js_vm_registry

    def workingDirectory(self, benchmarks, bmSuiteArgs):
        return self._prepared_release()

    @staticmethod
    @functools.lru_cache(maxsize=1)
    def _prepared_release():
        release = mx.library('JETSTREAM_3_0')
        root, = Path(release.get_path(resolve=True)).iterdir()
        patch = Path(_suite.dir) / 'benchmarks/jetstream3/jetstream-3.0.patch'
        # The overlay contains symlinks, so distinct archive cache locations
        # need distinct entries even when their contents have the same digest.
        digest = hashlib.sha256(os.fsencode(root.resolve()) + b'\0' + patch.read_bytes()).hexdigest()
        destination = Path(_suite.get_output_root()) / 'jetstream3' / release.digest.value / digest
        if not destination.is_dir():
            destination.parent.mkdir(parents=True, exist_ok=True)
            with mx.SafeDirectoryUpdater(str(destination), create=True) as updater:
                # Keep private copies of the files and workload modified by the patch.
                for entry in root.iterdir():
                    dest = Path(updater.directory) / entry.name
                    if entry.name == 'babylonjs':
                        shutil.copytree(entry, dest)
                    elif entry.name in ('cli.js', 'JetStreamDriver.js'):
                        shutil.copyfile(entry, dest)
                    else:
                        dest.symlink_to(entry, target_is_directory=entry.is_dir())
                # The overlay can be inside the GraalJS checkout. Apply all paths relative to the overlay.
                mx.run(['git', '--work-tree=.', 'apply', str(patch)], cwd=updater.directory)
        return str(destination)

    def _options(self, bmSuiteArgs):
        return self._parse_options(tuple(bmSuiteArgs))

    @functools.lru_cache(maxsize=1)
    def _parse_options(self, bmSuiteArgs):
        parser = argparse.ArgumentParser(prog=self.name())
        parser.add_argument('--single-realm', action='store_true', help='Run each workload component in a separate GraalJS or V8 process')
        parser.add_argument('--profile', action='store_true', help='Collect iteration samples and average all iterations after warmup')
        parser.add_argument('--iteration-count', type=int, help='Upstream total iteration count, including First')
        parser.add_argument('--worst-case-count', type=int, help='Upstream number of samples used for Worst')
        parser.add_argument('--min-iterations', type=int, help='Iteration floor; defaults to 120 with --profile')
        parser.add_argument('--min-iterations-file', help='JSON map of workload names to warmup cutoffs and minimum measured counts; * sets the defaults')
        options = parser.parse_args(self.runArgs(bmSuiteArgs))
        for name in ('iteration_count', 'worst_case_count', 'min_iterations'):
            value = getattr(options, name)
            if value is not None and value < 1:
                parser.error('--' + name.replace('_', '-') + ' must be positive')
        if options.iteration_count is not None and (options.min_iterations is not None or options.min_iterations_file):
            parser.error('--iteration-count cannot be combined with iteration floors')
        if (options.iteration_count is None) != (options.worst_case_count is None):
            parser.error('Set --iteration-count and --worst-case-count together')
        if options.iteration_count is not None and options.worst_case_count is not None and options.worst_case_count >= options.iteration_count:
            parser.error('--worst-case-count must be smaller than --iteration-count')
        if options.profile and options.iteration_count is None and options.min_iterations is None:
            options.min_iterations = 120
        total = options.iteration_count or options.min_iterations or 120
        default_measured = self.getExtraIterationCount(total)
        default_warmup = total - default_measured
        options.schedules = {}
        if options.iteration_count is not None or options.min_iterations is not None:
            options.schedules['*'] = (default_warmup, default_measured)
        if options.min_iterations_file:
            with open(options.min_iterations_file, encoding='utf-8') as stream:
                counts = json.load(stream)
            if not isinstance(counts, dict):
                mx.abort("Expected a JSON object mapping workload names to iteration counts")
            counts.pop("_copyright", None)
            for name, schedule in counts.items():
                if not isinstance(schedule, dict) or schedule.keys() - {'warmup', 'measured'}:
                    mx.abort(f"Expected an object with warmup and/or measured counts for {name}")
                for field, value in schedule.items():
                    if not isinstance(value, int) or isinstance(value, bool) or value < (1 if field == 'measured' else 0):
                        mx.abort(f"Invalid {field} iteration count for {name}: {value}")

            defaults = counts.get('*', {})
            default_warmup = defaults.get('warmup', default_warmup)
            default_measured = defaults.get('measured', default_measured)
            for name, schedule in counts.items():
                warmup = schedule.get('warmup', default_warmup)
                measured = schedule.get('measured', default_measured)
                options.schedules[name] = (warmup, measured)
        options.mode = 'upstream'
        if options.profile:
            options.mode = 'profile'
        elif options.schedules:
            options.mode = 'custom'
        return options

    def createCommandLineArgs(self, benchmarks, bmSuiteArgs):
        options = self._options(bmSuiteArgs)
        cli_args = ['--dump-json-results']
        if benchmarks:
            cli_args.append('--test=' + ','.join(benchmarks))
        if options.iteration_count is not None:
            cli_args.append('--iteration-count=' + str(options.iteration_count))
            cli_args.append('--worst-case-count=' + str(options.worst_case_count))
        elif options.schedules:
            floors = {name: warmup + measured for name, (warmup, measured) in options.schedules.items()}
            cli_args.append('--min-iterations=' + json.dumps(floors))
        if options.profile:
            cli_args.append('--record-iteration-timings')
        return self._cli_command(bmSuiteArgs, cli_args, options, benchmarks)

    def _is_v8(self, bmSuiteArgs):
        return self.get_vm_registry().get_vm_from_suite_args(bmSuiteArgs, quiet=True).name() == 'v8'

    def _vm_args(self, benchmarks, bmSuiteArgs, options):
        args = self.vmArgs(bmSuiteArgs)
        if not self._is_v8(bmSuiteArgs):
            legacy_eh = {'Dart-flute-todomvc-wasm', 'Kotlin-compose-wasm', 'dotnet-aot-wasm', 'dotnet-interp-wasm'}
            flags = ['--js.testV8-mode']
            if options.profile:
                flags.append('--js.timer-resolution=1000')
            if not benchmarks or legacy_eh.intersection(benchmarks):
                flags.append('--wasm.LegacyExceptions')
            if not benchmarks or 'transformersjs-bert-wasm' in benchmarks:
                flags += ['--wasm.Threads', '--wasm.UseUnsafeMemory']
            args = flags + args
            args += ['--experimental-options', '--js.webassembly']
        return args

    def _cli_command(self, bmSuiteArgs, cli_args, options, benchmarks=None):
        args = self._vm_args(benchmarks, bmSuiteArgs, options)
        if not self._is_v8(bmSuiteArgs):
            args = args + ['-f']
        return args + ['cli.js', '--'] + cli_args

    def _vmRun(self, vm, workdir, command, benchmarks, bmSuiteArgs):
        if not self._options(bmSuiteArgs).single_realm:
            return super()._vmRun(vm, workdir, command, benchmarks, bmSuiteArgs)
        if self._tracker and not isinstance(self._tracker, mx_benchmark.RssPercentilesTracker):
            mx.abort('Process execution currently supports --tracker=rsspercentiles or --tracker=none')
        component = Path(_suite.dir) / 'benchmarks/jetstream3/component.js'
        is_v8 = self._is_v8(bmSuiteArgs)
        # GraalJS delegates the command to its host launcher. d8 launches directly.
        launcher = vm.host_vm() if isinstance(vm, GuestVm) else vm
        tracker_hooks = vm.command_mapper_hooks
        launcher_hooks = launcher.command_mapper_hooks

        with tempfile.TemporaryDirectory(prefix='jetstream3-') as directory:
            def launch(coordinator, suite):
                cli = coordinator.index('--') - 1
                assert coordinator[cli] == 'cli.js'
                child = coordinator[:cli] + [str(component), '--']
                child = mx.apply_command_mapper_hooks(child, tracker_hooks)
                if self._tracker and self._tracker.most_recent_text_output:
                    # Give each component its own poller output file, including for grouped workloads.
                    child[child.index(self._tracker.most_recent_text_output)] = None
                start = cli if is_v8 else cli - 1
                flag = '--enable-os-system' if is_v8 else '--js.scripting'
                return coordinator[:start] + [flag] + coordinator[start:] + [
                    '--workload-launcher-dir=' + directory, '--child-command=' + json.dumps(child)]

            launcher.command_mapper_hooks = [('jetstream3-process', FunctionHookAdapter(launch), self)]
            try:
                result = super()._vmRun(vm, workdir, command, benchmarks, bmSuiteArgs)
                if self._tracker and self._tracker.most_recent_text_output:
                    with open(self._tracker.most_recent_text_output, 'wb') as pooled:
                        for samples in Path(directory).glob('component-*.out'):
                            with samples.open('rb') as source:
                                shutil.copyfileobj(source, pooled)
                            # ps_poller writes its FAILED marker without a trailing newline.
                            pooled.write(b'\n')
                return result
            finally:
                launcher.command_mapper_hooks = launcher_hooks

    def runAndReturnStdOut(self, benchmarks, bmSuiteArgs):
        options = self._options(bmSuiteArgs)
        code, output, dims = super().runAndReturnStdOut(benchmarks, bmSuiteArgs)
        vm = self.get_vm_registry().get_vm_from_suite_args(bmSuiteArgs, quiet=True)
        flags = self._vm_args(benchmarks, bmSuiteArgs, options)
        flags = vm.config_vm_args() + flags
        dims['config.vm-flags'] = ' '.join(flags)
        dims['extra.jetstream3-mode'] = options.mode
        dims['extra.jetstream3-isolation'] = 'process' if options.single_realm else 'realm'
        return code, output, dims

    def benchmarkList(self, bmSuiteArgs):
        options = self._options(bmSuiteArgs)
        workloads = self._workloads(bmSuiteArgs)
        unknown = options.schedules.keys() - {'*'} - set(workloads)
        if unknown:
            mx.abort("Unknown JetStream workloads: " + ', '.join(sorted(unknown)))
        return workloads

    def _workloads(self, bmSuiteArgs):
        return self._discover_workloads(tuple(bmSuiteArgs))

    @functools.lru_cache(maxsize=1)
    def _discover_workloads(self, bmSuiteArgs):
        vm = self.get_vm_registry().get_vm_from_suite_args(bmSuiteArgs)
        cmd = self._cli_command(bmSuiteArgs, ['--dump-test-list'], self._options(bmSuiteArgs))
        # A previously used VM can still carry its measurement tracker.
        mx.disable_command_mapper_hooks()
        try:
            code, output = vm.run(self.workingDirectory(None, bmSuiteArgs), cmd)[:2]
        finally:
            mx.enable_command_mapper_hooks()
        names = output.strip().splitlines()
        if code or not names or any(not re.fullmatch(r'[\w.-]+', name) for name in names) or len(names) != len(set(names)):
            mx.abort("Failed to list JetStream workloads:\n" + output)
        return sorted(names)

    def rules(self, output, benchmarks, bmSuiteArgs):
        options = self._options(bmSuiteArgs)
        return [JetStream3ResultsRule(benchmarks or self.benchmarkList(bmSuiteArgs), options.mode, options.schedules)]

add_bm_suite(JetStream3BenchmarkSuite())

# --env ce-js-bench
ce_components = ['cmp', 'lg', 'sdkc', 'sdkni', 'svm', 'svmsl', 'svmt', 'tflc', 'tflsm']

# --env ee-js-bench
ee_components = ['cmp', 'cmpee', 'lg', 'sdkc', 'sdkni', 'svm', 'svmee', 'svmeegc', 'svmsl', 'svmt', 'svmte', 'tflc', 'tflsm']
# svmeegc is only available on linux
if not mx.is_linux():
    ee_components.remove('svmeegc')

mx_sdk_vm.register_vm_config('ce', ce_components, _suite)
mx_sdk_vm.register_vm_config('ee', ee_components, _suite)


def js_polybench_runner(polybench_run: mx_polybench.PolybenchRunFunction, tags) -> None:
    fork_count_file = os.path.join(os.path.dirname(os.path.abspath(__file__)), "polybench-fork-counts.json")
    if "gate" in tags:
        polybench_run(["--jvm", "interpreter/*.js", "--experimental-options", "--engine.Compilation=false", "-w", "1", "-i", "1"])
        polybench_run(["--native", "interpreter/*.js", "--experimental-options", "--engine.Compilation=false", "-w", "1", "-i", "1"])
        polybench_run(["--jvm", "compiler/*.js", "-w", "0", "-i", "1"])
        polybench_run(["--native", "compiler/*.js", "-w", "0", "-i", "1"])
        polybench_run(["--native", "warmup/*.js", "--metric=one-shot", "--mx-benchmark-args",
                       "--fork-count-file", fork_count_file])
    if "benchmark" in tags:
        polybench_run(["--jvm", "interpreter/*.js", "--experimental-options", "--engine.Compilation=false"])
        polybench_run(["--native", "interpreter/*.js", "--experimental-options", "--engine.Compilation=false"])
        polybench_run(["--jvm", "interpreter/*.js"])
        polybench_run(["--native", "interpreter/*.js"])
        polybench_run(["--jvm", "compiler/*.js", "-w", "0", "-i", "10", "--metric=compilation-time"])
        polybench_run(["--native", "compiler/*.js", "-w", "0", "-i", "10", "--metric=compilation-time"])
        polybench_run(["--jvm", "compiler/*.js", "-w", "0", "-i", "10", "--metric=partial-evaluation-time"])
        polybench_run(["--native", "compiler/*.js", "-w", "0", "-i", "10", "--metric=partial-evaluation-time"])
        polybench_run(["--native", "warmup/*.js", "--metric=one-shot", "--mx-benchmark-args",
                       "--fork-count-file", fork_count_file])
        polybench_run(
            ["--jvm", "interpreter/jsinit.js", "-w", "0", "-i", "0", "--metric=none", "--mx-benchmark-args", "--fork-count-file", fork_count_file])
        polybench_run(
            ["--native", "interpreter/jsinit.js", "-w", "0", "-i", "0", "--metric=none", "--mx-benchmark-args", "--fork-count-file", fork_count_file])
        polybench_run(["--jvm", "interpreter/*.js", "--metric=metaspace-memory"])
        polybench_run(["--jvm", "interpreter/*.js", "--metric=application-memory"])
        polybench_run(["--jvm", "interpreter/*.js", "--metric=allocated-bytes", "-w", "40", "-i", "10", "--experimental-options", "--engine.Compilation=false"])
        polybench_run(["--native", "interpreter/*.js", "--metric=allocated-bytes", "-w", "40", "-i", "10", "--experimental-options", "--engine.Compilation=false"])
        polybench_run(["--jvm", "interpreter/*.js", "--metric=allocated-bytes", "-w", "40", "-i", "10"])
        polybench_run(["--native", "interpreter/*.js", "--metric=allocated-bytes", "-w", "40", "-i", "10"])
    if "instructions" in tags:
        assert mx_polybench.is_enterprise()
        polybench_run(["--native", "interpreter/*.js", "--metric=instructions", "--experimental-options", "--engine.Compilation=false",
                       "--mx-benchmark-args", "--fork-count-file", fork_count_file])


mx_polybench.register_polybench_language(mx_suite=_suite, language="js", distributions=["GRAALJS"])
mx_polybench.register_polybench_benchmark_suite(mx_suite=_suite, name="js", languages=["js"],
                                                benchmark_distribution="GRAALJS_POLYBENCH_BENCHMARKS",
                                                benchmark_file_filter=".*js", runner=js_polybench_runner,
                                                tags={"gate", "benchmark", "instructions"})
