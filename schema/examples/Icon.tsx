import { Icon, Row, Text } from "tinyui-core";
import bolt from "@material-symbols/svg-400/outlined/bolt.svg";

export default function Example() {
    return (
        <Row align="center" gap={8}>
            {/* decorative next to its text, so no label */}
            <Icon icon={bolt} size={20} tint="primary" />
            <Text text="Fast charging" />
        </Row>
    );
}
