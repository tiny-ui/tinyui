import { action, Button, Column, signal, TextField } from "tinyui-core";
import { http, navigation, ui } from "tinyui-native";

export default function Signup() {
    const [email, setEmail] = signal("");
    const [password, setPassword] = signal("");
    const [emailError, setEmailError] = signal(false);
    const [passwordError, setPasswordError] = signal(false);

    const [submit, submitting] = action(async () => {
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
    });

    return (
        <Column width="fill" padding={16} gap={12}>
            <TextField
                width="fill"
                placeholder="Email"
                keyboard="email"
                imeAction="next"
                error={emailError()}
                {...(emailError() ? { supportingText: "Enter a valid email" } : {})}
                onChange={(e) => { setEmail(e.text); setEmailError(false); }}
            />
            <TextField
                width="fill"
                placeholder="Password"
                keyboard="password"
                error={passwordError()}
                {...(passwordError() ? { supportingText: "At least 8 characters" } : {})}
                onChange={(e) => { setPassword(e.text); setPasswordError(false); }}
            />
            <Button text="Sign up" width="fill" enabled={!submitting()} onClick={() => void submit()} />
        </Column>
    );
}
