// docs/native-api.md §6: J3 `http.request` through a channel; non-2xx rejects E_HTTP with status, headers and body.
import { internal } from "tinyui-core";

export interface HttpOptions {
    headers?: Record<string, string>;
    /** ms; rejects with E_TIMEOUT */
    timeout?: number;
    /**
     * Notes for the host's channel, never sent: no channel puts them on the wire (`{ captchaScene: "signup" }`).
     * What a tag means is between the page and that host's channel; the built-in `default` channel ignores them.
     */
    tags?: Record<string, string>;
}

export interface HttpResponse<T = unknown> {
    status: number;
    headers: Record<string, string>;
    /** parsed JSON body, or the text when it is not JSON */
    body: T;
}

/** A file on the device that this page downloaded: a reference, not its content or its path. Good for as long as the page is open. */
export interface FileRef {
    readonly id: string;
    /** with its extension: `voucher.pdf` */
    readonly name: string;
    /** the server's media type, lower case, without parameters; `application/octet-stream` when it named none */
    readonly type: string;
    /** bytes */
    readonly size: number;
}

export interface DownloadOptions extends HttpOptions {
    /** `GET` unless set */
    method?: string;
    body?: unknown;
    /** What to call the file; unset, the server's name for it (`Content-Disposition`), else the end of the URL. */
    fileName?: string;
}

export interface DownloadResponse {
    status: number;
    headers: Record<string, string>;
    file: FileRef;
}

export interface HttpClient {
    /**
     * Saves the response as a file; `files.open(file)` shows it. Rejects like `request` (E_HTTP with the body, when the
     * status is not 2xx), and with E_QUOTA when the device cannot store it. A 2xx is not yet the file you wanted: a
     * gateway may answer 200 with an error in JSON, so check `file.type`.
     */
    download(url: string, options?: DownloadOptions): Promise<DownloadResponse>;
    request<T = unknown>(method: string, url: string, body?: unknown, options?: HttpOptions): Promise<HttpResponse<T>>;
    get<T = unknown>(url: string, options?: HttpOptions): Promise<HttpResponse<T>>;
    post<T = unknown>(url: string, body?: unknown, options?: HttpOptions): Promise<HttpResponse<T>>;
    put<T = unknown>(url: string, body?: unknown, options?: HttpOptions): Promise<HttpResponse<T>>;
    delete<T = unknown>(url: string, options?: HttpOptions): Promise<HttpResponse<T>>;
}

function channel(name: string): HttpClient {
    const request = <T>(method: string, url: string, body?: unknown, options: HttpOptions = {}) =>
        internal.call<HttpResponse<T>>("http.request", { channel: name, method, url, ...(body !== undefined && { body }), ...options });
    return {
        request,
        get: (url, options) => request("GET", url, undefined, options),
        post: (url, body, options) => request("POST", url, body, options),
        put: (url, body, options) => request("PUT", url, body, options),
        download: (url, { method = "GET", ...options } = {}) => internal.call<DownloadResponse>("http.download", { channel: name, method, url, ...options }),
        delete: (url, options) => request("DELETE", url, undefined, options),
    };
}

const fallback = channel("default");

/**
 * A channel the host registered (`"app"`): its requests go out with the host's identity. [name] must be a string
 * literal so `tinyui build` can list it (docs/build-chain.md §5.1).
 */
export function client(name: string): HttpClient {
    return channel(name);
}

export const request = fallback.request;
export const get = fallback.get;
export const post = fallback.post;
export const put = fallback.put;
export const download = fallback.download;
export { del as delete };
const del = fallback.delete;
