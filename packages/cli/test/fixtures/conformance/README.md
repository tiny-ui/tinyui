# conformance

The page project behind `testdata/package/`: one package with every kind of file a package carries (page bytecode, a
nested page, strings in two languages, an image), plus `data/untyped.bin`, which `pnpm conformance` adds and only
`hashes` names: it stands for a kind of file no manifest field knows yet. `pnpm conformance` builds and bundles it with `signing-key.pem`, a
key made for this test only; the CLI, the runtime and the Gradle plugin all read that one output, so a file one of them
does not pick up fails its tests. `pnpm conformance:check` (CI) fails when the committed output is not what the current
CLI produces.
