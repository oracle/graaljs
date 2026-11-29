/*
 * Copyright (c) 2020, 2026, Oracle and/or its affiliates. All rights reserved.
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
package com.oracle.truffle.js.test.interop;

import static com.oracle.truffle.js.lang.JavaScriptLanguage.ID;
import static com.oracle.truffle.js.test.JSTest.assertThrows;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.lang.reflect.Proxy;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntBinaryOperator;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.proxy.ProxyExecutable;
import org.junit.Test;

import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.runtime.JSContextOptions;
import com.oracle.truffle.js.runtime.JSErrorType;
import com.oracle.truffle.js.test.JSTest;
import com.oracle.truffle.js.test.interop.JSONStringifyInteropTest.InvocableMemberObject;

public class JavaScriptHostInteropTest {

    public interface MyHostIntf {
        int foo(int value);

        Map<?, ?>[] bounce(Map<?, ?>[] mapList);

        void write(String a, String b, String c);
    }

    public static class MyHostObj implements MyHostIntf {
        @Override
        public int foo(int value) {
            return value;
        }

        @Override
        public Map<?, ?>[] bounce(Map<?, ?>[] mapList) {
            return mapList;
        }

        @Override
        public void write(@SuppressWarnings("unused") String a, @SuppressWarnings("unused") String b, @SuppressWarnings("unused") String c) {
        }
    }

    @Test
    public void testHostMethodCallWithJSReceiver() {
        testHostMethodCallWithJSReceiver("(receiver, value) => receiver.foo(value)");
    }

    @Test
    public void testHostMethodCallWithOptionalReceiver() {
        testHostMethodCallWithJSReceiver("(receiver, value) => (receiver?.foo)(value)");
    }

    private static void testHostMethodCallWithJSReceiver(String callSource) {
        for (String jsReceiverSource : List.of("({ foo: host.foo })", "new Proxy({}, { get: (target, key) => host[key] })")) {
            for (boolean hostFirst : new boolean[]{true, false}) {
                try (Context context = JSTest.newContextBuilder().allowHostAccess(HostAccess.ALL).build()) {
                    MyHostObj host = new MyHostObj();
                    context.getBindings(ID).putMember("host", host);
                    Value jsReceiver = context.eval(ID, jsReceiverSource);
                    Value call = context.eval(ID, callSource);
                    Object first = hostFirst ? host : jsReceiver;
                    Object second = hostFirst ? jsReceiver : host;
                    assertEquals(41, call.execute(first, 41).asInt());
                    assertEquals(42, call.execute(second, 42).asInt());
                    assertEquals(43, call.execute(first, 43).asInt());
                }
            }
        }
    }

    @Test
    public void testBoundHostMethodCall() {
        try (Context context = JSTest.newContextBuilder().allowHostAccess(HostAccess.ALL).build()) {
            MyHostObj host = new MyHostObj();
            context.getBindings(ID).putMember("host", host);
            Value jsReceiver = context.eval(ID, "({})");
            Value bind = context.eval(ID, "(receiver, value) => Function.prototype.bind.call(host.foo, receiver, value)");
            Value call = context.eval(ID, "f => f()");
            Value boundHost = bind.execute(host, 41);
            Value boundJS = bind.execute(jsReceiver, 42);
            assertEquals(41, call.execute(boundHost).asInt());
            assertEquals(42, call.execute(boundJS).asInt());
            assertEquals(41, call.execute(boundHost).asInt());

            Value rebind = context.eval(ID, "(f, receiver) => Function.prototype.bind.call(f, receiver)");
            assertEquals(41, call.execute(rebind.execute(boundHost, jsReceiver)).asInt());
            assertEquals(42, call.execute(rebind.execute(boundJS, host)).asInt());
        }
    }

    @Test
    public void testForeignCallCacheTransitions() {
        try (Context context = JSTest.newContextBuilder().allowHostAccess(HostAccess.ALL).option(
                        JSContextOptions.NASHORN_COMPATIBILITY_MODE_NAME, "true").build()) {
            context.getBindings(ID).putMember("host", new MyHostObj());
            context.getBindings(ID).putMember("foreignFunction", (ProxyExecutable) args -> args[0].asInt() + 100);
            Value pairs = context.eval(ID, """
                            var executable = {foo: foreignFunction};
                            var missing = {__noSuchMethod__: function(name, value) {
                                if (this !== missing || name !== 'foo') throw new Error('wrong receiver or key');
                                return value + 200;
                            }};
                            [[executable, host, 142, 42], [host, executable, 42, 142],
                             [executable, missing, 142, 242], [missing, executable, 242, 142],
                             [host, missing, 42, 242], [missing, host, 242, 42]];
                            """);
            for (int i = 0; i < pairs.getArraySize(); i++) {
                Value pair = pairs.getArrayElement(i);
                Value call = context.eval(ID, "(function call" + i + "(receiver) { return receiver.foo(42); })");
                for (int j = 0; j < 3; j++) {
                    assertEquals(pair.getArrayElement(2).asInt(), call.execute(pair.getArrayElement(0)).asInt());
                    assertEquals(pair.getArrayElement(3).asInt(), call.execute(pair.getArrayElement(1)).asInt());
                }
            }
        }
    }

    @Test
    public void testNamedForeignCallsAcrossArities() {
        try (Context context = JSTest.newContextBuilder().build()) {
            Object foreign = new InvocableMemberObject(Map.of("foo", 42, "bar", 43));
            Value jsReceiver = context.eval(ID, "({foo() { return 42; }, bar() { return 43; }})");
            for (String key : List.of("foo", "bar")) {
                int expected = key.equals("foo") ? 42 : 43;
                for (String args : List.of("", "1", "1, 2", "1, 2, 3", "1, 2, 3, 4", "1, 2, 3, 4, 5", "...[1, 2]")) {
                    for (String callee : List.of("receiver." + key, "receiver?." + key, "(receiver?." + key + ")",
                                    "getReceiver(receiver)." + key, "getReceiver(receiver)?." + key, "(getReceiver(receiver)?." + key + ")")) {
                        Value call = context.eval(ID, """
                                        (receiver) => {
                                            let reads = 0;
                                            function getReceiver(value) { reads++; return value; }
                                            let result = %s(%s);
                                            if (reads !== %d) throw new Error('receiver evaluated incorrectly');
                                            return result;
                                        }
                                        """.formatted(callee, args, callee.contains("getReceiver") ? 1 : 0));
                        for (int i = 0; i < 3; i++) {
                            assertEquals(callee, expected, call.execute(foreign).asInt());
                            assertEquals(callee, expected, call.execute(jsReceiver).asInt());
                        }
                    }
                }
            }
        }
    }

    @Test
    public void testBytecodeOptionalInvocableOnlyMembers() {
        try (Context context = JSTest.newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true").build()) {
            Object foreign = new InvocableMemberObject(Map.of("foo", 42));
            // Optional calls read a value; invocable-only members do not provide one.
            for (String callee : List.of("receiver.foo", "receiver?.foo", "(receiver?.foo)", "receiver['foo']", "receiver?.['foo']", "getReceiver(receiver).foo")) {
                for (String args : List.of("", "failArgs()", "...failArgs()")) {
                    Value call = context.eval(ID, """
                                    (receiver) => {
                                        let reads = 0;
                                        function getReceiver(value) { reads++; return value; }
                                        function failArgs() { throw new Error('Arguments must not be evaluated'); }
                                        let result = %s?.(%s);
                                        if (reads !== %d) throw new Error('receiver evaluated incorrectly');
                                        return result === undefined;
                                    }
                                    """.formatted(callee, args, callee.contains("getReceiver") ? 1 : 0));
                    for (int i = 0; i < 3; i++) {
                        assertTrue(callee, call.execute(foreign).asBoolean());
                    }
                }
            }
        }
    }

    @Test
    public void testForeignCallReadBeforeArguments() {
        try (Context context = JSTest.newContextBuilder().build()) {
            context.getBindings(ID).putMember("foreignFunction", (ProxyExecutable) args -> args.length);
            for (String callee : List.of("receiver.foo", "receiver?.foo", "(receiver?.foo)", "receiver.foo?.", "getReceiver().foo")) {
                for (String args : List.of("", "arg()", "arg(), arg()", "arg(), arg(), arg()", "arg(), arg(), arg(), arg()",
                                "arg(), arg(), arg(), arg(), arg()", "...[arg(), arg()]")) {
                    Value call = context.eval(ID, """
                                    () => {
                                        let reads = 0, argumentsRead = 0;
                                        const receiver = {get foo() {
                                            if (argumentsRead !== 0) throw new Error('late property read');
                                            reads++;
                                            return foreignFunction;
                                        }};
                                        function getReceiver() { return receiver; }
                                        function arg() {
                                            if (reads !== 1) throw new Error('early argument read');
                                            argumentsRead++;
                                            return 0;
                                        }
                                        const result = %s(%s);
                                        return reads === 1 && result === argumentsRead;
                                    }
                                    """.formatted(callee, args));
                    assertTrue(call.execute().asBoolean());
                    assertTrue(call.execute().asBoolean());
                }
            }
            assertTrue(context.eval(ID, """
                            (() => {
                                const receiver = null;
                                function fail() { throw new Error('argument should not be evaluated'); }
                                return receiver?.foo(fail()) === undefined && receiver?.foo(...[fail()]) === undefined;
                            })()
                            """).asBoolean());
        }
    }

    @Test
    public void testForeignValueCalls() {
        try (Context context = JSTest.newContextBuilder().allowHostAccess(HostAccess.ALL).build()) {
            context.getBindings(ID).putMember("host", new MyHostObj());
            for (String callee : List.of("host[key]", "(0, host.foo)", "(0, host?.foo)", "host[key]?.")) {
                Value call = context.eval(ID, "key => " + callee + "(42)");
                assertEquals(42, call.execute("foo").asInt());
                assertEquals(42, call.execute("foo").asInt());
            }
        }
    }

    @Test
    public void testBytecodeForeignSuperCalls() {
        try (Context context = JSTest.newContextBuilder().allowHostAccess(HostAccess.ALL).option(JSContextOptions.USE_BCI_NAME, "true").build()) {
            context.getBindings(ID).putMember("host", new MyHostObj());
            for (String callee : List.of("super.foo", "super[key]", "super.foo?.", "super[key]?.")) {
                Value call = context.eval(ID, """
                                (() => {
                                    const prototype = {foo: host.foo};
                                    const object = {__proto__: prototype, call(key) { return %s(42); }};
                                    return receiver => object.call.call(receiver, 'foo');
                                })()
                                """.formatted(callee));
                Object receiver = new InvocableMemberObject(Map.of("foo", 142));
                assertEquals(42, call.execute(receiver).asInt());
                assertEquals(42, call.execute(receiver).asInt());
            }
        }
    }

    @Test
    public void testArityError() {
        Consumer<PolyglotException> expectedException;
        try (Context context = JSTest.newContextBuilder().allowHostAccess(HostAccess.ALL).build()) {
            for (int i = 0; i < 2; i++) {
                Object hostObj;
                if (i == 0) {
                    hostObj = new MyHostObj();
                } else {
                    Object delegate = new MyHostObj();
                    hostObj = Proxy.newProxyInstance(MyHostIntf.class.getClassLoader(),
                                    new Class<?>[]{MyHostIntf.class}, (proxy, method, args) -> method.invoke(delegate, args));
                }
                context.getBindings(ID).putMember("hostobj", hostObj);
                String expectedClassName = hostObj.getClass().getSimpleName();
                String ifaceClassName = MyHostIntf.class.getSimpleName();

                expectedException = new ExceptionVerifier(expectedClassName, "foo", "Arity error");
                assertThrows(() -> context.eval(ID, "hostobj.foo();"), expectedException);

                expectedException = (i == 0) ? expectedException : new ExceptionVerifier(ifaceClassName, "foo", "Arity error");
                assertThrows(() -> context.eval(ID, "" +
                                "var foo = hostobj.foo;\n" +
                                "foo();"),
                                expectedException);

                expectedException = new ExceptionVerifier(expectedClassName, "write", "Arity error");
                assertThrows(() -> context.eval(ID, "hostobj.write('a', 'b')"), expectedException);
                assertThrows(() -> context.eval(ID, "hostobj.write('a', 'b', 'c', 'd')"), expectedException);

                expectedException = (i == 0) ? expectedException : new ExceptionVerifier(ifaceClassName, "write", "Arity error");
                assertThrows(() -> context.eval(ID, "hostobj['write']('a', 'b')"), expectedException);
                assertThrows(() -> context.eval(ID, "hostobj['write']('a', 'b', 'c', 'd')"), expectedException);
            }
        }
    }

    @Test
    public void testArgumentTypeError() {
        Consumer<PolyglotException> expectedException;
        try (Context context = JSTest.newContextBuilder().allowHostAccess(HostAccess.ALL).build()) {
            for (int i = 0; i < 2; i++) {
                Object hostObj;
                if (i == 0) {
                    hostObj = new MyHostObj();
                } else {
                    Object delegate = new MyHostObj();
                    hostObj = Proxy.newProxyInstance(MyHostIntf.class.getClassLoader(),
                                    new Class<?>[]{MyHostIntf.class}, (proxy, method, args) -> method.invoke(delegate, args));
                }
                context.getBindings(ID).putMember("hostobj", hostObj);
                String expectedClassName = hostObj.getClass().getSimpleName();
                String ifaceClassName = MyHostIntf.class.getSimpleName();

                String messagePart = "Cannot convert '{}'(language: JavaScript, type: Object) to Java type 'int'";
                expectedException = new ExceptionVerifier(expectedClassName, "foo", messagePart);
                assertThrows(() -> context.eval(ID, "hostobj.foo({});"), expectedException);

                expectedException = (i == 0) ? expectedException : new ExceptionVerifier(ifaceClassName, "foo", messagePart);
                assertThrows(() -> context.eval(ID, "" +
                                "var foo = hostobj.foo;\n" +
                                "foo({});"), expectedException);

                context.eval(ID, "hostobj.foo(42);");
                context.eval(ID, "" +
                                "var foo = hostobj.foo;\n" +
                                "foo(42);");

                messagePart = "Cannot convert 'abc'(language: Java, type: com.oracle.truffle.api.strings.TruffleString) to Java type 'java.util.Map[]'";
                expectedException = new ExceptionVerifier(expectedClassName, "bounce", messagePart);
                assertThrows(() -> context.eval(ID, "hostobj.bounce('abc')"), expectedException);
                expectedException = (i == 0) ? expectedException : new ExceptionVerifier(ifaceClassName, "bounce", messagePart);
                assertThrows(() -> context.eval(ID, "hostobj['bounce']('abc')"), expectedException);

                messagePart = "Cannot convert '6'(language: Java, type: java.lang.Integer) to Java type 'java.lang.String'";
                expectedException = new ExceptionVerifier(expectedClassName, "write", messagePart);
                assertThrows(() -> context.eval(ID, "hostobj.write(6, 'eight', null)"), expectedException);
                expectedException = (i == 0) ? expectedException : new ExceptionVerifier(ifaceClassName, "write", messagePart);
                assertThrows(() -> context.eval(ID, "hostobj['write'](6, 'eight', null)"), expectedException);

                context.eval(ID, "hostobj.write(JSON.stringify(6), 'eight', null)");
                context.eval(ID, "hostobj['write'](JSON.stringify(6), 'eight', null)");
            }
        }
    }

    static final String EXPECTED_EXCEPTION_MESSAGE = "This will be swallowed :(";

    public static class Hello {
        public void thisIsFine(Value human) {
            assertEquals("timmy", human.invokeMember("hello").asString());
        }

        public void thisWillBreak(@SuppressWarnings("unused") Object human) {
            throw new ClassCastException(EXPECTED_EXCEPTION_MESSAGE);
        }
    }

    @Test
    public void testHostClassCastException() {
        try (Context context = Context.newBuilder().allowHostAccess(HostAccess.ALL).build()) {
            context.getBindings(ID).putMember("hello", new Hello());
            try {
                context.eval(ID, "class Human {\n" +
                                "  constructor(name) {\n" +
                                "    this.name = name;\n" +
                                "  }\n" +
                                "\n" +
                                "  hello() {\n" +
                                "    return this.name;\n" +
                                "  }\n" +
                                "}\n" +
                                "\n" +
                                "const human = new Human(\"timmy\");\n" +
                                "\n" +
                                "hello.thisIsFine(human);\n" +
                                "hello.thisWillBreak(human);");
                fail("should have thrown");
            } catch (PolyglotException e) {
                assertTrue(e.isHostException());
                assertEquals(ClassCastException.class, e.asHostException().getClass());
                assertEquals(EXPECTED_EXCEPTION_MESSAGE, e.asHostException().getMessage());
            }
        }
    }

    @Test
    public void hostObjectIdentity() {
        try (Context context = JSTest.newContextBuilder().allowHostAccess(HostAccess.ALL).build()) {
            Object proxy1 = new Object();
            Object proxy2 = new Object();

            Value equals = context.eval(ID, "(function(a, b){return a == b;})");
            Value identical = context.eval(ID, "(function(a, b){return a === b;})");

            assertTrue(equals.execute(proxy1, proxy1).asBoolean());
            assertTrue(identical.execute(proxy1, proxy1).asBoolean());
            assertFalse(equals.execute(proxy1, proxy2).asBoolean());
            assertFalse(identical.execute(proxy1, proxy2).asBoolean());
        }
    }

    public static class AmbiguousFunctionalInterfaces {
        public Object sort(List<Object> array, Comparator<Object> comparator) {
            array.sort(comparator);
            return array;
        }

        public Object sort(List<Integer> array, IntBinaryOperator comparator) {
            array.sort((a, b) -> comparator.applyAsInt(a, b));
            return array;
        }

        public Object consumeArray(@SuppressWarnings("unused") List<Object> array) {
            return "List";
        }

        public Object consumeArray(@SuppressWarnings("unused") Object[] array) {
            return "Object[]";
        }
    }

    @Test
    public void explicitMethodOverloadTest() {
        try (Context context = JSTest.newContextBuilder().allowHostAccess(HostAccess.ALL).build()) {
            Object api = new AmbiguousFunctionalInterfaces();
            context.getBindings(JavaScriptLanguage.ID).putMember("api", api);

            context.eval(ID, "var array = [3,13,3,7];");

            // TypeError: Multiple applicable overloads found
            assertThrows(() -> context.eval(ID, "api.sort(array, (a, b) => a - b);"), JSErrorType.TypeError);

            Value result;
            result = context.eval(ID, "api['sort(java.util.List,java.util.Comparator)'](array, (a, b) => a - b);");
            assertArrayEquals(new int[]{3, 3, 7, 13}, result.as(int[].class));

            result = context.eval(ID, "api['sort(java.util.List,java.util.function.IntBinaryOperator)'](array, (a, b) => b - a);");
            assertArrayEquals(new int[]{13, 7, 3, 3}, result.as(int[].class));

            result = context.eval(ID, "api.consumeArray(array);");
            assertEquals("List", result.asString());

            result = context.eval(ID, "api['consumeArray(java.util.List)'](array);");
            assertEquals("List", result.asString());

            result = context.eval(ID, "api['consumeArray(java.lang.Object[])'](array);");
            assertEquals("Object[]", result.asString());
        }
    }

    @Test
    public void hostExceptionToString() {
        // No host access to Throwable.toString().
        try (Context context = JSTest.newContextBuilder().allowHostAccess(HostAccess.EXPLICIT).build()) {
            Value toString = context.eval(ID, "String");

            String message = "someMessage";
            var exceptionWithoutMessage = new RuntimeException();
            var exceptionWithMessage = new RuntimeException(message);

            assertFalse(context.asValue(exceptionWithMessage).hasMember("toString"));
            assertFalse(context.asValue(exceptionWithMessage).hasMember("toString"));
            assertEquals(exceptionWithoutMessage.getClass().getName(), toString.execute(exceptionWithoutMessage).asString());
            assertEquals(exceptionWithMessage.getClass().getName() + ": " + message, toString.execute(exceptionWithMessage).asString());
        }
    }

    public static class ExceptionVerifier implements Consumer<PolyglotException> {
        private final String[] substrings;

        ExceptionVerifier(String... substrings) {
            this.substrings = substrings;
        }

        @Override
        public void accept(PolyglotException e) {
            assertTrue(e.isGuestException());
            String message = e.getMessage();
            for (String substring : substrings) {
                assertThat(message, message, containsString(substring));
            }
        }

    }
}
