import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, HostFailure, open, type HttpRequest, type Page } from "../../src/check.ts";

const field = (page: Page) => page.one("CodeField");
const toasts = (page: Page) => page.calls.filter((c) => c.name === "ui.toast").map((c) => c.args["message"]);
const WRONG = "Wrong code, try again";

test("sends the code when the sixth digit is in, and goes home when it is right", async () => {
    const requests: HttpRequest[] = [];
    const page = await open("code", { http: (r) => { requests.push(r); return { ok: true }; } });
    assert.ok(page.shows("Enter the 6-digit code"), page.dump());
    assert.equal(Number(field(page).props["length"] ?? 6), 6);

    await page.type(field(page), "12345");
    assert.equal(requests.length, 0, "five digits send nothing");

    page.holding = true;
    await page.type(field(page), "123456");
    assert.equal(field(page).props["enabled"], false, `the field is disabled while the request is on its way\n${page.dump()}`);
    await page.settle();
    page.holding = false;

    assert.equal(requests.length, 1);
    assert.equal(requests[0]!.method.toUpperCase(), "POST");
    assert.equal(requests[0]!.url, "/verify");
    assert.deepEqual(requests[0]!.body, { code: "123456" });
    const replaced = page.sent.filter((m) => m.name === "navigation.replace");
    assert.equal(replaced.length, 1, JSON.stringify(page.sent));
    assert.equal(replaced[0]!.args["page"], "shop/home");
    assert.ok(!page.shows(WRONG));
    clean(page);
});

test("a wrong code empties the field and says so until the user types again", async () => {
    const codes: unknown[] = [];
    const page = await open("code", {
        http: (r) => {
            codes.push((r.body as { code?: string }).code);
            if (codes.length === 1) throw new HostFailure("E_HTTP", "bad request", { status: 400, headers: {}, body: { error: "wrong_code" } });
            return { ok: true };
        },
    });
    await page.type(field(page), "000000");
    assert.ok(page.shows(WRONG), page.dump());
    assert.equal(page.fieldText(field(page)), "", "the field is emptied");
    assert.notEqual(field(page).props["enabled"], false, "the user can type again");
    assert.equal(page.sent.filter((m) => m.name.startsWith("navigation.")).length, 0);
    assert.deepEqual(toasts(page), [], "a wrong code is not a toast");

    await page.type(field(page), "1");
    assert.ok(!page.shows(WRONG), "the message goes when the user types");
    await page.type(field(page), "123456");
    assert.deepEqual(codes, ["000000", "123456"]);
    assert.equal(page.sent.filter((m) => m.name === "navigation.replace").length, 1);
    clean(page);
});

test("any other failure is a toast, and what was typed stays", async () => {
    const page = await open("code", { http: () => { throw new HostFailure("E_NETWORK", "offline"); } });
    await page.type(field(page), "654321");
    assert.deepEqual(toasts(page), ["Something went wrong"]);
    assert.ok(!page.shows(WRONG), page.dump());
    assert.equal(page.fieldText(field(page)), "654321", "the code stays in the field");
    assert.notEqual(field(page).props["enabled"], false);
    assert.equal(page.sent.filter((m) => m.name.startsWith("navigation.")).length, 0);
    clean(page);
});

test("a server error is not a wrong code", async () => {
    const page = await open("code", { http: () => { throw new HostFailure("E_HTTP", "server error", { status: 500, headers: {}, body: "" }); } });
    await page.type(field(page), "654321");
    assert.deepEqual(toasts(page), ["Something went wrong"]);
    assert.ok(!page.shows(WRONG), page.dump());
    assert.equal(page.fieldText(field(page)), "654321");
    clean(page);
});
