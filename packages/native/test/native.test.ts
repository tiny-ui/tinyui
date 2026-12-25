import assert from "node:assert/strict";
import { afterEach, describe, it } from "node:test";
import { bridge } from "./host-stub.ts";
import { Column, h, Text, thunk } from "tinyui-core";
import { analytics, cached, clipboard, crypto, device, events, files, HostError, host, http, i18n, linking, navigation, session, storage, store, ui, WebSocket } from "../src/index.ts";

type Entries = { mount(page: unknown, props: string, host: string): void; unmount(): void; flush(): void; resolve(id: number, json: string): void; emit(topic: string, json: string): void };
const tinyui = (): Entries => (globalThis as Record<string, unknown>)["__tinyui"] as Entries;
const HOST = JSON.stringify({ components: {}, capabilities: [] });
const drain = () => new Promise((r) => setTimeout(r, 0));
afterEach(() => tinyui().unmount());

describe("tinyui-native", () => {
    it("device.info is the J2 device.info query", () => {
        bridge.queries["device.info"] = { os: "ios", osVersion: "17.4", model: "iPhone", region: "US" };
        assert.deepEqual(device.info(), { os: "ios", osVersion: "17.4", model: "iPhone", region: "US" });
    });

    it("i18n.setLocale is a J3 the host settles", async () => {
        const done = i18n.setLocale("zh");
        const call = bridge.calls.at(-1)!;
        assert.deepEqual([call.name, call.args], ["i18n.setLocale", { locale: "zh" }]);
        tinyui().resolve(call.cbId, "null");
        await done;
    });

    it("http.get is a J3 http.request that resolves through K3", async () => {
        const p = http.get<{ ok: boolean }>("/me", { timeout: 100 });
        const call = bridge.calls.at(-1)!;
        assert.equal(call.name, "http.request");
        assert.deepEqual(call.args, { channel: "default", method: "GET", url: "/me", timeout: 100 });
        tinyui().resolve(call.cbId, JSON.stringify({ status: 200, headers: {}, body: { ok: true } }));
        await drain();
        assert.deepEqual(await p, { status: 200, headers: {}, body: { ok: true } });
    });

    it("http.client names its channel, and E_HTTP carries status and body", async () => {
        const p = http.client("app").post("https://api/x", { plan: "annual" });
        const call = bridge.calls.at(-1)!;
        assert.deepEqual(call.args, { channel: "app", method: "POST", url: "https://api/x", body: { plan: "annual" } });
        const rejected = assert.rejects(p, (e: HostError) => e.code === "E_HTTP" && e.status === 409 && (e.body as { error: string }).error === "dup");
        ((globalThis as Record<string, unknown>)["__tinyui"] as { reject(id: number, json: string): void })
            .reject(call.cbId, JSON.stringify({ code: "E_HTTP", message: "409", status: 409, headers: { a: "b" }, body: { error: "dup" } }));
        await rejected;
    });

    it("a download names its channel and method, and files.open sends only the reference's id", async () => {
        const p = http.client("app").download("/voucher", { method: "POST", body: { lang: "en" }, fileName: "voucher.pdf", timeout: 100 });
        const call = bridge.calls.at(-1)!;
        assert.equal(call.name, "http.download");
        assert.deepEqual(call.args, { channel: "app", method: "POST", url: "/voucher", body: { lang: "en" }, fileName: "voucher.pdf", timeout: 100 });
        const answer = { status: 200, headers: {}, file: { id: "f1", name: "voucher.pdf", type: "application/pdf", size: 3 } };
        tinyui().resolve(call.cbId, JSON.stringify(answer));
        await drain();
        assert.deepEqual(await p, answer);
        void files.open((await p).file);
        assert.deepEqual([bridge.calls.at(-1)!.name, bridge.calls.at(-1)!.args], ["files.open", { id: "f1" }]);
        void http.download("https://x/a.pdf");
        assert.deepEqual(bridge.calls.at(-1)!.args, { channel: "default", method: "GET", url: "https://x/a.pdf" });
    });

    it("tags ride along for the host's channel", () => {
        void http.client("app").post("/api/v1/code", { phone: "1" }, { tags: { captchaScene: "signup" } });
        assert.deepEqual(bridge.calls.at(-1)!.args, { channel: "app", method: "POST", url: "/api/v1/code", body: { phone: "1" }, tags: { captchaScene: "signup" } });
    });

    it("storage reads and writes through J2; a returned code throws", () => {
        bridge.queries["storage.get"] = { v: 1 };
        assert.deepEqual(storage.get("k"), { v: 1 });
        bridge.queries["storage.set"] = null;
        storage.set("k", { v: 2 });
        bridge.queries["storage.set"] = "E_QUOTA";
        assert.throws(() => storage.set("k", "x".repeat(10)), (e: HostError) => e.code === "E_QUOTA");
        storage.remove("k");
        assert.deepEqual(bridge.sent.at(-1), { name: "storage.remove", args: { key: "k" } });
    });

    it("cached starts from storage and replaces it with the fetched value", async () => {
        bridge.queries["storage.get"] = "old";
        bridge.queries["storage.set"] = null;
        let data: () => string | undefined = () => undefined;
        tinyui().mount(() => { [data] = cached<string>("c", () => Promise.resolve("new")); return h(Text, { text: "x" }); }, "{}", HOST);
        assert.equal(data(), "old");
        await drain();
        assert.equal(data(), "new");
    });

    it("cached keeps only the newest run and turns a throwing fetcher into its error", async () => {
        bridge.queries["storage.get"] = null;
        bridge.queries["storage.set"] = null;
        const resolvers: ((v: string) => void)[] = [];
        let first = true;
        let data: () => string | undefined = () => undefined;
        let actions: { error: () => unknown; refetch: () => Promise<string> } | undefined;
        tinyui().mount(() => {
            [data, actions] = cached<string>("r", () => {
                if (first) { first = false; throw new Error("sync"); }
                return new Promise<string>((r) => resolvers.push(r));
            });
            return h(Text, { text: "x" });
        }, "{}", HOST);
        await drain();
        assert.equal((actions!.error() as Error).message, "sync");
        void actions!.refetch();
        void actions!.refetch();
        resolvers[1]!("newer");
        resolvers[0]!("older");
        await drain();
        assert.equal(data(), "newer");
    });

    it("cached with lazy fetches at load() and stores what the fetch brought", async () => {
        bridge.queries["storage.get"] = "old";
        bridge.queries["storage.set"] = null;
        let data: () => string | undefined = () => undefined;
        let actions: { error: () => unknown; load: () => Promise<string> } | undefined;
        tinyui().mount(() => { [data, actions] = cached<string>("cached-lazy", () => Promise.resolve("new"), { lazy: true }); return h(Text, { text: "x" }); }, "{}", HOST);
        tinyui().flush();
        assert.equal(data(), "old");
        const stored = () => bridge.queried.filter((q) => q.name === "storage.set" && (q.args as { key: string }).key === "cached-lazy").map((q) => (q.args as { value: string }).value);
        assert.deepEqual(stored(), [], "nothing fetched, nothing stored");
        assert.equal(await actions!.load(), "new");
        tinyui().flush();
        assert.deepEqual(stored(), [JSON.stringify("new")]);
        assert.equal(actions!.error(), undefined);
    });

    it("i18n.locales is the host's list, empty when it has none", () => {
        assert.deepEqual(i18n.locales(), []);
        bridge.queries["i18n.locales"] = ["en", "zh"];
        assert.deepEqual(i18n.locales(), ["en", "zh"]);
        delete bridge.queries["i18n.locales"];
    });

    // one engine per page, so i18n subscribes once per module: everything that relies on its K5 topics is in this one test
    it("i18n.t and i18n.formatDate re-run bindings when the locale or the time zone changes", () => {
        bridge.queries["i18n.locale"] = "zh";
        bridge.queries["i18n.t"] = "省 {percent}";
        bridge.queries["i18n.timeZone"] = "Asia/Shanghai";
        bridge.queries["i18n.zoneOffset"] = 480;
        const at = Date.UTC(2026, 0, 2, 3, 4, 5, 6);
        tinyui().mount(() => h(Column, null,
            h(Text, { text: thunk(() => `${i18n.locale()}:${i18n.t("savings", { percent: "43%" })}`) }),
            h(Text, { text: thunk(() => `${i18n.timeZone()} ${i18n.formatDate(at, "yyyy-MM-dd HH:mm:ss.SSS")}`) }),
        ), "{}", HOST);
        tinyui().flush();
        assert.deepEqual(bridge.applied.at(-1)!.filter((o) => o[0] === "p"), [
            ["p", 1, "text", "zh:省 43%"],
            ["p", 2, "text", "Asia/Shanghai 2026-01-02 11:04:05.006"],
        ]);
        bridge.queries["i18n.t"] = "Save {percent}";
        tinyui().emit("i18n.locale", JSON.stringify({ locale: "en" }));
        tinyui().flush();
        assert.deepEqual(bridge.applied.at(-1), [["p", 1, "text", "en:Save 43%"]]);
        // the offset is asked for again at that instant, daylight saving included
        bridge.queries["i18n.zoneOffset"] = -300;
        tinyui().emit("i18n.timeZone", JSON.stringify({ timeZone: "America/New_York" }));
        tinyui().flush();
        assert.deepEqual(bridge.applied.at(-1), [["p", 2, "text", "America/New_York 2026-01-01 22:04:05.006"]]);
    });

    it("i18n.formatDate keeps quoted text and rejects fields it cannot format", () => {
        bridge.queries["i18n.zoneOffset"] = 0;
        const at = Date.UTC(2026, 8, 7, 8, 9);
        assert.equal(i18n.formatDate(at, "yyyy'年'M'月'd'日' H:mm"), "2026年9月7日 8:09");
        assert.equal(i18n.formatDate(at, "HH 'o''clock' ''"), "08 o'clock '");
        assert.throws(() => i18n.formatDate(at, "dd MMM yyyy"), (e: HostError) => e.code === "E_INVALID" && e.message.includes("MMM"));
        assert.throws(() => i18n.formatDate(at, "yy"), (e: HostError) => e.code === "E_INVALID");
        assert.throws(() => i18n.formatDate(Number.NaN, "yyyy"), (e: HostError) => e.code === "E_INVALID");
        assert.throws(() => i18n.formatDate(null as unknown as number, "yyyy"), (e: HostError) => e.code === "E_INVALID");
        assert.throws(() => i18n.formatDate(8.64e15 + 1, "yyyy"), (e: HostError) => e.code === "E_INVALID");
        // inside the range, but the zone offset pushes it out
        bridge.queries["i18n.zoneOffset"] = 60;
        assert.throws(() => i18n.formatDate(8.64e15, "yyyy"), (e: HostError) => e.code === "E_INVALID");
    });

    it("i18n.parseDate reads a wall time in the current zone, and is formatDate the other way", () => {
        bridge.queries["i18n.zoneOffset"] = 480;
        assert.equal(i18n.parseDate("2026-01-02", "yyyy-MM-dd"), Date.UTC(2026, 0, 1, 16), "a date alone is its midnight in the zone");
        assert.equal(i18n.parseDate("2026-01-02 11:04:05.006", "yyyy-MM-dd HH:mm:ss.SSS"), Date.UTC(2026, 0, 2, 3, 4, 5, 6));
        assert.equal(i18n.parseDate("2026年9月7日 8:09", "yyyy'年'M'月'd'日' H:mm"), Date.UTC(2026, 8, 7, 0, 9));
        assert.equal(i18n.parseDate("0099.12.31", "yyyy.MM.dd"), new Date(Date.UTC(2000, 11, 30, 16)).setUTCFullYear(99));
        for (const pattern of ["yyyy-MM-dd HH:mm:ss.SSS", "d/M/yyyy H:mm", "yyyyMMdd'T'HHmmss"]) {
            const at = Date.UTC(2026, 10, 9, 21, 5, 7, pattern.includes("SSS") ? 89 : 0) - (pattern.includes("ss") ? 0 : 7000);
            assert.equal(i18n.parseDate(i18n.formatDate(at, pattern), pattern), at, pattern);
        }
    });

    it("i18n.parseDate rejects what does not fit the pattern or is no real time", () => {
        bridge.queries["i18n.zoneOffset"] = 0;
        const invalid = (e: HostError) => e.code === "E_INVALID";
        for (const [text, pattern] of [
            ["2026-1-2", "yyyy-MM-dd"], ["2026-01-02 ", "yyyy-MM-dd"], ["2026/01/02", "yyyy-MM-dd"], ["26-01-02", "yyyy-MM-dd"],
            ["2026-02-30", "yyyy-MM-dd"], ["2026-13-01", "yyyy-MM-dd"], ["2026-01-00", "yyyy-MM-dd"], ["2026-01-02 24:00", "yyyy-MM-dd HH:mm"],
            ["2026-01-02 10:60", "yyyy-MM-dd HH:mm"], ["2026x01", "yyyy.MM"], ["", "yyyy"],
            // nothing after the last field, a line end included; a field written twice with two values
            ["2026-01-02\n", "yyyy-MM-dd"], ["2026-01 (2025)", "yyyy-MM (yyyy)"], ["2026-01-02 1:02", "yyyy-MM-dd H:HH"],
        ] as const) assert.throws(() => i18n.parseDate(text, pattern), invalid, `${text} as ${pattern}`);
        assert.equal(i18n.parseDate("2026-01 (2026)", "yyyy-MM (yyyy)"), Date.UTC(2026, 0, 1), "a field written twice with one value is that value");
        assert.throws(() => i18n.parseDate("7 Sep 2026", "d MMM yyyy"), (e: HostError) => invalid(e) && e.message.includes("MMM"));
        assert.throws(() => i18n.parseDate(20260102 as unknown as string, "yyyyMMdd"), invalid);
    });

    it("i18n.parseDate around a change of offset: a time that comes twice is the first, one that never comes is later", () => {
        // clocks an hour ahead from 2026-03-08 07:00Z to 2026-11-01 06:00Z, as New York's are
        const forward = Date.UTC(2026, 2, 8, 7), back = Date.UTC(2026, 10, 1, 6);
        bridge.queries["i18n.zoneOffset"] = (a: { ms: number }) => (a.ms >= forward && a.ms < back ? -240 : -300);
        const read = (text: string) => i18n.parseDate(text, "yyyy-MM-dd HH:mm");
        assert.equal(read("2026-03-08 01:30"), Date.UTC(2026, 2, 8, 6, 30));
        assert.equal(read("2026-03-08 03:30"), Date.UTC(2026, 2, 8, 7, 30));
        assert.equal(read("2026-03-08 02:30"), Date.UTC(2026, 2, 8, 7, 30), "skipped: read as 03:30");
        assert.equal(read("2026-11-01 01:30"), Date.UTC(2026, 10, 1, 5, 30), "comes twice: the first");
        assert.equal(read("2026-11-01 00:30"), Date.UTC(2026, 10, 1, 4, 30));
        assert.equal(read("2026-11-01 02:30"), Date.UTC(2026, 10, 1, 7, 30));
        assert.equal(read("2026-03-07 12:00"), Date.UTC(2026, 2, 7, 17), "the day before a change keeps its own offset");
        assert.equal(read("2026-03-09 00:00"), Date.UTC(2026, 2, 9, 4));
        // east of Greenwich the same holds: an hour ahead from 2026-03-29 01:00Z to 2026-10-25 01:00Z, as Berlin's are
        const on = Date.UTC(2026, 2, 29, 1), off = Date.UTC(2026, 9, 25, 1);
        bridge.queries["i18n.zoneOffset"] = (a: { ms: number }) => (a.ms >= on && a.ms < off ? 120 : 60);
        assert.equal(read("2026-03-29 02:30"), Date.UTC(2026, 2, 29, 1, 30), "skipped: read as 03:30");
        assert.equal(read("2026-10-25 02:30"), Date.UTC(2026, 9, 25, 0, 30), "comes twice: the first");
        assert.equal(read("2026-10-25 03:30"), Date.UTC(2026, 9, 25, 2, 30));
    });

    it("session.state follows K5 and signIn is a J3", () => {
        bridge.queries["session.get"] = { loggedIn: false, userId: null };
        tinyui().mount(() => h(Text, { text: thunk(() => String(session.state().loggedIn)) }), "{}", HOST);
        tinyui().flush();
        assert.deepEqual(bridge.sent.at(-1), { name: "session.subscribe", args: {} });
        tinyui().emit("session", JSON.stringify({ loggedIn: true, userId: "u1" }));
        tinyui().flush();
        assert.deepEqual(bridge.applied.at(-1), [["p", 1, "text", "true"]]);
        void session.signIn("paywall");
        assert.deepEqual([bridge.calls.at(-1)!.name, bridge.calls.at(-1)!.args], ["session.signIn", { source: "paywall" }]);
    });

    it("ui, linking, clipboard and analytics map to their bridge names", () => {
        void ui.toast("hi", { action: "undo" });
        assert.deepEqual([bridge.calls.at(-1)!.name, bridge.calls.at(-1)!.args], ["ui.toast", { message: "hi", action: "undo" }]);
        void ui.confirm({ message: "sure?" });
        assert.equal(bridge.calls.at(-1)!.name, "ui.confirm");
        void ui.pickDate({ value: "2026-12-07", min: "2023-12-07" });
        assert.deepEqual([bridge.calls.at(-1)!.name, bridge.calls.at(-1)!.args], ["ui.pickDate", { value: "2026-12-07", min: "2023-12-07" }]);
        void ui.pickDate();
        assert.deepEqual(bridge.calls.at(-1)!.args, {});
        void linking.openUrl("https://x");
        assert.deepEqual([bridge.calls.at(-1)!.name, bridge.calls.at(-1)!.args], ["linking.openUrl", { url: "https://x" }]);
        void clipboard.setText("ORD-1024");
        assert.deepEqual([bridge.calls.at(-1)!.name, bridge.calls.at(-1)!.args], ["clipboard.setText", { text: "ORD-1024" }]);
        void crypto.rsaEncrypt("s3cret", { publicKey: "MIIB" });
        assert.deepEqual([bridge.calls.at(-1)!.name, bridge.calls.at(-1)!.args], ["crypto.rsaEncrypt", { text: "s3cret", publicKey: "MIIB" }]);
        analytics.track("checkout_step", { step: "plan_selected", plan: "annual" });
        assert.deepEqual(bridge.sent.at(-1), { name: "analytics.track", args: { name: "checkout_step", props: { step: "plan_selected", plan: "annual" } } });
        assert.throws(() => analytics.track("x", { nested: {} as unknown as string }), (e: HostError) => e.code === "E_INVALID");
    });

    it("host.call is a J3 under the host's own name", async () => {
        const p = host.call<{ url: string }>("checkout.start", { plan: "annual" });
        const call = bridge.calls.at(-1)!;
        assert.deepEqual([call.name, call.args], ["checkout.start", { plan: "annual" }]);
        tinyui().resolve(call.cbId, JSON.stringify({ url: "https://pay" }));
        await drain();
        assert.deepEqual(await p, { url: "https://pay" });
    });

    it("store.watch reads the snapshot, subscribes, and follows K5", () => {
        bridge.queries["store.get"] = { n: 1 };
        tinyui().mount(() => {
            const cart = store.watch<{ n: number }>("cart"); // at render, like any subscription
            return h(Column, null, h(Text, { text: thunk(() => String((cart() ?? { n: 0 }).n)) }));
        }, "{}", HOST);
        tinyui().flush();
        assert.deepEqual(bridge.sent.at(-1), { name: "store.subscribe", args: { key: "cart" } });
        assert.deepEqual(bridge.applied.at(-1)!.filter((o) => o[0] === "p"), [["p", 1, "text", "1"]]);
        tinyui().emit("store:cart", JSON.stringify({ value: { n: 5 } }));
        tinyui().flush();
        assert.deepEqual(bridge.applied.at(-1), [["p", 1, "text", "5"]]);
        store.set("cart", { n: 6 });
        assert.deepEqual(bridge.sent.at(-1), { name: "store.set", args: { key: "cart", value: '{"n":6}' } });
    });

    it("events.on subscribes once per handler and navigation is fire-and-forget", () => {
        const seen: unknown[] = [];
        const named: unknown[] = [];
        tinyui().mount(() => {
            events.on("net", (p) => seen.push(p));
            navigation.onResult((r) => seen.push(r));
            navigation.onResult("pages/x", (r) => named.push(r));
            return h(Text, { text: "x" });
        }, "{}", HOST);
        tinyui().flush();
        assert.deepEqual(bridge.sent.at(-1), { name: "events.subscribe", args: { topic: "net" } });
        tinyui().emit("net", JSON.stringify({ online: true }));
        tinyui().emit("navigation.result", JSON.stringify({ result: 42, from: "pages/x" }));
        assert.deepEqual(seen, [{ online: true }, 42]);
        // a close without a result arrives as null; a named handler hears only its page
        tinyui().emit("navigation.result", JSON.stringify({ result: null, from: "pages/x" }));
        tinyui().emit("navigation.result", JSON.stringify({ result: 7, from: "pages/y" }));
        tinyui().emit("navigation.result", JSON.stringify({ result: null, from: "pages/y" }));
        assert.deepEqual(named, [42, null], "another page's close, with or without a result, is not this handler's");
        assert.deepEqual(seen, [{ online: true }, 42, null, 7, null], "the unnamed handler hears every close, null included");
        navigation.push("pages/detail", { id: 1 });
        assert.deepEqual(bridge.sent.at(-1), { name: "navigation.push", args: { page: "pages/detail", params: { id: 1 } } });
        navigation.replace("pages/next");
        assert.deepEqual(bridge.sent.at(-1), { name: "navigation.replace", args: { page: "pages/next", params: {} } });
        navigation.replace("pages/next", { id: 2 }, { since: "pages/first" });
        assert.deepEqual(bridge.sent.at(-1), { name: "navigation.replace", args: { page: "pages/next", params: { id: 2 }, since: "pages/first" } });
        navigation.pop();
        assert.deepEqual(bridge.sent.at(-1), { name: "navigation.pop", args: { result: null } });
        navigation.pop({ done: true }, { since: "pages/first" });
        assert.deepEqual(bridge.sent.at(-1), { name: "navigation.pop", args: { result: { done: true }, since: "pages/first" } });
    });
});

describe("WebSocket", () => {
    const opened = () => bridge.sent.findLast((s) => s.name === "socket.open")!.args as { id: number; url: string; protocols: string[] };
    const signal = (id: number, payload: unknown) => tinyui().emit(`socket:${id}`, JSON.stringify(payload));

    it("opens over J4 and walks the web's states: open, message, close", () => {
        const seen: unknown[] = [];
        const ws = new WebSocket("wss://example.test/feed", "v1");
        ws.onopen = (e) => seen.push(e);
        ws.onmessage = (e) => seen.push(e);
        ws.onclose = (e) => seen.push(e);
        const { id } = opened();
        assert.deepEqual(opened(), { id, url: "wss://example.test/feed", protocols: ["v1"] });
        assert.equal(ws.readyState, WebSocket.CONNECTING);
        assert.throws(() => ws.send("early"), /before the connection is open/);

        signal(id, { type: "open", protocol: "v1" });
        assert.equal(ws.readyState, WebSocket.OPEN);
        assert.equal(ws.protocol, "v1");
        ws.send("hello");
        assert.deepEqual(bridge.sent.at(-1), { name: "socket.send", args: { id, data: "hello" } });

        signal(id, { type: "message", data: "{\"n\":1}" });
        signal(id, { type: "close", code: 1000, reason: "bye", wasClean: true });
        assert.equal(ws.readyState, WebSocket.CLOSED);
        assert.deepEqual(seen, [
            { type: "open" },
            { type: "message", data: "{\"n\":1}" },
            { type: "close", code: 1000, reason: "bye", wasClean: true },
        ]);

        // closed: nothing more goes out, and a late signal reaches nobody
        const sent = bridge.sent.length;
        ws.send("late");
        ws.close();
        signal(id, { type: "message", data: "late" });
        assert.equal(bridge.sent.length, sent);
        assert.equal(seen.length, 3);
    });

    it("close() asks the host once and waits for its close signal", () => {
        const ws = new WebSocket("ws://example.test");
        const { id } = opened();
        signal(id, { type: "open", protocol: "" });
        ws.close(4000, "done");
        ws.close();
        assert.equal(ws.readyState, WebSocket.CLOSING);
        assert.deepEqual(bridge.sent.filter((s) => s.name === "socket.close" && (s.args as { id: number }).id === id), [{ name: "socket.close", args: { id, code: 4000, reason: "done", opened: true } }]);
        // closing: frames still on their way in are not delivered, as nothing can answer them
        let got = 0;
        ws.onmessage = () => { got++; };
        signal(id, { type: "message", data: "x" });
        assert.equal(got, 0);
        let closed: unknown;
        ws.onclose = (e) => { closed = e; };
        signal(id, { type: "close", code: 4000, reason: "done", wasClean: true });
        assert.deepEqual(closed, { type: "close", code: 4000, reason: "done", wasClean: true });
    });

    it("a connection that never opens reports error, then close 1006", () => {
        const seen: string[] = [];
        const ws = new WebSocket("wss://unreachable.test");
        ws.onopen = () => seen.push("open");
        ws.onerror = (e) => seen.push(`error:${e.message}`);
        ws.onclose = (e) => seen.push(`close:${e.code}:${e.wasClean}`);
        const { id } = opened();
        signal(id, { type: "error", message: "connection refused" });
        signal(id, { type: "close", code: 1006, reason: "", wasClean: false });
        assert.deepEqual(seen, ["error:connection refused", "close:1006:false"]);
        assert.equal(ws.readyState, WebSocket.CLOSED);
    });

    it("close() while connecting ignores an open that was already on its way", () => {
        const ws = new WebSocket("wss://example.test");
        let opens = 0;
        ws.onopen = () => { opens++; };
        const { id } = opened();
        ws.close();
        // the host may have finished the handshake already: it is told that this page never saw it open
        assert.deepEqual(bridge.sent.at(-1), { name: "socket.close", args: { id, code: 1000, reason: "", opened: false } });
        signal(id, { type: "open", protocol: "" });
        assert.equal(opens, 0);
        assert.equal(ws.readyState, WebSocket.CLOSING);
    });

    it("rejects what the web rejects: a non-ws URL, a reserved close code, a non-text frame", () => {
        assert.throws(() => new WebSocket("https://example.test"), SyntaxError);
        const ws = new WebSocket("wss://example.test");
        assert.throws(() => ws.close(1001), RangeError);
        assert.throws(() => ws.close(3000.5), RangeError);
        assert.throws(() => ws.close(Number.NaN), RangeError);
        // a close frame holds 123 bytes of reason, counted in UTF-8
        assert.throws(() => ws.close(1000, "é".repeat(62)), SyntaxError);
        assert.equal(ws.readyState, WebSocket.CONNECTING, "a close() that threw changed nothing");
        signal(opened().id, { type: "open", protocol: "" });
        assert.throws(() => ws.send(new Uint8Array(1) as unknown as string), TypeError);
        ws.close(1000, "a".repeat(123));
        assert.equal(ws.readyState, WebSocket.CLOSING);
    });

    it("each socket has its own topic", () => {
        const a = new WebSocket("wss://example.test/a");
        const idA = opened().id;
        const b = new WebSocket("wss://example.test/b");
        const idB = opened().id;
        assert.notEqual(idA, idB);
        const got: string[] = [];
        a.onmessage = (e) => got.push(`a:${e.data}`);
        b.onmessage = (e) => got.push(`b:${e.data}`);
        signal(idA, { type: "open", protocol: "" });
        signal(idB, { type: "open", protocol: "" });
        signal(idB, { type: "message", data: "2" });
        signal(idA, { type: "message", data: "1" });
        assert.deepEqual(got, ["b:2", "a:1"]);
    });
});
