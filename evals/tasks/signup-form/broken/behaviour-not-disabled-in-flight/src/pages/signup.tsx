import { Button, Column, Show, signal, Text, TextField } from "tinyui-core";
import { http, navigation, ui } from "tinyui-native";

export default function Signup() {
    const [email, setEmail] = signal("");
    const [password, setPassword] = signal("");
    const [emailError, setEmailError] = signal(false);
    const [passwordError, setPasswordError] = signal(false);

    async function submit() {
        const badEmail = !email().includes("@");
        const badPassword = password().length < 8;
        setEmailError(badEmail);
        setPasswordError(badPassword);
        if (badEmail || badPassword) return;
        try {
            await http.post("/signup", { email: email(), password: password() });
        } catch {
            void ui.toast("Sign up failed");
            return;
        }
        void ui.toast("Account created");
        navigation.replace("shop/home");
    }

    return (
        <Column width="fill" padding={16} gap={12}>
            <TextField width="fill" placeholder="Email" error={emailError()} onChange={(e) => { setEmail(e.text); setEmailError(false); }} />
            <Show when={emailError()}>{() => <Text text="Enter a valid email" color="error" />}</Show>
            <TextField width="fill" placeholder="Password" error={passwordError()} onChange={(e) => { setPassword(e.text); setPasswordError(false); }} />
            <Show when={passwordError()}>{() => <Text text="At least 8 characters" color="error" />}</Show>
            <Button text="Sign up" width="fill" onClick={() => void submit()} />
        </Column>
    );
}
