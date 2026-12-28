import { AnimatedShow, Button, Column, signal, Text } from "tinyui-core";

export default function Example(props: { save: () => Promise<string> }) {
    // what to tell the user; null while there is nothing to tell
    const [notice, setNotice] = signal<{ text: string } | null>(null);
    return (
        <Column width="fill" padding={16} gap={12}>
            <AnimatedShow when={notice()}>
                {/* read `n`, not `notice()`: the text is still there while it fades out, and `notice()` is null by then */}
                {(n) => <Text text={n().text} color="primary" />}
            </AnimatedShow>
            <Button text="Save" onClick={async () => setNotice({ text: await props.save() })} />
            <Button text="Dismiss" variant="text" onClick={() => setNotice(null)} />
        </Column>
    );
}
