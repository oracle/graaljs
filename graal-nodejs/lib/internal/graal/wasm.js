/*
 * Copyright (c) 2023, 2026, Oracle and/or its affiliates. All rights reserved.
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

if (typeof WebAssembly !== 'undefined') {
  const wasmStreamingCallback = graalExtension;
  const PromiseConstructor = Promise;
  const PromisePrototypeThen = Function.prototype.call.bind(Promise.prototype.then);
  const ObjectDefineProperty = Object.defineProperty;
  const ObjectSetPrototypeOf = Object.setPrototypeOf;
  const WebAssemblyModule = WebAssembly.Module;
  const WebAssemblyInstantiate = WebAssembly.instantiate;
  const SymbolIterator = Symbol.iterator;
  const StringPrototypeToWellFormed = Function.prototype.call.bind(String.prototype.toWellFormed);
  const TypeErrorConstructor = TypeError;

  const ToUSVString = value => StringPrototypeToWellFormed(`${value}`);

  const NormalizeCompileOptions = function(options) {
    if (options === undefined || options === null) {
      return undefined;
    }
    if ((typeof options !== 'object' && typeof options !== 'function')) {
      throw new TypeErrorConstructor('WebAssembly compile options must be an object');
    }

    const normalized = { builtins: undefined, importedStringConstants: undefined };
    const builtins = options.builtins;
    if (builtins !== undefined) {
      if (builtins === null || (typeof builtins !== 'object' && typeof builtins !== 'function')) {
        throw new TypeErrorConstructor('WebAssembly compile options builtins must be an object');
      }
      const normalizedBuiltins = ObjectSetPrototypeOf([], null);
      // Intentionally close the iterator if element conversion throws, as proposed in
      // https://github.com/whatwg/webidl/pull/1662 (not yet in the WebIDL specification).
      for (const builtin of builtins) {
        normalizedBuiltins[normalizedBuiltins.length] = ToUSVString(builtin);
      }
      normalized.builtins = {
        [SymbolIterator]: function() {
          let index = 0;
          return {
            next: function() {
              if (index < normalizedBuiltins.length) {
                return { value: normalizedBuiltins[index++], done: false };
              }
              return { value: undefined, done: true };
            },
          };
        },
      };
    }

    const importedStringConstants = options.importedStringConstants;
    if (importedStringConstants !== undefined && importedStringConstants !== null) {
      normalized.importedStringConstants = ToUSVString(importedStringConstants);
    }
    return normalized;
  };

  const CompileStreaming = function(source, errorPrefix, options, importObject) {
    // WebIDL converts Promise<Response> before later arguments, including for an existing Promise.
    const sourcePromise = new PromiseConstructor(function(resolve) {
      resolve(source);
    });
    // This internal promise must not consult user-modified constructors or species.
    ObjectDefineProperty(sourcePromise, 'constructor', { __proto__: null, value: undefined });
    let compileOptions;
    try {
      if (importObject !== undefined &&
          (importObject === null || (typeof importObject !== 'object' && typeof importObject !== 'function'))) {
        throw new TypeErrorConstructor('WebAssembly.instantiateStreaming(): Argument 1 must be an object');
      }
      compileOptions = NormalizeCompileOptions(options);
    } catch (error) {
      // Do not leak a rejected source promise when a later argument conversion fails.
      PromisePrototypeThen(sourcePromise, undefined, function() {});
      return new PromiseConstructor(function(resolve, reject) {
        reject(error);
      });
    }
    return new PromiseConstructor(function(resolve, reject) {
      PromisePrototypeThen(sourcePromise, function(response) {
        const resolver = function(buffer) {
          try {
            resolve(new WebAssemblyModule(buffer, compileOptions));
          } catch (err) {
            try {
              err.message = errorPrefix + err.message;
            } catch (ignore) {}
            reject(err);
          }
        };
        try {
          wasmStreamingCallback(response, resolver, reject);
        } catch (error) {
          reject(error);
        }
      }, reject);
    });
  };

  // These public builtins must not be constructible: use an arrow for compileStreaming;
  // the async function used for instantiateStreaming is already non-constructible.
  WebAssembly.compileStreaming = (source, options = undefined) => {
    return CompileStreaming(source, 'WebAssembly.compileStreaming(): ', options);
  };

  WebAssembly.instantiateStreaming = async function(source, importObject = undefined, options = undefined) {
    const module = await CompileStreaming(source, 'WebAssembly.instantiateStreaming(): ', options, importObject);
    const instance = await WebAssemblyInstantiate(module, importObject);
    return { module, instance };
  };
}
