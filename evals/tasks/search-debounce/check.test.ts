import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, HostFailure, open, type HttpRequest, type Page } from "../../src/check.ts";

const CATALOG = ["Green tea", "Black tea", "Oat biscuits", "Honey"];
const field = (page: Page) => page.one("TextField", (n) => n.props["placeholder"] === "Search products");
const listed = (page: Page) => page.texts().filter((t) => CATALOG.includes(t));

function search(log: string[]) {
    return (r: HttpRequest) => {
        const url = new URL(r.url, "http://host");
        assert.equal(r.method.toUpperCase(), "GET");
        assert.equal(url.pathname, "/search");
        const q = url.searchParams.get("q") ?? "";
        log.push(q);
        return { results: CATALOG.filter((name) => name.toLowerCase().includes(q.toLowerCase())).map((name, i) => ({ id: `p${i}`, name })) };
    };
}

test("searches once the user has stopped typing for 300 ms", async () => {
    const asked: string[] = [];
    const page = await open("search", { http: search(asked) });
    assert.deepEqual(asked, [], "nothing is searched before the user types");

    await page.type(field(page), "t");
    await page.advance(200);
    await page.type(field(page), "te");
    await page.advance(200);
    await page.type(field(page), "tea");
    await page.advance(299);
    assert.deepEqual(asked, [], "no request while the user is still typing");
    await page.advance(1);
    assert.deepEqual(asked, ["tea"], "one request, for what the field holds");
    assert.deepEqual(listed(page), ["Green tea", "Black tea"], page.dump());

    await page.advance(5000);
    assert.deepEqual(asked, ["tea"], "and no more after it");
    clean(page);
});

test("sends the text URL-encoded", async () => {
    const urls: string[] = [];
    const page = await open("search", { http: (r) => { urls.push(r.url); return { results: [] }; } });
    await page.type(field(page), "tea & honey");
    await page.advance(300);
    assert.deepEqual(urls, [`/search?q=${encodeURIComponent("tea & honey")}`]);
    assert.ok(page.shows('No results for "tea & honey"'), page.dump());
    clean(page);
});

test("says so when a search finds nothing", async () => {
    const asked: string[] = [];
    const page = await open("search", { http: search(asked) });
    await page.type(field(page), "coffee");
    await page.advance(300);
    assert.ok(page.shows('No results for "coffee"'), page.dump());
    assert.deepEqual(listed(page), []);

    await page.type(field(page), "honey");
    await page.advance(300);
    assert.deepEqual(listed(page), ["Honey"]);
    assert.ok(!page.texts().some((t) => t.startsWith("No results")), "the message goes with the next search");
    clean(page);
});

test("empty text searches nothing and clears the page", async () => {
    const asked: string[] = [];
    const page = await open("search", { http: search(asked) });
    await page.type(field(page), "tea");
    await page.advance(300);
    assert.deepEqual(listed(page), ["Green tea", "Black tea"]);

    await page.type(field(page), "   ");
    await page.advance(1000);
    assert.deepEqual(asked, ["tea"], "no request for blank text");
    assert.deepEqual(listed(page), [], page.dump());
    assert.ok(!page.texts().some((t) => t.startsWith("No results")), page.dump());
    clean(page);
});

test("a failed search says so until the next one", async () => {
    let offline = true;
    const asked: string[] = [];
    const page = await open("search", { http: (r) => { if (offline) throw new HostFailure("E_NETWORK", "offline"); return search(asked)(r); } });
    await page.type(field(page), "tea");
    await page.advance(300);
    assert.ok(page.shows("Search failed"), page.dump());

    offline = false;
    await page.type(field(page), "honey");
    await page.advance(300);
    assert.ok(!page.shows("Search failed"), "the failure goes with the next search");
    assert.deepEqual(listed(page), ["Honey"]);
    clean(page);
});

test("leaves no timer running when the page closes mid-wait", async () => {
    const page = await open("search", { http: () => ({ results: [] }) });
    await page.type(field(page), "tea");
    await page.advance(100);
    page.close();
    assert.equal(page.pendingTimers, 0, "the pending search is cancelled when the page closes");
});
