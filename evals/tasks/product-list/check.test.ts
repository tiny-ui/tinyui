import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, HostFailure, open, type HttpRequest } from "../../src/check.ts";

const ITEMS = [
    { id: "p1", name: "Green tea", price: 4 },
    { id: "p2", name: "Oat biscuits", price: 3 },
    { id: "p3", name: "Honey", price: 9 },
];

test("shows a loading indicator, then the products in order", async () => {
    const requests: HttpRequest[] = [];
    const page = await open("products", { holding: true, http: (r) => { requests.push(r); return { items: ITEMS }; } });
    assert.ok(page.all("Loading").length > 0, `a Loading shows while the request is on its way\n${page.dump()}`);
    assert.ok(!page.shows("Green tea") && !page.shows("Could not load products") && !page.shows("No products"), page.dump());

    await page.settle();
    assert.equal(requests.length, 1, "one request");
    assert.equal(requests[0]!.method.toUpperCase(), "GET");
    assert.equal(requests[0]!.url, "/products");
    assert.equal(page.all("Loading").length, 0, `the indicator goes once the products are there\n${page.dump()}`);
    const texts = page.texts();
    const at = ITEMS.map((item) => texts.indexOf(item.name));
    assert.ok(at.every((i) => i >= 0) && at[0]! < at[1]! && at[1]! < at[2]!, `names in the order received: ${texts.join(" | ")}`);
    for (const price of ["$4", "$3", "$9"]) assert.ok(page.shows(price), `${price} shows\n${page.dump()}`);
    assert.ok(!page.shows("No products") && !page.shows("Could not load products"), page.dump());
    clean(page);
});

test("says so when there are no products", async () => {
    const page = await open("products", { http: () => ({ items: [] }) });
    assert.ok(page.shows("No products"), page.dump());
    assert.equal(page.all("Loading").length, 0);
    clean(page);
});

test("offers a retry when the request fails, and the retry asks again", async () => {
    let attempts = 0;
    const page = await open("products", {
        http: () => {
            if (++attempts === 1) throw new HostFailure("E_NETWORK", "offline");
            return { items: ITEMS };
        },
    });
    assert.ok(page.shows("Could not load products"), page.dump());
    assert.equal(page.all("Loading").length, 0, "no indicator next to the failure");
    assert.ok(!page.shows("Green tea"));

    await page.click(page.byText("Retry", "Button"));
    assert.equal(attempts, 2, "Retry makes the request again");
    assert.ok(page.shows("Green tea") && page.shows("$9"), page.dump());
    assert.ok(!page.shows("Could not load products"), "the failure goes once the retry succeeds");
    clean(page);
});
