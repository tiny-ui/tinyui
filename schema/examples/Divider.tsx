import { Column, Divider, Text } from "tinyui-core";

export default function Example() {
    return (
        <Column width="fill">
            <Text text="Account" width="fill" padding={16} />
            <Divider paddingHorizontal={16} />
            <Text text="Privacy" width="fill" padding={16} />
            {/* a dashed line: 10dp dashes 5dp apart */}
            <Divider dash={10} dashGap={5} />
        </Column>
    );
}
