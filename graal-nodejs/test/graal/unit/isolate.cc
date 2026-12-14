/*
 * Copyright (c) 2018, 2018, Oracle and/or its affiliates. All rights reserved.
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

#define SUITE Isolate

// Isolate::GetCurrent
// Isolate::Enter
// Isolate::Exit
// Isolate::GetData

EXPORT_TO_JS(BasicTest) {
    Isolate* isolate = Isolate::GetCurrent();
    if (isolate->GetData(0) != NULL) {
        Fail("Isolate->GetData() expected to return NULL");
    }

    isolate->Enter();
    isolate->Exit();

    if (isolate->GetData(0) != NULL) {
        Fail("Isolate->GetData() expected to return NULL");
    }
    args.GetReturnValue().Set(true);
}

#ifdef SUITE_INTERNALS
void RunNativeMicrotask(void* data) {
    Isolate* isolate = Isolate::GetCurrent();
    HandleScope scope(isolate);
    auto* persistent = static_cast<Global<Function>*>(data);
    Local<Function> callback = persistent->Get(isolate);
    delete persistent;

    Local<Value> embedderData = isolate->GetContinuationPreservedEmbedderData();
    [[maybe_unused]] auto result =
        callback->Call(isolate->GetCurrentContext(), Undefined(isolate), 1, &embedderData);
}
#endif

EXPORT_TO_JS(EnqueueNativeMicrotask) {
    Isolate* isolate = args.GetIsolate();
    auto* callback = new Global<Function>(isolate, args[0].As<Function>());
    isolate->EnqueueMicrotask(RunNativeMicrotask, callback);
}

#undef SUITE
