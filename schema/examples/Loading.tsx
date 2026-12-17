import { Box, Loading, Show, Text } from "tinyui-core";

export default function Example(props: { message: string | undefined }) {
    return (
        <Box width="fill" padding={24} align="center">
            <Show when={props.message} fallback={() => <Loading size={32} />}>
                {(message) => <Text text={message()} />}
            </Show>
        </Box>
    );
}
