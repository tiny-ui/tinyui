import { BackHandler, Button, Column, signal, TextField } from "tinyui-core";
import { navigation, ui } from "tinyui-native";

export type Result = { text: string };

export default function Note(props: { text: string }) {
    const [draft, setDraft] = signal(props.text);
    const [dirty, setDirty] = signal(false);

    async function leave() {
        if (await ui.confirm({ message: "Discard your changes?" })) navigation.pop();
    }

    return (
        <Column width="fill" height="fill" padding={16} gap={12}>
            <TextField width="fill" initialText={props.text} singleLine={false} onChange={(e) => { setDraft(e.text); setDirty(true); }} />
            <Button text="Save" enabled={dirty()} onClick={() => navigation.pop({ text: draft() } satisfies Result)} />
            {/* only while there is something to lose; otherwise back goes to the host as usual */}
            <BackHandler enabled={dirty()} onBack={() => void leave()} />
        </Column>
    );
}
