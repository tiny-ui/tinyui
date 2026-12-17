import { CodeField, Column, ref, signal, Text, type CodeFieldCommands } from "tinyui-core";

export default function Example(props: { verify: (code: string) => Promise<boolean> }) {
    const [wrong, setWrong] = signal(false);
    const cells = ref<CodeFieldCommands>();
    async function submit(code: string) {
        if (await props.verify(code)) return;
        setWrong(true);
        cells.cmd("clear");
    }
    return (
        <Column width="fill" padding={16} gap={8}>
            <Text text="Enter the code we sent you" />
            <CodeField
                ref={cells} width="fill" length={6} autoFocus autofill="oneTimeCode" error={wrong()}
                onChange={() => setWrong(false)} onComplete={(e) => void submit(e.text)}
            />
        </Column>
    );
}
