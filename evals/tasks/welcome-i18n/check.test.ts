import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { join } from "node:path";
import { test } from "node:test";
import { clean, open, workspaceDir, type Page } from "../../src/check.ts";

const props = { name: "Ana", unread: 3 };
const english = (page: Page) => page.shows("Welcome, Ana!") && page.shows("You have 3 new messages") && page.byText("Continue", "Button") !== undefined;
const spanish = (page: Page) => page.shows("¡Hola, Ana!") && page.shows("Tienes 3 mensajes nuevos") && page.byText("Continuar", "Button") !== undefined;

test("the project declares English as its fallback and has both languages", async () => {
    const config = JSON.parse(await readFile(join(workspaceDir(), "tinyui.config.json"), "utf8")) as { defaultLocale?: string; i18n?: string };
    assert.equal(config.defaultLocale, "en");
    for (const locale of ["en", "es"]) await readFile(join(workspaceDir(), config.i18n ?? "i18n", `${locale}.json`), "utf8");
});

test("English", async () => {
    const page = await open("welcome", { props, locale: "en" });
    assert.ok(english(page), page.dump());
    clean(page);
});

test("Spanish", async () => {
    const page = await open("welcome", { props: { name: "Luz", unread: 12 }, locale: "es" });
    assert.ok(page.shows("¡Hola, Luz!") && page.shows("Tienes 12 mensajes nuevos"), page.dump());
    page.byText("Continuar", "Button");
    clean(page);
});

test("a language the project has no texts for falls back to English", async () => {
    const page = await open("welcome", { props, locale: "fr" });
    assert.ok(english(page), page.dump());
    clean(page);
});

test("the texts follow the language while the page is open", async () => {
    const page = await open("welcome", { props, locale: "en" });
    await page.setLocale("es");
    assert.ok(spanish(page), page.dump());
    assert.ok(!page.shows("Welcome, Ana!"));
    await page.setLocale("en");
    assert.ok(english(page), page.dump());
    clean(page);
});

test("the button closes the page", async () => {
    const page = await open("welcome", { props, locale: "en" });
    await page.click(page.byText("Continue", "Button"));
    assert.equal(page.sent.filter((m) => m.name === "navigation.pop").length, 1, JSON.stringify(page.sent));
    clean(page);
});
