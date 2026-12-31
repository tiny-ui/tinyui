import { BottomSheet, Box, Button, Column, Dialog, Divider, Icon, Loading, observable, RadioButton, Row, Show, signal, Text, TextField } from "tinyui-core";
import { analytics, cached, clipboard, http, i18n, linking, session, storage, ui } from "tinyui-native";
import bolt from "@material-symbols/svg-400/outlined/bolt.svg";
import check from "@material-symbols/svg-400/outlined/check.svg";
import chevron from "@material-symbols/svg-400/outlined/chevron_right.svg";
import copyIcon from "@material-symbols/svg-400/outlined/content_copy.svg";
import agent from "@material-symbols/svg-400/outlined/support_agent.svg";
import heart from "../assets/heart.svg";

type Plan = "annual" | "monthly";

const SUPPORT_EMAIL = "support@example.com";

/** One page per framework capability of ADR-007, with no host capability of its own (docs/native-api.md). */
export default function Features() {
    const t = i18n.t;
    const [count, setCount] = signal(storage.get<number>("count") ?? 0);
    const state = observable({ plan: "annual" as Plan });
    const [sheet, setSheet] = signal(false);
    const [support, setSupport] = signal(false);
    const openedAt = Date.now();
    const time = () => i18n.formatDate(openedAt, "yyyy-MM-dd HH:mm:ss");
    const [zen] = cached("zen", () => http.get<string>("https://api.github.com/zen").then((r) => r.body));

    function tap() {
        setCount(count() + 1);
        storage.set("count", count());
        analytics.track("features_tap", { count: count() });
    }

    async function toast() {
        if ((await ui.toast(t("features.toast.message"), { action: t("features.toast.undo") })) === "action") setCount(Math.max(0, count() - 1));
    }

    async function copy() {
        await clipboard.setText(time());
        void ui.toast(t("features.copied"));
    }

    async function clear() {
        if (!(await ui.confirm({ message: t("features.confirm.message") }))) return;
        setCount(0);
        storage.remove("count");
    }

    return (
        <Column width="fill" height="fill" scroll padding={16} gap={12}>
            <Row align="center" gap={8}>
                <Icon icon={bolt} tint="primary" />
                <Text text={t("features.title")} style="titleLarge" />
            </Row>
            <Text text={t("features.locale", { locale: i18n.locale() })} style="bodyMedium" />
            <Row align="center" gap={8}>
                <Icon icon={heart} tint="error" size={20} />
                <Text text={t("features.count", { count: count() })} />
            </Row>
            <Row gap={8}>
                <Button text={t("features.tap")} onClick={tap} />
                <Button text={t("features.toast")} variant="outlined" onClick={() => void toast()} />
            </Row>
            <Row gap={8}>
                <Button text={t("features.confirm")} variant="outlined" onClick={() => void clear()} />
                <Button text={t("features.open")} variant="text" onClick={() => void linking.openUrl("https://tinyui.app")} />
            </Row>
            <PlanRow label={t("features.plan.annual")} selected={state.plan === "annual"} onClick={() => (state.plan = "annual")} />
            <PlanRow label={t("features.plan.monthly")} selected={state.plan === "monthly"} onClick={() => (state.plan = "monthly")} />
            <Row align="center" gap={8}>
                <Text text={session.state().loggedIn ? t("features.session.in", { user: session.state().userId ?? "" }) : t("features.session.out")} />
                <Show when={!session.state().loggedIn}>{() => <Button text={t("features.signin")} variant="text" onClick={() => void session.signIn("features")} />}</Show>
            </Row>
            <Divider />
            <Text text={t("features.time", { zone: i18n.timeZone(), time: time() })} />
            <Row gap={8}>
                <Button text={t("features.copy")} variant="outlined" onClick={() => void copy()} />
                <Button text={t("features.sheet")} variant="outlined" onClick={() => setSheet(true)} />
            </Row>
            <Button text={t("features.dialog")} variant="outlined" onClick={() => setSupport(true)} />
            <BottomSheet open={sheet()} onDismiss={() => setSheet(false)}>
                {() => (
                    <Column width="fill" paddingHorizontal={24} paddingVertical={16} gap={12}>
                        <Text text={t("features.sheet.title")} style="titleMedium" />
                        <Text text={t("features.sheet.body")} style="bodyMedium" />
                        {/* a new field at every opening, focused as it appears */}
                        <TextField width="fill" placeholder={t("features.sheet.note")} autoFocus />
                        <Row gap={12}>
                            {/* a toast while the sheet is up shows in the sheet, not under it */}
                            <Button text={t("features.toast")} variant="outlined" onClick={() => void toast()} />
                            <Button text={t("features.sheet.close")} onClick={() => setSheet(false)} />
                        </Row>
                    </Column>
                )}
            </BottomSheet>
            <Dialog open={support()} onDismiss={() => setSupport(false)}>
                {() => <Support onClose={() => setSupport(false)} />}
            </Dialog>
            <Show when={zen() !== undefined} fallback={() => <Box padding={8}><Loading /></Box>}>
                {() => <Text text={t("features.zen", { text: zen() ?? "" })} style="bodySmall" color="onSurfaceVariant" />}
            </Show>
        </Column>
    );
}

function PlanRow(p: { label: string; selected: boolean; onClick: () => void }) {
    return (
        <Row width="fill" align="center" gap={8} padding={8} cornerRadius={12} role="radio" selected={p.selected}
            background={p.selected ? "secondaryContainer" : "surfaceContainer"} onClick={() => p.onClick()}>
            <RadioButton selected={p.selected} />
            <Text text={p.label} />
        </Row>
    );
}

/** What a dialog of plain text cannot hold: rows to tap, and an icon that answers. A new one at every opening, so `copied` starts over. */
function Support(props: { onClose: () => void }) {
    const t = i18n.t;
    const [copied, setCopied] = signal(false);

    async function mail() {
        try {
            await linking.openUrl(`mailto:${SUPPORT_EMAIL}`);
        } catch {
            void ui.toast(t("features.dialog.noMail"));
        }
    }

    async function copy() {
        await clipboard.setText(SUPPORT_EMAIL);
        setCopied(true);
        setTimeout(() => setCopied(false), 2000);
    }

    return (
        <Column width="fill" paddingVertical={24} gap={16} align="center" scroll>
            <Icon icon={agent} tint="primary" size={40} />
            <Text text={t("features.dialog.title")} style="headlineSmall" />
            <Box paddingHorizontal={24}>
                <Text text={t("features.dialog.body")} style="bodyMedium" color="onSurfaceVariant" />
            </Box>
            <Column width="fill">
                <Row width="fill" align="center" paddingHorizontal={24}>
                    <Row weight={1} paddingVertical={12} role="button" onClick={() => void mail()}>
                        <Text text={SUPPORT_EMAIL} color="primary" />
                    </Row>
                    <Icon icon={copied() ? check : copyIcon} label={t(copied() ? "features.copied" : "features.dialog.copy")} onClick={() => void copy()} />
                </Row>
                <Row width="fill" align="center" paddingHorizontal={24} paddingVertical={12} role="button" onClick={() => { props.onClose(); void ui.toast(t("features.dialog.chat")); }}>
                    <Text text={t("features.dialog.chat")} weight={1} />
                    <Icon icon={chevron} tint="onSurfaceVariant" />
                </Row>
            </Column>
            <Button text={t("features.dialog.close")} variant="text" onClick={props.onClose} />
        </Column>
    );
}
