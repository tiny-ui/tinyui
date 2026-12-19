Add two pages to this project: a catalog in `src/pages/catalog.tsx` and a product page in `src/pages/detail.tsx`.

The catalog has three products, in this order:

| id | name |
| --- | --- |
| p1 | Green tea |
| p2 | Oat biscuits |
| p3 | Honey |

Catalog:

- It shows the text `Cart: 0`, with the number following how many products were added to the cart.
- Each product is a row showing its name. Tapping the row opens the product page on top of the catalog, giving it the product's `id` and `name`.
- When the product page closes having added the product, the cart count goes up by one. When it closes any other way, the count stays.

Product page:

- It is opened with the props `id: string` and `name: string`, and shows the name and the text `Product p2` (the id).
- A button labelled `Add to cart` closes the page and hands `{ "added": "<id>" }` back to the page that opened it.
- A button labelled `Back` closes the page handing nothing back.
