/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Compiled recursive bytecode async generators keep their frame descriptors constant.
 */

class Directory {
    constructor(entries) {
        this.entries = entries;
    }

    async *ls() {
        for (const entry of this.entries) {
            yield entry;
        }
    }

    async *forEachFileRecursively() {
        for await (const entry of this.ls()) {
            if (entry instanceof Directory) {
                for await (const file of entry.forEachFileRecursively()) {
                    yield file;
                }
            } else {
                yield entry;
            }
        }
    }
}

const root = new Directory([
    "a",
    new Directory(["b", new Directory(["c"])]),
]);

async function countFiles(directory) {
    let count = 0;
    for await (const file of directory.forEachFileRecursively()) {
        count++;
    }
    return count;
}

async function run() {
    let total = 0;
    for (let i = 0; i < 20; i++) {
        total += await countFiles(root);
    }
    if (total !== 60) {
        throw new Error(`expected 60 files, got ${total}`);
    }
    print("done");
}

run();
