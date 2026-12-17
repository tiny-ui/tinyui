Add a cart page to this project, in `src/pages/cart.tsx`, with a reusable component in `src/components/price-tag.tsx`.

- `src/components/price-tag.tsx` exports a component `PriceTag` with the props `label: string`, `amount: number` and `currency: string`. It shows one line of text, `<label>: <amount> <currency>`, for example `Total: 15 USD`.
- The page keeps a quantity, starting at 1. One item costs 5 USD.
- The page shows the quantity as the text `Quantity: 1`, and the cost of that many items with `PriceTag`, labelled `Total`.
- A button labelled `More` raises the quantity by one. A button labelled `Less` lowers it by one and is disabled while the quantity is 1.
