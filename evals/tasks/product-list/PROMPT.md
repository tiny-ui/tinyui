Add a product list page to this project, in `src/pages/products.tsx`.

- When the page opens it requests `GET /products` through the host's HTTP capability. The response body is JSON: `{ "items": [{ "id": "p1", "name": "Green tea", "price": 4 }] }`.
- While the request is on its way the page shows a loading indicator.
- When it succeeds, the page lists the products in the order received. Each row shows the product's name and its price as a separate text, written like `$4`.
- When there are no products, the page shows the text `No products`.
- When the request fails, the page shows the text `Could not load products` and a button labelled `Retry`, which makes the request again.
