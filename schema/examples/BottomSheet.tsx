import { BottomSheet, Button, Column, signal, Text } from "tinyui-core";

export default function Example(props: { onDelete: () => void }) {
    const [open, setOpen] = signal(false);
    return (
        <Column padding={16}>
            <Button text="Delete" variant="outlined" onClick={() => setOpen(true)} />
            {/* the content is a function: it is built anew at every opening */}
            <BottomSheet open={open()} onDismiss={() => setOpen(false)}>
                {() => (
                    <Column width="fill" paddingHorizontal={24} paddingVertical={16} gap={12}>
                        <Text text="Delete this item?" style="titleMedium" />
                        <Button text="Delete" width="fill" onClick={() => { setOpen(false); props.onDelete(); }} />
                        <Button text="Cancel" width="fill" variant="text" onClick={() => setOpen(false)} />
                    </Column>
                )}
            </BottomSheet>
        </Column>
    );
}
