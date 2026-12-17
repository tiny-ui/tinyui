import { allocateCbId, cancelPending, registerPending, send } from "./host.ts";

declare const __host_call: (name: string, cbId: number, argsJson: string) => void;

/** `setTimeout` on top of the host timer (J3 `timer.schedule`); ids share the cbId space. */
export function setTimeout(fn: () => void, ms = 0): number {
    const cbId = allocateCbId();
    registerPending(cbId, { resolve: () => fn(), reject: () => {} });
    __host_call("timer.schedule", cbId, JSON.stringify({ ms }));
    return cbId;
}

/** interval id → the timeout armed for its next run */
const intervals = new Map<number, number>();

export function clearTimeout(id: number): void {
    // one id space, as on the web: either clear takes either kind of id
    const armed = intervals.get(id);
    if (armed !== undefined) {
        intervals.delete(id);
        id = armed;
    }
    cancelPending(id);
    send("timer.cancel", { cbId: id });
}

/**
 * `setInterval` as a chain of [setTimeout]: every run is a transaction of its own. The next run is armed before [fn]
 * is called, so an [fn] that throws does not stop the interval, and one that clears it stops it at once.
 */
export function setInterval(fn: () => void, ms = 0): number {
    const id = allocateCbId();
    const arm = (): void => {
        intervals.set(id, setTimeout(() => {
            if (!intervals.has(id)) return;
            arm();
            fn();
        }, ms));
    };
    arm();
    return id;
}

export function clearInterval(id: number): void {
    clearTimeout(id);
}

/** The engine has no timers (quickjs-libc is not linked); a host that already has them (Node tests) keeps its own. */
export function installGlobals(g: Record<string, unknown>): void {
    if ("setTimeout" in g) return;
    g["setTimeout"] = setTimeout;
    g["clearTimeout"] = clearTimeout;
    g["setInterval"] = setInterval;
    g["clearInterval"] = clearInterval;
}
