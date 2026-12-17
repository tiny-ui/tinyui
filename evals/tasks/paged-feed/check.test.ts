import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, HostFailure, open, type HttpRequest, type Page } from "../../src/check.ts";

const PAGES: Record<string, { items: { id: string; title: string }[]; nextPage: number | null }> = {
    "1": { items: [{ id: "a1", title: "First post" }, { id: "a2", title: "Second post" }], nextPage: 2 },
    "2": { items: [{ id: "b1", title: "Third post" }, { id: "b2", title: "Fourth post" }], nextPage: 3 },
    "3": { items: [{ id: "c1", title: "Fifth post" }], nextPage: null },
};
const ALL = ["First post", "Second post", "Third post", "Fourth post", "Fifth post"];
const pageOf = (r: HttpRequest) => new URL(r.url, "http://host").searchParams.get("page");
const listed = (page: Page, known = ALL) => page.texts().filter((t) => known.includes(t));
const toasts = (page: Page) => page.calls.filter((c) => c.name === "ui.toast").map((c) => c.args["message"]);

function feed(log: string[]) {
    return (r: HttpRequest) => {
        assert.equal(r.method.toUpperCase(), "GET");
        assert.equal(new URL(r.url, "http://host").pathname, "/feed");
        log.push(pageOf(r) ?? "none");
        return PAGES[pageOf(r) ?? ""] ?? { items: [], nextPage: null };
    };
}

test("loads page 1, then a page more each time the list reaches its end", async () => {
    const asked: string[] = [];
    const page = await open("feed", { http: feed(asked) });
    assert.deepEqual(asked, ["1"]);
    assert.deepEqual(listed(page), ALL.slice(0, 2), page.dump());
    const list = () => page.one("LazyColumn");

    await page.fire(list(), "onReachEnd");
    assert.deepEqual(asked, ["1", "2"]);
    assert.deepEqual(listed(page), ALL.slice(0, 4), "the new posts come after the ones already listed");

    await page.fire(list(), "onReachEnd");
    assert.deepEqual(asked, ["1", "2", "3"]);
    assert.deepEqual(listed(page), ALL, page.dump());

    await page.fire(list(), "onReachEnd");
    assert.deepEqual(asked, ["1", "2", "3"], "after the last page nothing more is asked for");
    assert.deepEqual(listed(page), ALL);
    clean(page);
});

test("does not ask for a page twice while it is on its way", async () => {
    const asked: string[] = [];
    const page = await open("feed", { http: feed(asked) });
    page.holding = true;
    await page.fire(page.one("LazyColumn"), "onReachEnd");
    await page.fire(page.one("LazyColumn"), "onReachEnd");
    await page.settle();
    page.holding = false;
    assert.deepEqual(asked, ["1", "2"], "one request for page 2");
    assert.deepEqual(listed(page), ALL.slice(0, 4), "and its posts once");
    clean(page);
});

test("a pull loads page 1 again and replaces the list when it arrives", async () => {
    const asked: string[] = [];
    let fresh = false;
    const page = await open("feed", {
        http: (r) => {
            const answer = feed(asked)(r);
            return fresh && pageOf(r) === "1" ? { items: [{ id: "n1", title: "Newest post" }, ...PAGES["1"]!.items], nextPage: 2 } : answer;
        },
    });
    await page.fire(page.one("LazyColumn"), "onReachEnd");
    assert.deepEqual(listed(page), ALL.slice(0, 4));

    fresh = true;
    const known = ["Newest post", ...ALL];
    const pull = page.one("PullToRefresh");
    page.holding = true;
    await page.pull(pull);
    assert.ok(page.refreshing(pull), "the indicator shows while page 1 is on its way");
    assert.deepEqual(listed(page, known), ALL.slice(0, 4), "what was listed stays until the new page arrives");
    await page.settle();
    page.holding = false;

    assert.deepEqual(asked, ["1", "2", "1"]);
    assert.ok(!page.refreshing(pull), "the indicator goes once the refresh is done");
    assert.deepEqual(listed(page, known), ["Newest post", "First post", "Second post"], "page 1 replaces everything");

    await page.fire(page.one("LazyColumn"), "onReachEnd");
    assert.deepEqual(asked, ["1", "2", "1", "2"], "paging starts over after a refresh");
    assert.deepEqual(listed(page, known), ["Newest post", ...ALL.slice(0, 4)]);
    clean(page);
});

test("a page that fails to load leaves the list as it was, and says so", async () => {
    const asked: string[] = [];
    let offline = false;
    const page = await open("feed", { http: (r) => { if (offline) throw new HostFailure("E_NETWORK", "offline"); return feed(asked)(r); } });
    offline = true;
    await page.fire(page.one("LazyColumn"), "onReachEnd");
    assert.deepEqual(toasts(page), ["Could not load the feed"]);
    assert.deepEqual(listed(page), ALL.slice(0, 2), page.dump());

    const pull = page.one("PullToRefresh");
    await page.pull(pull);
    assert.deepEqual(toasts(page), ["Could not load the feed", "Could not load the feed"]);
    assert.ok(!page.refreshing(pull), "the indicator goes after a failed refresh too");
    assert.deepEqual(listed(page), ALL.slice(0, 2));

    offline = false;
    await page.fire(page.one("LazyColumn"), "onReachEnd");
    assert.deepEqual(listed(page), ALL.slice(0, 4), "the page that failed is asked for again");
    clean(page);
});
