import { Icon, Menu, Option, Row, signal, Text } from "tinyui-core";
import check from "@material-symbols/svg-400/outlined/check.svg";
import arrowDown from "@material-symbols/svg-400/outlined/keyboard_arrow_down.svg";

export default function Example() {
    const [open, setOpen] = signal(false);
    const [sort, setSort] = signal("newest");
    return (
        // the parent is the anchor: the menu drops from this Row
        <Row role="button" align="center" gap={4} padding={8} onClick={() => setOpen(true)}>
            <Text text={`Sort: ${sort()}`} style="labelLarge" />
            <Icon icon={arrowDown} size={20} />
            <Menu open={open()} value={sort()} selectedIcon={check} onDismiss={() => setOpen(false)} onSelect={(e) => setSort(e.value)}>
                <Option value="newest" text="Newest first" />
                <Option value="oldest" text="Oldest first" />
            </Menu>
        </Row>
    );
}
