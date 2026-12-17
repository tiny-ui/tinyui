import { action, CodeField, Column, ref, Show, signal, Text, type CodeFieldCommands } from "tinyui-core";
import { HostError, http, navigation, ui } from "tinyui-native";

export default function Code() {
    const [wrong, setWrong] = signal(false);
    const cells = ref<CodeFieldCommands>();
    const [, setCode] = signal("");

    const [verify, verifying] = action(async (code: string) => {
        try {
            await http.post("/verify", { code });
        } catch (e) {
            if (e instanceof HostError && e.code === "E_HTTP" && e.status === 400) {
                setWrong(true);
                setCode("");
            } else {
                void ui.toast("Something went wrong");
            }
            return;
        }
        navigation.replace("shop/home");
    });

    return (
        <Column width="fill" padding={16} gap={12}>
            <Text text="Enter the 6-digit code" style="titleMedium" />
            <CodeField
                ref={cells} width="fill" length={6} autoFocus error={wrong()} enabled={!verifying()}
                onChange={() => setWrong(false)} onComplete={(e) => void verify(e.text)}
            />
            <Show when={wrong()}>{() => <Text text="Wrong code, try again" color="error" />}</Show>
        </Column>
    );
}
