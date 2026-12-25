import assert from "node:assert/strict";
import { afterEach, describe, it } from "node:test";
import { bridge } from "./host-stub.ts";
import { mount, tinyui, transaction, unmount } from "./helpers.ts";
import { Button, Column, Fragment, h, onCleanup, ref, Show, signal, Text, thunk } from "../src/index.ts";

function Counter() {
    const [count, setCount] = signal(0);
    return h(Column, null,
        h(Text, { text: thunk(() => "Count: " + count()) }),
        h(Button, { text: "+1", onClick: () => setCount(count() + 1) }),
    );
}

afterEach(() => unmount());

describe("Counter end to end", () => {
    it("mounts with the tree bottom-up and the root attached last", () => {
        const ops = mount(Counter);
        assert.deepEqual(ops, [
            ["c", 1, "Text"], ["p", 1, "text", "Count: 0"],
            ["c", 2, "Button"], ["p", 2, "text", "+1"], ["p", 2, "onClick", true],
            ["c", 3, "Column"], ["i", 3, 1, 0], ["i", 3, 2, 1],
            ["i", 0, 3, 0],
        ]);
        unmount();
    });

    it("a click transaction ships exactly one prop op", () => {
        mount(Counter);
        const ops = transaction(() => tinyui().dispatch(2, "onClick", "{}"));
        assert.deepEqual(ops, [["p", 1, "text", "Count: 1"]]);
        assert.deepEqual(transaction(() => tinyui().dispatch(2, "onClick", "{}")), [["p", 1, "text", "Count: 2"]]);
        unmount();
    });

    it("an unknown handler is ignored and an empty flush ships nothing", () => {
        mount(Counter);
        const before = bridge.applied.length;
        transaction(() => tinyui().dispatch(99, "onClick", "{}"));
        assert.equal(bridge.applied.length, before);
        unmount();
    });

    it("a throwing handler is reported as E1 and the transaction still flushes", () => {
        mount(() => {
            const [n, setN] = signal(0);
            return h(Column, null,
                h(Text, { text: thunk(() => String(n())) }),
                h(Button, { text: "x", onClick: () => { setN(1); throw new Error("boom"); } }));
        });
        const ops = transaction(() => tinyui().dispatch(2, "onClick", "{}"));
        assert.deepEqual(ops, [["p", 1, "text", "1"]]);
        assert.equal(bridge.reports.length, 1);
        assert.match((bridge.reports[0]!.detail as { message: string }).message, /boom/);
        unmount();
    });

    it("a render error in flush throws E2 with the buffer cleared", () => {
        mount(() => {
            const [n, setN] = signal(0);
            (globalThis as Record<string, unknown>)["__bump"] = () => setN(1);
            return h(Column, null, h(Text, { text: thunk(() => { if (n() > 0) throw new Error("render"); return "ok"; }) }));
        });
        ((globalThis as Record<string, unknown>)["__bump"] as () => void)();
        const before = bridge.applied.length;
        assert.throws(() => tinyui().flush(), /render/);
        assert.equal(bridge.applied.length, before);
        unmount();
    });

    it("unmount runs cleanups and clears handlers without patches", () => {
        let cleaned = false;
        mount(() => {
            onCleanup(() => { cleaned = true; });
            return h(Button, { text: "x", onClick: () => {} });
        });
        const before = bridge.applied.length;
        unmount();
        assert.equal(cleaned, true);
        assert.equal(bridge.applied.length, before);
        assert.deepEqual(transaction(() => tinyui().dispatch(1, "onClick", "{}")), []);
    });

    it("undefined and null are no handler", () => {
        const ops = mount(() => h(Column, null, h(Button, { text: "a", onClick: undefined }), h(Button, { text: "b", onClick: null } as never)));
        assert.deepEqual(ops.filter((op) => op[2] === "onClick"), []);
        unmount();
        for (const bad of [false, "x", {}, thunk(() => false)]) {
            assert.throws(() => mount(() => h(Button, { text: "x", onClick: bad } as never)), /<Button onClick> must be a function, or undefined/);
            unmount();
        }
    });

    it("a handler comes and goes with its condition, and a new function takes over without a patch", () => {
        const calls: string[] = [];
        const [value, setValue] = signal("");
        mount(() => h(Button, { text: "x", onClick: thunk(() => { const v = value(); return v === "" ? undefined : () => { calls.push(v); }; }) }));
        assert.deepEqual(bridge.ops().filter((op) => op[2] === "onClick"), []);
        const tap = () => transaction(() => tinyui().dispatch(1, "onClick", "{}"));
        tap();
        assert.deepEqual(calls, []);
        assert.deepEqual(transaction(() => setValue("a")), [["p", 1, "onClick", true]]);
        tap();
        const before = bridge.applied.length;
        transaction(() => setValue("b"));
        assert.equal(bridge.applied.length, before);
        tap();
        assert.deepEqual(transaction(() => setValue("")), [["p", 1, "onClick", false]]);
        tap();
        assert.deepEqual(calls, ["a", "b"]);
        assert.deepEqual(transaction(() => setValue("c")), [["p", 1, "onClick", true]]);
        tap();
        assert.deepEqual(calls, ["a", "b", "c"]);
        unmount();
    });

    it("a component hands an optional handler on, and it stays live", () => {
        const [on, setOn] = signal(false);
        let taps = 0;
        const Item = (p: { onClick?: () => void }) => h(Button, { text: "x", onClick: thunk(() => p.onClick) } as never);
        mount(() => h(Column, null, h(Item, null), h(Item, { onClick: thunk(() => (on() ? () => { taps++; } : undefined)) })));
        assert.deepEqual(bridge.ops().filter((op) => op[2] === "onClick"), []);
        assert.deepEqual(transaction(() => setOn(true)), [["p", 2, "onClick", true]]);
        transaction(() => tinyui().dispatch(2, "onClick", "{}"));
        assert.equal(taps, 1);
        unmount();
    });

    it("a removed node's handler is gone and its condition no longer reports", () => {
        const [shown, setShown] = signal(true), [on, setOn] = signal(true);
        let taps = 0;
        mount(() => h(Column, null, h(Show as never, { when: thunk(() => shown()) }, (() => h(Button, { text: "x", onClick: thunk(() => (on() ? () => { taps++; } : undefined)) })) as never)));
        const id = bridge.ops().find((op) => op[1] !== 0 && op[2] === "Button")![1] as number;
        transaction(() => tinyui().dispatch(id, "onClick", "{}"));
        assert.equal(taps, 1);
        transaction(() => setShown(false));
        const before = bridge.applied.length;
        transaction(() => setOn(false));
        transaction(() => setOn(true));
        transaction(() => tinyui().dispatch(id, "onClick", "{}"));
        assert.equal(bridge.applied.length, before);
        assert.equal(taps, 1);
        unmount();
    });

    it("rejects bad shapes at mount", () => {
        assert.throws(() => mount(() => h(Text, { text: () => "x" } as never)), /did you forget to call it/);
        unmount();
        assert.throws(() => mount(() => h(Text, { text: { a: 1 } } as never)), /do not cross the bridge/);
        unmount();
        assert.throws(() => mount((() => Promise.resolve()) as never), /page must return exactly one node/);
        unmount();
        assert.throws(() => mount(() => h(function Bad() { return [h(Text, { text: "a" })]; } as never, null)), /must return exactly one node, got several/);
        unmount();
    });

    it("a Fragment splices its children into the parent", () => {
        const ops = mount(() => h(Column, null, h(Text, { text: "a" }), h(Fragment, null, h(Text, { text: "b" }), h(Text, { text: "c" })), h(Text, { text: "d" })));
        assert.deepEqual(ops.filter((o) => o[0] === "i"), [["i", 5, 1, 0], ["i", 5, 2, 1], ["i", 5, 3, 2], ["i", 5, 4, 3], ["i", 0, 5, 0]]);
        unmount();
        assert.throws(() => mount(() => h(Fragment, null, h(Text, { text: "a" })) as never), /page must return exactly one node/);
    });

    it("ref + cmd emits an x op in the current transaction", () => {
        const list = ref();
        mount(() => h(Column, { ref: list }, h(Text, { text: "a" })));
        const ops = transaction(() => list.cmd("scrollTo", { index: 0 }));
        assert.deepEqual(ops, [["x", 2, "scrollTo", { index: 0 }]]);
        unmount();
    });

    it("components get getters for thunk props and plain values otherwise", () => {
        function Row(props: { title: string; format: (s: string) => string }) {
            return h(Text, { text: thunk(() => props.format(props.title)) });
        }
        mount(() => {
            const [t, setT] = signal("a");
            (globalThis as Record<string, unknown>)["__setT"] = setT;
            return h(Column, null, h(Row, { title: thunk(() => t()), format: (s: string) => s.toUpperCase() }));
        });
        assert.deepEqual(bridge.ops().filter((o) => o[0] === "p"), [["p", 1, "text", "A"]]);
        assert.deepEqual(transaction(() => ((globalThis as Record<string, unknown>)["__setT"] as (v: string) => void)("b")), [["p", 1, "text", "B"]]);
        unmount();
    });
});
