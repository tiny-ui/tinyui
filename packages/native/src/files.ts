// docs/native-api.md §19
import { internal } from "tinyui-core";
import type { FileRef } from "./http.ts";

/**
 * Shows a file from `http.download` with the system: Android's app for its type, iOS's preview. Resolves once handed
 * over, not when the user returns; rejects with E_UNSUPPORTED when nothing on the device opens it.
 */
export function open(file: FileRef): Promise<void> {
    return internal.call("files.open", { id: file.id });
}
