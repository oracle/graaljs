/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Tests of %TypedArray%.prototype.set.
 */

load("assert.js");

// SetTypedArrayFromArrayLike validates the target before checking whether the offset is in range.
{
    const buffer = new ArrayBuffer(8);
    const target = new Uint8Array(buffer);
    buffer.transfer();
    assertThrows(() => target.set([1], 2 ** 31), TypeError);
}

// The source is accessed before a large positive offset is rejected.
{
    let lengthAccessed = false;
    const source = {
        get length() {
            lengthAccessed = true;
            return 1;
        }
    };
    assertThrows(() => new Uint8Array(8).set(source, 2 ** 31), RangeError);
    assertTrue(lengthAccessed);
}

// SetTypedArrayFromTypedArray validates the source before checking whether the offset is in range.
{
    const buffer = new ArrayBuffer(8);
    const source = new Uint8Array(buffer);
    buffer.transfer();
    assertThrows(() => new Uint8Array(8).set(source, 2 ** 31), TypeError);
}

// Overlapping views with different element widths use the source values as a snapshot.
{
    const buffer = new ArrayBuffer(16);
    const bytes = new Uint8Array(buffer);
    for (let i = 0; i < bytes.length; i++) {
        bytes[i] = i + 1;
    }

    const source = new Uint8Array(buffer, 8, 4);
    const target = new Uint32Array(buffer);
    target.set(source);

    assertSameContent([9, 10, 11, 12], target);
}

// The actual target index is revalidated if the target shrinks during source access or conversion.
function testShrinkDuringSet(createSource) {
    const buffer = new ArrayBuffer(4, {maxByteLength: 4});
    const target = new Uint8Array(buffer);

    target.set(createSource(buffer), 2);
    buffer.resize(4);

    assertSameContent([0, 0, 0, 0], target);
}

testShrinkDuringSet(buffer => ({
    length: 1,
    get 0() {
        buffer.resize(1);
        return 42;
    }
}));

testShrinkDuringSet(buffer => [{
    valueOf() {
        buffer.resize(1);
        return 42;
    }
}]);

// Integer element types of the same size that only differ in signedness or clamping
// convert each element as an elementwise copy would.
function testSetBetweenIntegerTypes(types, values, createBuffer) {
    for (const Source of types) {
        for (const Target of types) {
            const sourceSize = Source.BYTES_PER_ELEMENT;
            const targetSize = Target.BYTES_PER_ELEMENT;
            const source = new Source(createBuffer((values.length + 2) * sourceSize), sourceSize, values.length);
            values.forEach((value, i) => source[i] = value);
            const target = new Target(createBuffer((values.length + 3) * targetSize), targetSize);

            const expected = new Target(target.length);
            for (let i = 0; i < source.length; i++) {
                expected[i + 1] = source[i];
            }

            target.set(source, 1);
            assertSameContent(expected, target);
            // The TypedArray constructor copies the elements of a typed array in the same way.
            assertSameContent(expected.subarray(1, 1 + source.length), new Target(source));
        }
    }
}

const integerTypes = [Int8Array, Uint8Array, Uint8ClampedArray, Int16Array, Uint16Array, Int32Array, Uint32Array];
const integerValues = [0, 1, -1, 127, 128, -128, 255, 256, 32767, 32768, -32768, 65535, 65536, 2147483647, -2147483648, 4294967295, 0x12345678];
const bigIntTypes = [BigInt64Array, BigUint64Array];
const bigIntValues = [0n, 1n, -1n, 2n ** 63n - 1n, -(2n ** 63n), 2n ** 64n - 1n, 0x0123456789abcdefn];

for (const createBuffer of [length => new ArrayBuffer(length), length => new SharedArrayBuffer(length)]) {
    testSetBetweenIntegerTypes(integerTypes, integerValues, createBuffer);
    testSetBetweenIntegerTypes(bigIntTypes, bigIntValues, createBuffer);
}

// Overlapping views of the same element size but a different element type use the source values as a snapshot.
for (const [Source, Target] of [
                [Int8Array, Uint8Array], [Uint8Array, Int8Array], [Uint8Array, Uint8ClampedArray], [Uint8ClampedArray, Int8Array],
                [Int16Array, Uint16Array], [Uint32Array, Int32Array], [BigInt64Array, BigUint64Array]]) {
    const isBigInt = Source.name.startsWith("Big");
    for (const [sourceIndex, targetIndex] of [[0, 2], [2, 0], [1, 1], [0, 5]]) {
        const length = 8;
        const buffer = new ArrayBuffer(length * Source.BYTES_PER_ELEMENT);
        const all = new Source(buffer);
        for (let i = 0; i < length; i++) {
            all[i] = isBigInt ? BigInt(-i - 1) : (i % 2 == 0 ? -i - 1 : i + 100);
        }
        const target = new Target(buffer);
        const expected = Array.from(target);
        for (let i = 0; i < 3; i++) {
            expected[targetIndex + i] = new Target(new Source(buffer.slice(0)).subarray(sourceIndex, sourceIndex + 3))[i];
        }

        target.set(new Source(buffer, sourceIndex * Source.BYTES_PER_ELEMENT, 3), targetIndex);
        assertSameContent(expected, target);
    }
}

// slice() with a species constructor of a different integer element type of the same size.
for (const [Source, Target] of [[Int8Array, Uint8Array], [Uint8Array, Uint8ClampedArray], [Int8Array, Uint8ClampedArray], [Int16Array, Uint16Array], [Uint32Array, Int32Array]]) {
    const source = new Source([-1, 2, -3, 4, -5, 6]);
    source.constructor = {[Symbol.species]: Target};
    const result = source.slice(1, 5);
    assertSame(Target.prototype, Object.getPrototypeOf(result));
    assertSameContent(new Target(new Source([2, -3, 4, -5])), result);

    // The species constructor may return a view of the same buffer that overlaps the source.
    // The elements are then copied one by one, so each one read is the one written just before.
    const overlapping = new Source([-1, 2, -3, 4, -5, 6]);
    const converted = new Target(new Source([-1]))[0];
    overlapping.constructor = {[Symbol.species]: function (length) {
        return new Target(overlapping.buffer, Source.BYTES_PER_ELEMENT, length);
    }};
    const view = overlapping.slice(0, 4);
    assertSameContent([converted, converted, converted, converted], view);
    assertSame(overlapping.buffer, view.buffer);
    const expected = new Target(new Source([-1, 0, 0, 0, 0, 6]).buffer);
    expected.fill(converted, 1, 5);
    assertSameContent(expected, new Target(overlapping.buffer));
}
