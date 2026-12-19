import { Button, Column, Text, TopAppBar } from "tinyui-core";
import chevronLeft from "@material-symbols/svg-400/outlined/chevron_left.svg";

export default function Example(props: { onSave: () => void }) {
    return (
        <Column width="fill" height="fill">
            <TopAppBar title="Edit profile" backIcon={chevronLeft} backLabel="Back">
                {/* children are the actions at the end of the bar */}
                <Button text="Save" variant="text" onClick={() => props.onSave()} />
            </TopAppBar>
            <Text text="The page goes here" padding={16} />
        </Column>
    );
}
