import { BackHandler, Column, signal, TextField } from "tinyui-core";
import { navigation, ui } from "tinyui-native";

export default function Example() {
    const [dirty, setDirty] = signal(false);
    async function leave() {
        if (await ui.confirm({ message: "Discard your changes?", confirm: "Discard", cancel: "Keep editing" })) navigation.pop();
    }
    return (
        <Column width="fill" padding={16}>
            <TextField width="fill" placeholder="Note" onChange={() => setDirty(true)} />
            {/* only while there is something to lose; otherwise back goes to the host as usual */}
            <BackHandler enabled={dirty()} onBack={() => void leave()} />
        </Column>
    );
}
