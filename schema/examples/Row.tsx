import { Button, Row, signal, Text } from "tinyui-core";

export default function Example() {
    const [following, setFollowing] = signal(false);
    return (
        <Row width="fill" padding={16} gap={12} align="center">
            {/* weight gives the name whatever the button leaves */}
            <Text text="Ada Lovelace" weight={1} maxLines={1} />
            <Button text={following() ? "Following" : "Follow"} variant="outlined" onClick={() => setFollowing(!following())} />
        </Row>
    );
}
