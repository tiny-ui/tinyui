Add an addresses page to this project, in `src/pages/addresses.tsx`.

The page starts with three addresses, in this order: `Home`, `Office`, `Parents`.

- Each address is a row showing its name and a button labelled `Remove`.
- Tapping `Remove` opens a bottom sheet that asks `Remove <name>?` (for example `Remove Office?`) and has two buttons, `Yes, remove` and `Keep`.
- `Yes, remove` removes that address from the list and closes the sheet. `Keep` closes the sheet and removes nothing. So does dismissing the sheet, by swiping it down or tapping outside it.
- When no address is left, the page shows the text `No addresses`.
