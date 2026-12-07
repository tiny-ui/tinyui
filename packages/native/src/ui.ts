// docs/native-api.md §10: M3 snackbar, text dialogs and date picker drawn by the page itself.
import { internal } from "tinyui-core";

export interface ToastOptions {
    action?: string;
    duration?: "short" | "long";
}

/** Resolves "action" when the action was tapped, "dismissed" otherwise. */
export function toast(message: string, options: ToastOptions = {}): Promise<"action" | "dismissed"> {
    return internal.call("ui.toast", { message, ...options });
}

export interface AlertOptions {
    title?: string;
    message: string;
    /** defaults to the framework's own "OK" in the current language */
    confirm?: string;
}

export function alert(options: AlertOptions): Promise<void> {
    return internal.call("ui.alert", { ...options });
}

export interface ConfirmOptions extends AlertOptions {
    cancel?: string;
}

/** True when confirmed; dismissing counts as cancel. */
export function confirm(options: ConfirmOptions): Promise<boolean> {
    return internal.call("ui.confirm", { ...options });
}

export interface PickDateOptions {
    /** The day selected when the picker opens, as `yyyy-MM-dd`; one outside `min` … `max` is not selected. */
    value?: string;
    /** The first and the last day that can be picked, as `yyyy-MM-dd`; unset leaves that side open. */
    min?: string;
    max?: string;
    /** defaults to the framework's own "Select date" in the current language */
    title?: string;
    confirm?: string;
    cancel?: string;
}

/**
 * Asks for one day of the calendar. Resolves the day as `yyyy-MM-dd`, a calendar date without a time zone
 * (`i18n.parseDate` turns it into an instant), or null when the picker was dismissed.
 */
export function pickDate(options: PickDateOptions = {}): Promise<string | null> {
    return internal.call("ui.pickDate", { ...options });
}
