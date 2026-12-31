import { Button, Column, Dialog, signal, Text } from "tinyui-core";

export default function Example(props: { email: string; onChat: () => void }) {
    const [open, setOpen] = signal(false);
    return (
        <Column padding={16}>
            <Button text="Contact us" variant="outlined" onClick={() => setOpen(true)} />
            {/* the content is a function: it is built anew at every opening. It brings its own padding, and scrolls when it is taller than the screen */}
            <Dialog open={open()} onDismiss={() => setOpen(false)}>
                {() => (
                    <Column width="fill" padding={24} gap={16} scroll>
                        <Text text="Contact us" style="headlineSmall" />
                        <Text text={props.email} color="onSurfaceVariant" />
                        <Button text="Chat with us" width="fill" onClick={() => { setOpen(false); props.onChat(); }} />
                        <Button text="Close" width="fill" variant="text" onClick={() => setOpen(false)} />
                    </Column>
                )}
            </Dialog>
        </Column>
    );
}
