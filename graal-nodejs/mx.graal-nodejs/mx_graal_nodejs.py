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

import mx, mx_gate, mx_subst, mx_sdk, mx_sdk_vm, mx_sdk_vm_ng, mx_graal_js, os, tempfile
import mx_native
import mx_util

import mx_graal_nodejs_benchmark
import mx_truffle

from mx import TimeStampFile
from mx_gate import Task
from argparse import ArgumentParser
from os.path import exists, join, isdir, pathsep, sep
from mx_graal_js import get_jdk, is_wasm_available
from mx_sdk_vm_ng import is_nativeimage_ee

# re-export custom mx project classes, so they can be used from suite.py
from mx_sdk_vm_ng import StandaloneLicenses, NativeImageLibraryProject, DynamicPOMDistribution, DeliverableStandaloneArchive  # pylint: disable=unused-import

_suite = mx.suite('graal-nodejs')
_current_os = mx.get_os()
_is_windows = _current_os == 'windows'
_current_arch = mx.get_arch()
_config_files = [join(_suite.dir, f) for f in ('configure', 'configure.py')]
_generated_config_files = [join(_suite.dir, f) for f in ('config.gypi', 'config.status', 'configure.pyc', 'config.mk', 'icu_config.gypi')]
_core_module_snapshots = {
    '--binary': '.bin',
    #'--bytecode': '.bci',
}

class GraalNodeJsTags:
    allTests = 'all'
    unitTests = 'unit'
    windows = 'windows'  # we cannot run `node-gyp` in our CI unless we install the "Visual Studio Build Tools" (using the "Visual C++ build tools" workload)
    coverage = 'coverage'
    testnode = 'testnode'

def _graal_nodejs_post_gate_runner(args, tasks):
    _setEnvVar('NODE_INTERNAL_ERROR_CHECK', 'true')
    with Task('UnitTests', tasks, tags=[GraalNodeJsTags.allTests, GraalNodeJsTags.unitTests, GraalNodeJsTags.coverage], report=True) as t:
        if t:
            mx.command_function('build')(['--dependencies', 'TRUFFLE_JS_TESTS,TRUFFLENODE_TEST'])
            _setEnvVar('NODE_JVM_CLASSPATH', mx.classpath(['graal-js:TRUFFLE_JS_TESTS', 'graal-nodejs:TRUFFLENODE_TEST']))
            commonArgs = ['-ea', '-esa']
            unitTestDir = join(_suite.dir, 'test', 'graal')
            for dir_name in 'node_modules', 'build':
                p = join(unitTestDir, dir_name)
                if exists(p):
                    mx.rmtree(p)

            with tempfile.NamedTemporaryFile(delete=False, suffix='.json.gz') as fp:
                jsonResultsFile = fp.name
            testArgs = ['--', f'--json-results={jsonResultsFile}']
            try:
                npm(['--scripts-prepend-node-path=auto', 'install', '--nodedir=' + _suite.dir] + commonArgs, cwd=unitTestDir)
                npm(['--scripts-prepend-node-path=auto', 'test'] + commonArgs + testArgs, cwd=unitTestDir)
                if mx.suite('wasm', fatalIfMissing=False):
                    node(commonArgs + ['-e', 'console.log(WebAssembly)'])
                    # check that fetch API is available when WebAssembly is available
                    node(commonArgs + ['-e', 'FormData'])
                    # test that WebAssembly can be disabled using env. variables
                    _setEnvVar('NODE_POLYGLOT_OPTIONS', '--js.webassembly=false --experimental-options')
                    out = mx.OutputCapture()
                    node(commonArgs + ['-p', 'try { WebAssembly; } catch (e) { e.toString(); }'], out=out)
                    assert out.data.strip() == "ReferenceError: WebAssembly is not defined", out.data
                    _setEnvVar('NODE_POLYGLOT_OPTIONS', '')
                else:
                    out = mx.OutputCapture()
                    node(commonArgs + ['-p', 'try { WebAssembly; } catch (e) { e.toString(); }'], out=out)
                    assert out.data.strip() == "ReferenceError: WebAssembly is not defined", out.data

                mx_gate.make_test_report(jsonResultsFile, task=t.title)
            finally:
                os.unlink(jsonResultsFile)

    with Task('TestNpm', tasks, tags=[GraalNodeJsTags.allTests, GraalNodeJsTags.windows]) as t:
        if t:
            tmpdir = tempfile.mkdtemp()
            try:
                npm(['init', '-y'], cwd=tmpdir)
                npm(['install', '--scripts-prepend-node-path=true', '--nodedir=' + _suite.dir, 'microtime'], cwd=tmpdir)
                node(['-e', 'console.log(require("microtime").now());'], cwd=tmpdir)
            finally:
                mx.rmtree(tmpdir, ignore_errors=True)

    with Task('TestNpx', tasks, tags=[GraalNodeJsTags.allTests, GraalNodeJsTags.windows]) as t:
        if t:
            npx(['--package=cowsay', '--yes', 'cowsay', 'GraalVM rules!'])

    with Task('TestNodeInstrument', tasks, tags=[GraalNodeJsTags.allTests, GraalNodeJsTags.windows, GraalNodeJsTags.coverage]) as t:
        if t:
            mx.command_function('build')(['--dependencies', 'TRUFFLENODE_TEST'])
            testnodeInstrument([])

    suite = os.getenv('NODE_SUITE')
    if suite is not None:
        with Task('TestNode:' + suite, tasks, tags=[GraalNodeJsTags.testnode], report=True) as t:
            if t:
                max_heap = os.getenv('NODE_MAX_HEAP')
                part = os.getenv('NODE_PART')
                testnode((['-Xmx' + max_heap] if max_heap else []) +
                        [suite] +
                        ([part] if part else []))

mx_gate.add_gate_runner(_suite, _graal_nodejs_post_gate_runner)

class GraalNodeJsProject(mx.NativeProject):  # pylint: disable=too-many-ancestors
    def __init__(self, suite, name, deps, workingSets, results, output, **args):
        self.suite = suite
        self.name = name
        mx.NativeProject.__init__(self, suite, name, '', [], deps, workingSets, results, output, suite.dir, **args)

    def getBuildTask(self, args):
        return GraalNodeJsBuildTask(self, args)

    def getResults(self, replaceVar=mx_subst.results_substitutions):
        res = super().getResults(replaceVar)
        for result in res:
            if not exists(result):
                mx.warn(f'GraalNodeJsProject {self.name} in {self.suite.name} did not find {result}')
        return res


class GraalNodeJsBuildTask(mx.NativeBuildTask):
    def __init__(self, project, args):
        mx.NativeBuildTask.__init__(self, args, project)
        self._debug_mode = hasattr(self.args, 'debug') and self.args.debug
        self._out_dir = join(_suite.dir, 'out')
        self._build_dir = join(_suite.dir, 'out', 'Debug' if self._debug_mode else 'Release')

    def build(self):
        pre_ts = GraalNodeJsBuildTask._get_newest_ts(self.subject.getResults(), fatalIfMissing=False)

        build_env = os.environ.copy()
        resolved_toolchain = _resolve_graalos_toolchain() if _is_graalos_musl_swcfi_target() else None
        _prepare_build_env(build_env, resolved_toolchain=resolved_toolchain)

        debug = ['--debug'] if self._debug_mode else []
        shared_library = ['--enable-shared-library'] if hasattr(self.args, 'sharedlibrary') and self.args.sharedlibrary else []

        newest_config_file_ts = GraalNodeJsBuildTask._get_newest_ts(_config_files, fatalIfMissing=True)
        newest_generated_config_file_ts = GraalNodeJsBuildTask._get_newest_ts(_generated_config_files, fatalIfMissing=False)
        # Lazily generate config files only if `configure` and `configure.py` are older than the files they generate.
        # If we don't do this, the `Makefile` always considers `config.gypi` out of date, triggering a second, unnecessary configure.
        lazy_generator = ['--lazy-generator'] if newest_generated_config_file_ts.isNewerThan(newest_config_file_ts) else []

        if _is_windows:
            processDevkitRoot(env=build_env)
            _setEnvVar('PATH', pathsep.join([build_env['PATH']] + [mx.library(lib_name).get_path(True) for lib_name in ('NASM', 'NINJA')]), build_env)
            extra_flags = ['--ninja', '--dest-cpu=x64', '--openssl-no-asm']
        elif _is_graalos_musl_swcfi_target():
            extra_flags = ['--openssl-no-asm']
        else:
            extra_flags = []

        _mxrun(['python3', join(_suite.dir, 'configure'),
                '--partly-static',
                '--without-inspector',
                '--without-node-snapshot',
                '--without-node-code-cache',
                '--java-home', _java_home(forBuild=True)
                ] + debug + shared_library + lazy_generator + extra_flags,
                cwd=_suite.dir, print_cmd=True, env=build_env)

        quiet_build = mx.is_continuous_integration() and not mx.get_opts().verbose
        if _is_windows:
            verbose = ['-v'] if mx.get_opts().verbose else []
            # The custom env is not used to resolve the location of the executable
            _mxrun([join(mx.library('NINJA').get_path(True), 'ninja.exe')] + verbose + [f'-j{self.parallelism}', '-C', self._build_dir], print_cmd=True, quiet_if_successful=quiet_build, env=build_env)
        else:
            verbose = f"V={'1' if mx.get_opts().verbose else ''}"
            _mxrun([mx.gmake_cmd(), f'-j{self.parallelism}', verbose], cwd=_suite.dir, print_cmd=True, quiet_if_successful=quiet_build, env=build_env)

        # put headers for native modules into out/headers
        _setEnvVar('HEADERS_ONLY', '1', build_env)
        _mxrun(['python3', join('tools', 'install.py'), 'install', '--dest-dir', join('out', 'headers'), '--prefix', sep], quiet_if_successful=not mx.get_opts().verbose, env=build_env)

        if not _is_windows:
            # copy libjsig.so from the jdk for inclusion in the standalone and `mx node`
            libjsig_name = mx.add_lib_suffix(mx.add_lib_prefix('jsig'))
            mx_util.ensure_dir_exists(join(self._out_dir, 'lib'))
            if _is_graalos_musl_swcfi_target():
                musl_libjsig = join(_java_home(forBuild=True), 'lib', 'musl-swcfi', libjsig_name)
                if not exists(musl_libjsig):
                    mx.abort(
                        'GraalOS musl-swcfi build requires libjsig from the musl toolchain folder. '
                        f"Missing '{musl_libjsig}' in the build JDK."
                    )
                libjsig_src = musl_libjsig
            else:
                libjsig_src = join(_java_home(forBuild=True), 'lib', libjsig_name)
            mx.copyfile(libjsig_src, join(self._out_dir, 'lib', libjsig_name))

        post_ts = GraalNodeJsBuildTask._get_newest_ts(self.subject.getResults(), fatalIfMissing=True)
        mx.logv(f'Newest time-stamp before building: {pre_ts}\nNewest time-stamp after building: {post_ts}\nHas built? {post_ts.isNewerThan(pre_ts)}')
        built = post_ts.isNewerThan(pre_ts)
        return built

    def needsBuild(self, newestInput):
        return (True, None)  # Always try to build

    def supportsRebuildCheck(self):
        # We always try to build
        return False

    def clean(self, forBuild=False):
        if not forBuild:
            if _is_windows:
                if exists(self._build_dir):
                    mx.run([join(mx.library('NINJA').extract_path, 'ninja.exe'), '-C', self._build_dir, '-t', 'clean'])
            else:
                mx.run([mx.gmake_cmd(), 'clean'], nonZeroIsFatal=False, cwd=_suite.dir)
            for f in _generated_config_files:
                if exists(f):
                    mx.rmtree(f)

    @staticmethod
    def _get_newest_ts(files, fatalIfMissing=False):
        paths = []
        for f in files:
            if not exists(f):
                mx.abort_or_warn(f"Result file '{f}' does not exist", fatalIfMissing)
                return TimeStampFile(f)
            if isdir(f):
                for _root, _, _files in os.walk(f):
                    paths += [join(_root, _f) for _f in _files]
            else:
                paths.append(f)
        return TimeStampFile.newest(paths)


class GraalNodeJsArchiveProject(mx.ArchivableProject):
    def __init__(self, suite, name, deps, workingSets, theLicense, **args):
        for attr in ['outputDir', 'prefix', 'results']:
            setattr(self, attr, args.pop(attr))
            if getattr(self, attr, None) is None:
                mx.abort(f"Missing '{attr}' attribute", context=f'GraalNodeJsArchiveProject {name}')
        mx.ArchivableProject.__init__(self, suite, name, deps, workingSets, theLicense)

    def output_dir(self):
        return join(self.dir, self.outputDir)

    def archive_prefix(self):
        return self.prefix

    def getResults(self, replaceVar=mx._replaceResultsVar):
        return [join(self.output_dir(), res) for res in self.results]

class PreparsedCoreModulesProject(mx.ArchivableProject):
    def __init__(self, suite, name, deps, workingSets, theLicense, **args):
        self.outputDir = join(suite.dir, args['outputDir'])
        self.prefix = args['prefix']
        super().__init__(suite, name, deps, workingSets, theLicense)

    def getBuildTask(self, args):
        return PreparsedCoreModulesBuildTask(self, args, 1)

    def output_dir(self):
        return self.outputDir

    def archive_prefix(self):
        return self.prefix

    def getResults(self):
        return [join(self.output_dir(), 'node_snapshots.h')]

class PreparsedCoreModulesBuildTask(mx.ArchivableBuildTask):
    def __str__(self):
        return f'Snapshotting {self.subject}'

    def newestInput(self):
        relInputPaths = [join('lib', m) for m in self.modulesToSnapshot()] + \
                        [join('mx.graal-nodejs', 'mx_graal_nodejs.py'),
                         join('tools', 'js2c.py'),
                         join('tools', 'expand-js-modules.py'),
                         join('tools', 'snapshot2c.py'),
                         join('tools', 'js2c_macros', 'check_macros.py'),
                         join('tools', 'js2c_macros', 'notrace_macros.py')]
        absInputPaths = [join(_suite.dir, p) for p in relInputPaths]
        return mx.TimeStampFile.newest(absInputPaths)

    def needsBuild(self, newestInput):
        localNewestInput = self.newestInput()
        if newestInput is None or localNewestInput.isNewerThan(newestInput):
            newestInput = localNewestInput

        sup = mx.BuildTask.needsBuild(self, newestInput)
        if sup[0]:
            return sup
        reason = mx._needsUpdate(newestInput, self.subject.getResults()[0])
        if reason:
            return (True, reason)
        return (False, None)

    def modulesToSnapshot(self):
        if hasattr(self.args, "jdt") and self.args.jdt and not self.args.force_javac:
            return []

        brokenModules = []

        allModules = []
        modulePath = join(_suite.dir, 'lib')
        for root, _, files in os.walk(modulePath, followlinks=False):
            for name in (f for f in files if f.endswith('.js')):
                relname = os.path.relpath(join(root, name), modulePath)
                allModules.append(relname)

        return set(allModules).difference(set(brokenModules))

    def build(self):
        outputDir = self.subject.output_dir()
        snapshotToolDistribution = 'graal-js:TRUFFLE_JS_SNAPSHOT_TOOL'

        moduleSet = self.modulesToSnapshot()

        outputDirBin = join(outputDir, 'lib')
        mx_util.ensure_dir_exists(outputDirBin)

        macroFiles = [join('tools', 'js2c_macros', 'check_macros.py')]
        # DTrace is disabled explicitly by the --without-dtrace option
        # ETW is enabled by default only on Windows
        if not _is_windows:
            macroFiles.append(join('tools', 'js2c_macros', 'notrace_macros.py'))

        mx.run(['python3', join('tools', 'expand-js-modules.py'), outputDir] + [join('lib', m) for m in moduleSet] + macroFiles,
               cwd=_suite.dir)
        if moduleSet and _core_module_snapshots:
            mx.run_java([
                    '-cp', mx.classpath([snapshotToolDistribution]),
                    '-Dpolyglot.engine.WarnInterpreterOnly=false',
                    mx.distribution(snapshotToolDistribution).mainClass,
                    *_core_module_snapshots,
                    '--wrapped',
                    '--outdir=' + outputDirBin,
                    '--indir=' + outputDirBin,
                    *['--file=' + m for m in moduleSet],
                ], cwd=outputDirBin)
        snapshotFiles = [join('lib', m + ext) for m in moduleSet for ext in _core_module_snapshots.values()]
        mx.run(['python3', join(_suite.dir, 'tools', 'snapshot2c.py'), 'node_snapshots.h'] + snapshotFiles, cwd=outputDir)

    def clean(self, forBuild=False):
        outputDir = self.subject.output_dir()
        if not forBuild and os.path.exists(outputDir):
            mx.rmtree(outputDir)

def node_gyp(args, nonZeroIsFatal=True, out=None, err=None, cwd=None):
    return node([join(_suite.dir, 'deps', 'npm', 'node_modules', 'node-gyp', 'bin', 'node-gyp.js')] + args, nonZeroIsFatal=nonZeroIsFatal, out=out, err=err, cwd=cwd)

def npm(args, nonZeroIsFatal=True, out=None, err=None, cwd=None):
    return node([join(_suite.dir, 'deps', 'npm', 'bin', 'npm-cli.js')] + args, nonZeroIsFatal=nonZeroIsFatal, out=out, err=err, cwd=cwd)

def npx(args, nonZeroIsFatal=True, out=None, err=None, cwd=None):
    return node([join(_suite.dir, 'deps', 'npm', 'bin', 'npx-cli.js')] + args, nonZeroIsFatal=nonZeroIsFatal, out=out, err=err, cwd=cwd)

def run_nodejs(vmArgs, runArgs, nonZeroIsFatal=True, out=None, err=None, cwd=None):
    return node(vmArgs + runArgs, nonZeroIsFatal=nonZeroIsFatal, out=out, err=err, cwd=cwd)

def node(args, add_graal_vm_args=True, nonZeroIsFatal=True, out=None, err=None, cwd=None):
    return mx.run(prepareNodeCmdLine(args, add_graal_vm_args), nonZeroIsFatal=nonZeroIsFatal, out=out, err=err, cwd=cwd)

def testnodeInstrument(args, nonZeroIsFatal=True, out=None, err=None, cwd=None):
    instrument_mp = mx.classpath(['TRUFFLENODE_TEST'])
    _setEnvVar('NODE_JVM_MODULE_PATH', instrument_mp)
    _setEnvVar('NODE_JVM_OPTIONS', ' '.join(['-ea', '--add-exports=org.graalvm.js/com.oracle.truffle.js.nodes.instrumentation=com.oracle.truffle.trufflenode.test']))
    test = join(_suite.dir, 'test', 'graal', 'instrument', 'async-test.js')
    node(['--experimental-options', '--testing-agent', test], nonZeroIsFatal=nonZeroIsFatal, out=out, err=err, cwd=cwd)
    node(['--experimental-options', '--broken-instrument', '-e', '6*7'], nonZeroIsFatal=nonZeroIsFatal, out=out, err=err, cwd=cwd)
    node(['--experimental-options', '--coverage-like-instrument', '-e', '6*7'], nonZeroIsFatal=nonZeroIsFatal, out=out, err=err, cwd=cwd)

def testnode(args, nonZeroIsFatal=True, out=None, err=None, cwd=None):
    mode, vmArgs, progArgs, _ = setupNodeEnvironment(args)
    if mode == 'Debug':
        progArgs += ['-m', 'debug']
    extraArgs = ['-Xmx8g'] if not any(vmArg.startswith('-Xmx') for vmArg in vmArgs) else []
    _setEnvVar('NODE_JVM_OPTIONS', ' '.join(['-ea', '-Xrs'] + extraArgs + vmArgs))
    _setEnvVar('NODE_STACK_SIZE', '4000000')
    _setEnvVar('NODE_INTERNAL_ERROR_CHECK', 'true')
    return mx.run(['python3', join('tools', 'test.py')] + progArgs, nonZeroIsFatal=nonZeroIsFatal, out=out, err=err, cwd=(_suite.dir if cwd is None else cwd))

def setLibraryPath(java_home):
    """
    Adds $JAVA_HOME/lib to LD_LIBRARY_PATH or the OS equivalent thereof.
    Ensures libjsig is found in single executable application (SEA) tests that copy the node executable to a temp dir.
    """
    if _current_os == 'windows':
        library_path = join(java_home, 'bin')
    else:
        library_path = join(java_home, 'lib')

    if not exists(library_path):
        return

    if _current_os == 'windows':
        library_path_env_var = 'PATH'
    elif _current_os == 'darwin':
        library_path_env_var = 'DYLD_LIBRARY_PATH'
    else:
        library_path_env_var = 'LD_LIBRARY_PATH'

    if library_path_env_var in os.environ:
        library_path += pathsep + os.environ[library_path_env_var]

    _setEnvVar(library_path_env_var, library_path)

def processDevkitRoot(env=None):
    assert _is_windows
    _env = env or os.environ
    devkit_root = _env.get('DEVKIT_ROOT')
    if devkit_root is not None:
        _setEnvVar('GYP_MSVS_OVERRIDE_PATH', devkit_root, _env)
        _setEnvVar('PATH', f"{join(devkit_root, 'VC', 'bin', 'x64')}{pathsep}{_env['PATH']}", _env)
        _setEnvVar('WINDOWSSDKDIR', join(devkit_root, '10'), _env)
        _setEnvVar('VCINSTALLDIR', fr'{devkit_root}\VC')
        _setEnvVar('INCLUDE', r'{devkit}\VC\include;{devkit}\VC\atlmfc\include;{devkit}\10\include\shared;{devkit}\10\include\ucrt;{devkit}\10\include\um;{devkit}\10\include\winrt;{prev}'.format(devkit=devkit_root, prev=_env['INCLUDE']), _env)
        _setEnvVar('LIB', r'{devkit}\VC\lib\x64;{devkit}\VC\atlmfc\lib\x64;{devkit}\10\lib\x64;{prev}'.format(devkit=devkit_root, prev=_env['LIB']), _env)
        devkit_version = _env.get('DEVKIT_VERSION')
        if devkit_version is not None:
            _setEnvVar('GYP_MSVS_VERSION', devkit_version, _env)

def _get_selected_multitarget_libc():
    try:
        full_spec = mx_native.TargetSelection.get_selection()
    except BaseException:  # pylint: disable=broad-except
        return None
    if not full_spec:
        return None
    target = full_spec[0]
    libc = target.libc
    if target.variant is not None:
        libc = f'{libc}-{target.variant}'
    return libc

def _is_graalos_musl_swcfi_target():
    selected_libc = _get_selected_multitarget_libc()
    return selected_libc == 'musl-swcfi'

def _get_graalos_toolchain_from_jdk_homes():
    java_homes = []
    build_jdk = get_jdk(forBuild=True)
    if build_jdk is not None:
        java_homes.append(build_jdk.home)
    env_java_home = mx.get_env('JAVA_HOME')
    if env_java_home is not None:
        java_homes.append(env_java_home)
    bootstrap_graalvm = mx.get_env('BOOTSTRAP_GRAALVM')
    if bootstrap_graalvm is not None:
        java_homes.append(bootstrap_graalvm)

    seen = set()
    for java_home in java_homes:
        normalized_home = os.path.realpath(java_home)
        if normalized_home in seen:
            continue
        seen.add(normalized_home)
        toolchain = join(normalized_home, 'lib', 'toolchains', 'musl-swcfi')
        if exists(toolchain):
            return toolchain, normalized_home
    return None, None

def _resolve_graalos_toolchain():
    toolchain, source_home = _get_graalos_toolchain_from_jdk_homes()
    if toolchain is not None:
        mx.logv(f'Using GraalOS musl-swcfi toolchain from {source_home}')
        return toolchain

    if mx.suite('sandbox-toolchains', fatalIfMissing=False):
        toolchain = mx_subst.path_substitutions.substitute('<path:sandbox-toolchains:SANDBOXED_MUSL_TOOLCHAIN>/toolchains/musl-swcfi')
        if exists(toolchain):
            mx.logv(f'Using GraalOS musl-swcfi toolchain from sandbox-toolchains: {toolchain}')
            return toolchain

    mx.abort('Could not find a GraalOS musl-swcfi toolchain for the selected linux-amd64-musl-swcfi target. '
             'Looked in the build JDK/JAVA_HOME lib/toolchains/musl-swcfi, then BOOTSTRAP_GRAALVM, then sandbox-toolchains.')

def _prepare_build_env(build_env=None, resolved_toolchain=None):
    env = build_env or os.environ

    # GR-59703: Migrate sun.misc.* usages.
    for flags_var in ('CXXFLAGS', 'CFLAGS'):
        other_flags = env.get(flags_var)
        java_version = mx_sdk_vm_ng.get_bootstrap_graalvm_jdk_version().parts[0]
        _setEnvVar(flags_var, f"-DJAVA_FEATURE_VERSION={java_version}{' ' + other_flags if other_flags else ''}", env)

    if resolved_toolchain is not None:
        toolchain_bin = join(resolved_toolchain, 'bin')
        existing_path = env.get('PATH')
        _setEnvVar('PATH', pathsep.join([toolchain_bin, existing_path]) if existing_path else toolchain_bin, env)

        target_toolchain_env = {
            'CC': join(toolchain_bin, 'clang'),
            'CXX': join(toolchain_bin, 'clang++'),
            'AR': join(toolchain_bin, 'llvm-ar'),
            'LD': join(toolchain_bin, 'ld.lld'),
            'RANLIB': join(toolchain_bin, 'llvm-ranlib'),
            'NM': join(toolchain_bin, 'llvm-nm'),
        }
        for env_var, tool_path in target_toolchain_env.items():
            _setEnvVar(env_var, tool_path, env)
        _setEnvVar('CC_target', target_toolchain_env['CC'], env)
        _setEnvVar('CXX_target', target_toolchain_env['CXX'], env)

        clang_runtime_lib_dir = _find_clang_runtime_lib_dir(resolved_toolchain)
        if clang_runtime_lib_dir is not None:
            atomic_shim_lib_dir = _ensure_libatomic_shim_dir(clang_runtime_lib_dir)
            _prepend_env_flags('LDFLAGS', f'-L{atomic_shim_lib_dir}', env)
            _prepend_env_flags('LDFLAGS_host', f'-L{atomic_shim_lib_dir}', env)
            _prepend_env_flags('LDFLAGS', f'-L{clang_runtime_lib_dir}', env)
            _prepend_env_flags('LDFLAGS_host', f'-L{clang_runtime_lib_dir}', env)
            _prepend_env_path('LD_LIBRARY_PATH', atomic_shim_lib_dir, env)
            _prepend_env_path('LD_LIBRARY_PATH', clang_runtime_lib_dir, env)

    if _current_os == 'darwin' and _current_arch == 'amd64':
        min_version = env.get('MACOSX_DEPLOYMENT_TARGET')
        if min_version:
            # override MACOSX_DEPLOYMENT_TARGET in common.gypi
            for flags_var in ('CXXFLAGS', 'CFLAGS', 'LDFLAGS'):
                other_flags = env.get(flags_var)
                _setEnvVar(flags_var, f"-mmacosx-version-min={min_version}{' ' + other_flags if other_flags else ''}", env)

def _find_clang_runtime_lib_dir(resolved_toolchain):
    clang_lib_root = join(os.path.dirname(resolved_toolchain), 'llvm', 'lib', 'clang')
    if not exists(clang_lib_root) or not isdir(clang_lib_root):
        return None

    for version in sorted(os.listdir(clang_lib_root), reverse=True):
        runtime_dir = join(clang_lib_root, version, 'lib', 'x86_64-unknown-linux-musl_swcfi')
        if exists(join(runtime_dir, 'libclang_rt.atomic.so')):
            return runtime_dir
    return None

def _ensure_libatomic_shim_dir(clang_runtime_lib_dir):
    shim_dir = join(_suite.dir, 'out', 'toolchain-linker-shims')
    mx_util.ensure_dir_exists(shim_dir)

    target_atomic_lib = join(clang_runtime_lib_dir, 'libclang_rt.atomic.so')
    shim_atomic_lib = join(shim_dir, 'libatomic.so')

    if os.path.lexists(shim_atomic_lib):
        if os.path.islink(shim_atomic_lib):
            current_target = os.readlink(shim_atomic_lib)
            if current_target == target_atomic_lib:
                return shim_dir
        os.unlink(shim_atomic_lib)

    os.symlink(target_atomic_lib, shim_atomic_lib)
    return shim_dir

def _prepend_env_flags(name, flags, env):
    existing_flags = env.get(name)
    _setEnvVar(name, f"{flags}{' ' + existing_flags if existing_flags else ''}", env)

def _prepend_env_path(name, path, env):
    existing_path = env.get(name)
    _setEnvVar(name, pathsep.join([path, existing_path]) if existing_path else path, env)

def setupNodeEnvironment(args, add_graal_vm_args=True):
    args = args if args else []
    mode, vmArgs, progArgs, standalone = _parseArgs(args)

    _prepare_build_env()
    if _is_windows:
        processDevkitRoot()

    if standalone:
        standalone_dists = {
            'native': 'graal-nodejs:GRAALNODEJS_NATIVE_STANDALONE',
            'jvm': 'graal-nodejs:GRAALNODEJS_JVM_STANDALONE',
        }
        if standalone in standalone_dists:
            standalone_dists = {standalone: standalone_dists[standalone]}

        for standalone_dist_name in standalone_dists.values():
            standalone_dist = mx.dependency(standalone_dist_name, fatalIfMissing=False)
            if standalone_dist is not None:
                standalone_home = standalone_dist.get_output()
                nodeExe = join(standalone_home, 'bin', 'node')
                if exists(nodeExe):
                    mx.logv(f"Using {standalone} nodejs standalone found at {standalone_home}.")
                    return mode, vmArgs, progArgs, nodeExe

        mx.warn(f"Could not find {standalone} nodejs standalone. Falling back to default `mx node` command.\n" +
                "You may need to build the standalone distribution(s) and dynamically import '/substratevm,/wasm' (e.g., using `mx --env svm node`).")

    nodeExe = join(_suite.dir, 'out', mode, 'node')

    if mx.suite('substratevm', fatalIfMissing=False) is not None and _prepare_svm_env():
        setLibraryPath(_java_home(forBuild=True))
        return mode, vmArgs, progArgs, nodeExe

    # Running on the JVM.
    if mx.suite('compiler', fatalIfMissing=False) is not None:
        vmArgs = ['-XX:+UnlockExperimentalVMOptions', '-XX:+EnableJVMCI', '--add-exports=java.base/jdk.internal.misc=jdk.graal.compiler'] + vmArgs
    elif not any(x.startswith('-Dpolyglot.engine.WarnInterpreterOnly') for x in vmArgs + get_jdk(forBuild=True).java_args):
        vmArgs += ['-Dpolyglot.engine.WarnInterpreterOnly=false']

    java_home = _java_home()
    setLibraryPath(java_home)

    node_jvm_mp = (os.environ['NODE_JVM_MODULE_PATH'] + pathsep) if 'NODE_JVM_MODULE_PATH' in os.environ else ''
    node_mp = node_jvm_mp + mx.classpath(['TRUFFLENODE']
        + mx_truffle.resolve_truffle_dist_names()
        + (['tools:CHROMEINSPECTOR', 'tools:TRUFFLE_PROFILER', 'tools:INSIGHT', 'tools:INSIGHT_HEAP'] if mx.suite('tools', fatalIfMissing=False) is not None else [])
        + (['wasm:WASM'] if mx.suite('wasm', fatalIfMissing=False) is not None else []))
    _setEnvVar('NODE_JVM_MODULE_PATH', node_mp)
    _setEnvVar('JAVA_HOME', java_home)  # when running with the Graal compiler, setting `$JAVA_HOME` to the GraalJDK should be done after calling `mx.classpath()`, which resets `$JAVA_HOME` to the value of the `--java-home` mx cmd line argument

    prevPATH = os.environ['PATH']
    _setEnvVar('PATH', f"{join(_suite.mxDir, 'fake_launchers')}{pathsep}{prevPATH}")

    return mode, vmArgs, progArgs, nodeExe

def makeInNodeEnvironment(args):
    _, vmArgs, progArgs, _ = setupNodeEnvironment(args)
    _setEnvVar('NODE_JVM_OPTIONS', ' '.join(vmArgs))
    quiet_build = mx.is_continuous_integration() and not mx.get_opts().verbose
    if _is_windows:
        _mxrun([join('.', 'vcbuild.bat'),
                'noprojgen',
                'nobuild',
                'java-home', _java_home()
            ] + progArgs, cwd=_suite.dir)
    else:
        _mxrun([mx.gmake_cmd()] + progArgs, cwd=_suite.dir, quiet_if_successful=quiet_build)

def prepareNodeCmdLine(args, add_graal_vm_args=True):
    '''run a Node.js program or shell
        --debug to run in debug mode (provided that you build it)
    '''
    _, vmArgs, progArgs, nodeExe = setupNodeEnvironment(args, add_graal_vm_args)

    if mx_gate.get_jacoco_agent_args():
        # The node launcher (i.e., JNI) does not support @argfile vm args, so we have to expand them to ordinary args
        def expandArgFile(arg):
            if arg.startswith('@'):
                with open(arg[1:], 'r', encoding='utf-8') as f:
                    return f.readlines()
            assert arg[0] == '-', arg
            return [arg]
        def expandArgs(args):
            return [arg for expandedArg in (expandArgFile(arg) for arg in args) for arg in expandedArg]

        # use absolute path for jacoco destfile to allow changing the working directory
        mx_gate.JACOCO_EXEC = join(_suite.dir, 'jacoco.exec')

        vmArgs += expandArgs(mx_gate.get_jacoco_agent_args())

    # inherit any NODE_JVM_OPTIONS from the parent process
    vmArgs += [parentVmArg for parentVmArg in os.environ.get('NODE_JVM_OPTIONS', '').split() if not parentVmArg in vmArgs]

    _setEnvVar('NODE_JVM_OPTIONS', ' '.join(vmArgs))
    return [nodeExe] + progArgs

def parse_js_args(args):
    vmArgs, progArgs = mx_graal_js.parse_js_args(args)
    return vmArgs, progArgs

def _mxrun(args, cwd=_suite.dir, print_cmd=False, quiet_if_successful=False, env=None):
    out = mx.OutputCapture() if quiet_if_successful else None
    if print_cmd:
        mx.log(f"Running '{' '.join(args)}'")
    status = mx.run(args, nonZeroIsFatal=False, cwd=cwd, out=out, err=out, env=env)
    if status:
        if quiet_if_successful:
            mx.log(out.data)
        mx.abort(status)

def _setEnvVar(name, val, env=None):
    _env = env or os.environ
    if val:
        mx.logv(f'Setting environment variable {name}={val}')
        _env[name] = val

def _java_home(forBuild=False):
    return get_jdk(forBuild=forBuild).home

def _has_jvmci(forBuild=False):
    return get_jdk(forBuild=forBuild).tag == 'jvmci'

def _parseArgs(args):
    parser = ArgumentParser(prog='mx node', allow_abbrev=False, add_help=False)
    parser.add_argument('--debug', action='store_true', help='Run in debug mode')
    parser.add_argument('--standalone', action='store_const', const='any', help='Run standalone')
    parser.add_argument('--standalone=native', dest='standalone', action='store_const', const='native', help='Run native standalone')
    parser.add_argument('--standalone=jvm', dest='standalone', action='store_const', const='jvm', help='Run jvm standalone')
    opts, arguments = parser.parse_known_args(args)

    standalone = opts.standalone
    if opts.debug:
        mx.log('Running in debug mode. The --debug argument is handled by mx and not passed as program argument')
        mode = 'Debug'
    else:
        mode = 'Release'

    vmArgs, progArgs = parse_js_args(arguments)
    if mx.suite('compiler', fatalIfMissing=False):
        import mx_compiler
        vmArgsBefore = vmArgs
        vmArgs = mx_compiler._parseVmArgs(vmArgs)
        # Filter out ObjdumpExecutables, unless explicitly specified, since it may not be recognized by SVM (GR-50195)
        vmArgs = vmArgs if any(arg.startswith('-Djdk.graal.ObjdumpExecutables=') for arg in vmArgsBefore) else [arg for arg in vmArgs if not arg.startswith('-Djdk.graal.ObjdumpExecutables=')]
    else:
        vmArgs += mx.java_debug_args()

    for arg in ['-d64', '-server']:
        if arg in vmArgs:
            mx.logv(f'[_parseArgs] removing {arg} from vmArgs')
            vmArgs.remove(arg)

    mx.logv(f'[_parseArgs] mode: {mode}')
    mx.logv(f'[_parseArgs] vmArgs: {vmArgs}')
    mx.logv(f'[_parseArgs] progArgs: {progArgs}')
    mx.logv(f'[_parseArgs] standalone: {standalone}')

    return mode, vmArgs, progArgs, standalone

def overrideBuild():
    def build(args):
        # add custom build arguments
        parser = ArgumentParser(prog='mx build')
        parser.add_argument('--debug', action='store_true', dest='debug', help='build in debug mode')
        mx.build(args, parser)
        return 0

    mx.update_commands(_suite, {
        'build' : [build, ''],
    })

if _suite.primary:
    overrideBuild()

def _prepare_svm_env():
    libgraal_nodejs_filename = mx.add_lib_suffix(mx.add_lib_prefix('graal-nodejs'))
    nodejs_standalone_dist = mx.dependency('graal-nodejs:GRAALNODEJS_NATIVE_STANDALONE', fatalIfMissing=False)
    if nodejs_standalone_dist is not None:
        standalone_home = nodejs_standalone_dist.get_output()
        libgraal_nodejs = join(standalone_home, 'lib', libgraal_nodejs_filename)
    else:
        mx.warn("Not running on native standalone since GRAALNODEJS_NATIVE_STANDALONE distribution is not available")

        graalvm_home = mx_sdk_vm.graalvm_home()
        libgraal_nodejs = join(graalvm_home, 'languages', 'nodejs', 'lib', libgraal_nodejs_filename)

    if not exists(libgraal_nodejs):
        mx.warn(f"Cannot find graal-nodejs library in '{libgraal_nodejs}'.\nDid you forget to build it (e.g., using 'mx --env svm build')? Running on the JVM.")
        # fall back to the jvm
        return False

    _setEnvVar('NODE_JVM_LIB', libgraal_nodejs)
    return True

def mx_post_parse_cmd_line(args):
    mx_graal_nodejs_benchmark.register_nodejs_vms()

# Functions called from suite.py

def graalnodejs_standalone_deps():
    include_truffle_runtime = not mx.env_var_to_bool("EXCLUDE_TRUFFLE_RUNTIME")
    deps = mx_truffle.resolve_truffle_dist_names(use_optimized_runtime=include_truffle_runtime)
    if is_wasm_available():
        deps += ['wasm:WASM']
    return deps

def libgraalnodejs_dynamic_build_args():
    image_build_args = libgraalnodejs_dynamic_build_args_common()
    if _is_graalos_musl_swcfi_target():
        image_build_args += ['-H:+GraalOS']
    if is_nativeimage_ee():
        image_build_args += libgraalnodejs_dynamic_build_args_ee()
    return image_build_args

def libgraalnodejs_dynamic_build_args_common():
    image_build_args = []
    if mx_sdk_vm_ng.get_bootstrap_graalvm_jdk_version() >= mx.VersionSpec("25") and is_wasm_available():
        image_build_args.append('--add-modules=jdk.incubator.vector')
        if mx_sdk_vm_ng.get_bootstrap_graalvm_jdk_version() < mx.VersionSpec("25.2"):
            image_build_args.extend(['-H:+UnlockExperimentalVMOptions', '-H:+VectorAPISupport'])
    return image_build_args

def libgraalnodejs_dynamic_build_args_ee():
    image_build_args = []
    if not mx.is_windows():
        image_build_args.extend([
            '-H:+AuxiliaryEngineCache',
            '-H:ReservedAuxiliaryImageBytes=2145482548',
        ])
        # GR-64948: On GraalVM 21 some Native Image stable options are incorrectly detected as experimental
        if mx_sdk_vm_ng.get_bootstrap_graalvm_jdk_version() < mx.VersionSpec("25"):
            image_build_args = ['-H:+UnlockExperimentalVMOptions', *image_build_args, '-H:-UnlockExperimentalVMOptions']
    return image_build_args

mx_sdk.register_graalvm_component(mx_sdk.GraalVmLanguage(
    suite=_suite,
    name='Graal.nodejs',
    short_name='njs',
    dir_name='nodejs',
    license_files=[],
    third_party_license_files=[],
    dependencies=[
        'Graal.js',
        'Graal.nodejs license files',
    ],
    truffle_jars=[
        'graal-nodejs:TRUFFLENODE',
        'sdk:MAVEN_DOWNLOADER',
        *(['wasm:WASM'] if is_wasm_available() else []),
    ],
    support_distributions=[
        'graal-nodejs:TRUFFLENODE_GRAALVM_SUPPORT',
    ],
    provided_executables=[
        'bin/<exe:node>',
        'bin/<cmd:npm>',
        'bin/<cmd:npx>',
    ],
    polyglot_lib_build_args=['--language:nodejs'],
    polyglot_lib_jar_dependencies=['graal-nodejs:TRUFFLENODE'],
    library_configs=[
        mx_sdk_vm.LibraryConfig(
            destination='lib/<lib:graal-nodejs>',
            jar_distributions=[
                'graal-nodejs:TRUFFLENODE',
                *(['wasm:WASM'] if is_wasm_available() else []),
            ],
            build_args=[
                '--tool:all',
                '--language:nodejs',
                '-Dgraalvm.libpolyglot=true',  # `lib:graal-nodejs` should be initialized like `lib:polyglot` (GR-10038)
                *(['--language:wasm'] if is_wasm_available() else []),
                # Disable JLine FFM provider at native image build time (node launcher does not use jline)
                "-Dorg.graalvm.shadowed.org.jline.terminal.ffm.disable=true",
            ] + libgraalnodejs_dynamic_build_args_common(),
            build_args_enterprise=libgraalnodejs_dynamic_build_args_ee(),
            home_finder=True,
        ),
    ],
    has_polyglot_lib_entrypoints=True,
    stability="supported",
))

mx_sdk.register_graalvm_component(mx_sdk.GraalVmLanguage(
    suite=_suite,
    name='Graal.nodejs license files',
    short_name='njsl',
    dir_name='nodejs',
    license_files=['LICENSE_GRAALNODEJS.txt'],
    third_party_license_files=['THIRD_PARTY_LICENSE_GRAALNODEJS.txt'],
    dependencies=[],
    truffle_jars=[],
    support_distributions=[
        'graal-nodejs:TRUFFLENODE_GRAALVM_LICENSES',
    ],
    priority=5,
    stability="supported",
))


mx.update_commands(_suite, {
    'node' : [node, ''],
    'npm' : [npm, ''],
    'npx' : [npx, ''],
    'node-gyp' : [node_gyp, ''],
    'testnode' : [testnode, ''],
    'testnodeinstrument' : [testnodeInstrument, ''],
    'makeinnodeenv' : [makeInNodeEnvironment, ''],
})
