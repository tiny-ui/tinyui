// docs/native-api.md §18: a WebSocket in the shape of the web's, over J4 `socket.open` / `socket.send` / `socket.close`;
// what the connection does comes back as K5 on a topic of its own.
import { internal } from "tinyui-core";

export interface WebSocketOpenEvent {
    type: "open";
}

export interface WebSocketMessageEvent {
    type: "message";
    /** the text of one frame */
    data: string;
}

export interface WebSocketErrorEvent {
    type: "error";
    /** what went wrong, for logs: the web gives none, so code that runs in both must not depend on it */
    message: string;
}

export interface WebSocketCloseEvent {
    type: "close";
    /** the peer's close code; 1006 when the connection ended without a close frame, or never opened */
    code: number;
    reason: string;
    /** true when both sides said goodbye */
    wasClean: boolean;
}

type Signal =
    | { type: "open"; protocol: string }
    | WebSocketMessageEvent
    | WebSocketErrorEvent
    | WebSocketCloseEvent;

const URL = /^wss?:\/\//i;
/** what is left of a close frame's 125 bytes after the code */
const MAX_REASON_BYTES = 123;

/** The engine has no TextEncoder; a surrogate pair is one code point of four bytes. */
function utf8Length(text: string): number {
    let bytes = 0;
    for (const ch of text) {
        const cp = ch.codePointAt(0)!;
        bytes += cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4;
    }
    return bytes;
}
let nextId = 1;

/**
 * The web's `WebSocket`, text frames only: `new WebSocket(url, protocols?)`, the four `on…` handlers, `send`, `close`,
 * `readyState`. There is no `addEventListener` and no binary frame; a binary frame the server sends is dropped.
 * The connection carries no identity of the host's, and it ends with the page. Reconnecting and heartbeats are the
 * page's own business.
 */
export class WebSocket {
    static readonly CONNECTING = 0;
    static readonly OPEN = 1;
    static readonly CLOSING = 2;
    static readonly CLOSED = 3;
    readonly CONNECTING = 0;
    readonly OPEN = 1;
    readonly CLOSING = 2;
    readonly CLOSED = 3;

    readonly url: string;
    /** the subprotocol the server picked, "" before the connection opens or when it picked none */
    protocol = "";
    readyState: number = WebSocket.CONNECTING;
    /** kept so that code written for the web can set it; frames are text whatever it says */
    binaryType = "arraybuffer";
    onopen: ((event: WebSocketOpenEvent) => void) | null = null;
    onmessage: ((event: WebSocketMessageEvent) => void) | null = null;
    onerror: ((event: WebSocketErrorEvent) => void) | null = null;
    onclose: ((event: WebSocketCloseEvent) => void) | null = null;

    readonly #id = nextId++;
    #stop: (() => void) | null;

    constructor(url: string, protocols: string | string[] = []) {
        if (typeof url !== "string" || !URL.test(url)) throw new SyntaxError(`WebSocket: "${url}" is not a ws:// or wss:// URL`);
        this.url = url;
        this.#stop = internal.listen(`socket:${this.#id}`, (signal) => this.#on(signal as Signal));
        internal.send("socket.open", { id: this.#id, url, protocols: typeof protocols === "string" ? [protocols] : protocols });
    }

    /** One text frame. Before the connection is open it throws, as on the web; once it is closing or closed the frame is dropped. */
    send(data: string): void {
        if (this.readyState === WebSocket.CONNECTING) throw new Error("WebSocket: send() before the connection is open");
        if (this.readyState !== WebSocket.OPEN) return;
        if (typeof data !== "string") throw new TypeError("WebSocket: send() takes text; binary frames are not supported");
        internal.send("socket.send", { id: this.#id, data });
    }

    /** Starts the closing handshake, or gives up a connection that is still opening; `onclose` follows either way. */
    close(code = 1000, reason = ""): void {
        if (!Number.isInteger(code) || (code !== 1000 && (code < 3000 || code > 4999))) throw new RangeError(`WebSocket: close code ${code} is neither 1000 nor in 3000–4999`);
        if (utf8Length(reason) > MAX_REASON_BYTES) throw new SyntaxError(`WebSocket: a close reason is at most ${MAX_REASON_BYTES} bytes of UTF-8`);
        if (this.readyState === WebSocket.CLOSING || this.readyState === WebSocket.CLOSED) return;
        // the host goes by what this page saw: its open signal may be on its way while the page still reads CONNECTING
        const opened = this.readyState === WebSocket.OPEN;
        this.readyState = WebSocket.CLOSING;
        internal.send("socket.close", { id: this.#id, code, reason, opened });
    }

    #on(signal: Signal): void {
        if (this.readyState === WebSocket.CLOSED) return;
        switch (signal.type) {
            case "open":
                // close() while it was opening: the host is already giving the connection up
                if (this.readyState !== WebSocket.CONNECTING) return;
                this.readyState = WebSocket.OPEN;
                this.protocol = signal.protocol;
                this.onopen?.({ type: "open" });
                return;
            case "message":
                if (this.readyState === WebSocket.OPEN) this.onmessage?.(signal);
                return;
            case "error":
                this.onerror?.(signal);
                return;
            case "close":
                this.readyState = WebSocket.CLOSED;
                this.#stop?.();
                this.#stop = null;
                this.onclose?.(signal);
                return;
        }
    }
}
