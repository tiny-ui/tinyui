import { Column, Image, Text } from "tinyui-core";
import dot from "../assets/dot.png";

export default function Home() {
    return <Column><Text text="home" /><Image src={dot} width={8} height={8} /></Column>;
}
