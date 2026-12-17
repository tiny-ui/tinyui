import { Box, Popover, signal, Text, TextField } from "tinyui-core";

export default function Example() {
    const [focused, setFocused] = signal(false);
    return (
        // the parent is the anchor: the card floats next to this Box
        <Box width="fill">
            <TextField width="fill" placeholder="Password" keyboard="password" onFocusChange={(e) => setFocused(e.focused)} />
            <Popover open={focused()} placement="above" matchAnchorWidth>
                <Text text="At least 8 characters, with a letter and a digit" padding={16} />
            </Popover>
        </Box>
    );
}
