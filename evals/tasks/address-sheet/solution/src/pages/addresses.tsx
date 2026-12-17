import { BottomSheet, Button, Column, For, Row, Show, signal, Text } from "tinyui-core";

export default function Addresses() {
    const [addresses, setAddresses] = signal(["Home", "Office", "Parents"]);
    // the address the sheet is asking about; the sheet is open while there is one
    const [pending, setPending] = signal<string | undefined>(undefined);

    function remove(name: string) {
        setAddresses(addresses().filter((a) => a !== name));
        setPending(undefined);
    }

    return (
        <Column width="fill" height="fill" padding={16} gap={12}>
            <Show when={addresses().length > 0} fallback={() => <Text text="No addresses" color="onSurfaceVariant" />}>
                {() => (
                    <Column width="fill" gap={8}>
                        <For each={addresses()} key={(name) => name}>
                            {(name) => (
                                <Row width="fill" align="center" gap={8}>
                                    <Text text={name()} weight={1} />
                                    <Button text="Remove" variant="text" onClick={() => setPending(name())} />
                                </Row>
                            )}
                        </For>
                    </Column>
                )}
            </Show>
            <BottomSheet open={pending() !== undefined} onDismiss={() => setPending(undefined)}>
                {() => {
                    // read once, as the sheet opens: the question does not go blank while the sheet slides away
                    const name = pending() ?? "";
                    return (
                        <Column width="fill" paddingHorizontal={24} paddingVertical={16} gap={12}>
                            <Text text={`Remove ${name}?`} style="titleMedium" />
                            <Button text="Yes, remove" width="fill" onClick={() => remove(name)} />
                            <Button text="Keep" width="fill" variant="text" onClick={() => setPending(undefined)} />
                        </Column>
                    );
                }}
            </BottomSheet>
        </Column>
    );
}
