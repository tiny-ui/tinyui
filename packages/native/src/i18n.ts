// docs/native-api.md §8: the package's own strings; the framework loads them and follows the host's language.
import { HostError, internal, signal } from "tinyui-core";

/** Augmented by `src/generated/i18n.ts`, which `tinyui check` writes: each key and the names of its `{placeholders}` (never when it has none). */
export interface I18nKeys {}

type Key = [keyof I18nKeys] extends [never] ? string : keyof I18nKeys & string;
type Args<K> = K extends keyof I18nKeys
    ? [I18nKeys[K]] extends [never] ? [] : [args: Record<I18nKeys[K] & string, string | number>]
    : [args?: Record<string, string | number>];

const [current, setCurrent] = signal("");
const [zone, setZone] = signal("");
let subscribed = false;

function follow(): void {
    if (subscribed) return;
    subscribed = true;
    setCurrent(internal.query<string>("i18n.locale"));
    setZone(internal.query<string>("i18n.timeZone"));
    internal.send("i18n.subscribe", {});
    internal.listen("i18n.locale", (p) => setCurrent((p as { locale: string }).locale));
    internal.listen("i18n.timeZone", (p) => setZone((p as { timeZone: string }).timeZone));
}

/** The language strings resolve against (BCP 47); an accessor, bindings re-run when the host changes it. */
export function locale(): string {
    follow();
    return current();
}

/**
 * The languages the App can be set to (BCP 47), in the host's order; empty when the host names none. They are the
 * host's to decide: a language picker lists the ones among these that the package has a name for.
 */
export function locales(): string[] {
    // a host older than this query answers null
    return internal.query<string[] | null>("i18n.locales") ?? [];
}

/**
 * J3: asks the host to change the App's language; once it has, [locale] and every `t()` binding follow. Rejects
 * with E_UNSUPPORTED when the host does not let pages set it, E_INVALID for a language the App does not have.
 */
export function setLocale(locale: string): Promise<void> {
    return internal.call<void>("i18n.setLocale", { locale });
}

/** The string for [key] in the current language, falling back towards the package default; `{name}` filled from args. */
export function t<K extends Key>(key: K, ...rest: Args<K>): string {
    follow();
    current();
    const text = internal.query<string>("i18n.t", { key });
    const args = rest[0] as Record<string, string | number> | undefined;
    return args ? text.replace(/\{([A-Za-z0-9_]+)\}/g, (m, name: string) => (name in args ? String(args[name]) : m)) : text;
}

/** The time zone dates are shown in (IANA, e.g. "Asia/Shanghai"); an accessor, bindings re-run when the host changes it. */
export function timeZone(): string {
    follow();
    return zone();
}

// a field is a whole run of one letter, so "MMM" is rejected rather than read as "MM" + "M"; a quoted run is literal and '' one quote (Unicode date patterns)
const TOKEN = /'((?:[^']|'')*)'|([A-Za-z])\2*/g;
const pad = (n: number, width: number) => String(n).padStart(width, "0");

/**
 * [epochMs] in the current [timeZone] as [pattern]: numeric fields only (`yyyy MM M dd d HH H mm ss SSS`), anything
 * else between letters is kept as is, `'…'` quotes letters. Another letter throws HostError E_INVALID.
 */
export function formatDate(epochMs: number, pattern: string): string {
    follow();
    zone();
    // beyond ±8.64e15 ms Date is invalid and every field would read NaN
    const invalid = () => new HostError("E_INVALID", `i18n.formatDate: ${epochMs} is not a time Date can hold`);
    // isFinite first: Date would coerce null / true / "1" into a time
    if (!Number.isFinite(epochMs) || Number.isNaN(new Date(epochMs).getTime())) throw invalid();
    // the offset at that instant, so daylight saving follows the date rather than today
    const d = new Date(epochMs + internal.query<number>("i18n.zoneOffset", { ms: epochMs }) * 60_000);
    if (Number.isNaN(d.getTime())) throw invalid();
    return pattern.replace(TOKEN, (m, quoted: string | undefined) => {
        if (quoted !== undefined) return quoted === "" ? "'" : quoted.replaceAll("''", "'");
        switch (m) {
            case "yyyy": return pad(d.getUTCFullYear(), 4);
            case "MM": return pad(d.getUTCMonth() + 1, 2);
            case "M": return String(d.getUTCMonth() + 1);
            case "dd": return pad(d.getUTCDate(), 2);
            case "d": return String(d.getUTCDate());
            case "HH": return pad(d.getUTCHours(), 2);
            case "H": return String(d.getUTCHours());
            case "mm": return pad(d.getUTCMinutes(), 2);
            case "ss": return pad(d.getUTCSeconds(), 2);
            case "SSS": return pad(d.getUTCMilliseconds(), 3);
            default: throw new HostError("E_INVALID", `i18n.formatDate: "${m}" in "${pattern}" is not a supported field`);
        }
    });
}

/** What a field of [parseDate] accepts and where it goes: a run of digits of that length, into that part of the date. */
const FIELDS: Record<string, [digits: string, part: number]> = {
    yyyy: ["\\d{4}", 0], MM: ["\\d{2}", 1], M: ["\\d{1,2}", 1], dd: ["\\d{2}", 2], d: ["\\d{1,2}", 2],
    HH: ["\\d{2}", 3], H: ["\\d{1,2}", 3], mm: ["\\d{2}", 4], ss: ["\\d{2}", 5], SSS: ["\\d{3}", 6],
};
const literal = (text: string) => text.replace(/[.*+?^${}()|[\]\\\/-]/g, "\\$&");
const DAY = 86_400_000;

/**
 * The instant [text] names in the current [timeZone], read by [pattern]: [formatDate] the other way, with the same
 * fields. A field the pattern leaves out is the start of its range, so `parseDate("2026-01-01", "yyyy-MM-dd")` is that
 * day's midnight. Throws HostError E_INVALID when [text] does not fit [pattern] or names no real time (`2026-02-30`).
 *
 * Where clocks go back, a time that comes twice reads as the first of the two; where they go forward, a time that
 * never comes reads as later by the hour skipped (02:30 as 03:30), as java.time and Temporal's "compatible" do.
 */
export function parseDate(text: string, pattern: string): number {
    follow();
    zone();
    // the pattern as a regular expression, one group per field; `into` says which part of the date each group is
    const into: number[] = [];
    let source = "";
    let last = 0;
    for (const m of pattern.matchAll(TOKEN)) {
        source += literal(pattern.slice(last, m.index));
        last = m.index + m[0].length;
        if (m[1] !== undefined) {
            source += literal(m[1] === "" ? "'" : m[1].replaceAll("''", "'"));
            continue;
        }
        const field = FIELDS[m[0]];
        if (!field) throw new HostError("E_INVALID", `i18n.parseDate: "${m[0]}" in "${pattern}" is not a supported field`);
        source += `(${field[0]})`;
        into.push(field[1]);
    }
    source += literal(pattern.slice(last));
    const invalid = () => new HostError("E_INVALID", `i18n.parseDate: "${text}" is not a time written as "${pattern}"`);
    const found = typeof text === "string" ? new RegExp(`^${source}$`).exec(text) : null;
    if (!found) throw invalid();
    const parts = [1970, 1, 1, 0, 0, 0, 0];
    const given = new Set<number>();
    into.forEach((part, i) => {
        const value = Number(found[i + 1]);
        // a field written twice says one thing: "2026-01 (2025)" as "yyyy-MM (yyyy)" is no time
        if (given.has(part) && parts[part] !== value) throw invalid();
        given.add(part);
        parts[part] = value;
    });
    const [year, month, day, hour, minute, second, ms] = parts as [number, number, number, number, number, number, number];
    // the wall time as if it were UTC; setUTCFullYear because Date.UTC reads a year under 100 as 19xx
    const date = new Date(0);
    date.setUTCFullYear(year, month - 1, day);
    date.setUTCHours(hour, minute, second, ms);
    // Date rolls what is out of range over (month 13, the 30th of February): what comes back must be what went in
    if (date.getUTCFullYear() !== year || date.getUTCMonth() !== month - 1 || date.getUTCDate() !== day
        || date.getUTCHours() !== hour || date.getUTCMinutes() !== minute || date.getUTCSeconds() !== second) throw invalid();
    const wall = date.getTime();
    const offset = (at: number) => internal.query<number>("i18n.zoneOffset", { ms: at }) * 60_000;
    // the offset can only be asked of an instant, which is what is being looked for. A day either side of the wall
    // time gives the offset before and after any change near it; an instant is right when the zone, asked there,
    // answers the offset it was made with
    const before = offset(wall - DAY);
    const after = offset(wall + DAY);
    if (before === after) return wall - before;
    // the greater offset makes the earlier instant: tried first, so a time that comes twice is its first coming
    for (const tried of [Math.max(before, after), Math.min(before, after)]) {
        if (offset(wall - tried) === tried) return wall - tried;
    }
    // no such wall time that day: the clocks skipped it
    return wall - before;
}
