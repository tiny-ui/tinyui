// Built-in component schemas, the single source of truth for both sides (docs/components.md).
// Regenerate with `pnpm schema` at the repo root; CI checks the generated files are current.
import Column from "./components/column.ts";
import Row from "./components/row.ts";
import Box from "./components/box.ts";
import Text from "./components/text.ts";
import Button from "./components/button.ts";
import RadioButton from "./components/radio-button.ts";
import Checkbox from "./components/checkbox.ts";
import TextField from "./components/text-field.ts";
import LazyColumn from "./components/lazy-column.ts";
import Spacer from "./components/spacer.ts";
import Icon from "./components/icon.ts";
import Loading from "./components/loading.ts";
import BottomSheet from "./components/bottom-sheet.ts";
import Dialog from "./components/dialog.ts";
import Divider from "./components/divider.ts";
import CodeField from "./components/code-field.ts";
import Select from "./components/select.ts";
import Option from "./components/option.ts";
import Popover from "./components/popover.ts";
import TopAppBar from "./components/top-app-bar.ts";
import BackHandler from "./components/back-handler.ts";
import Menu from "./components/menu.ts";
import Tabs from "./components/tabs.ts";
import SectionHeader from "./components/section-header.ts";
import IndexBar from "./components/index-bar.ts";
import Image from "./components/image.ts";
import TabPager from "./components/tab-pager.ts";
import Tab from "./components/tab.ts";
import PullToRefresh from "./components/pull-to-refresh.ts";
import AnimatedShow from "./components/animated-show.ts";

export default [Column, Row, Box, Text, Button, RadioButton, TextField, LazyColumn, Spacer, Icon, Loading, BottomSheet, Dialog, Divider, Checkbox, CodeField, Select, Option, Popover, TopAppBar, BackHandler, Menu, Tabs, SectionHeader, IndexBar, Image, TabPager, Tab, PullToRefresh, AnimatedShow];
