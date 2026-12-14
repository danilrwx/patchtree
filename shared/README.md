# Shared syntax and themes

Android and the browser extension read the same grammar versions, highlight
queries and palettes. Update parser URLs and digests in
[grammars/sources.json](grammars/sources.json). When changing a query, update
the matching file in [queries](queries/) and its source and SHA-256 digest in
the manifest. Rebuild both the ARM64 parser library and browser Wasm grammars
after parser changes. Use `FORCE=1 bash scripts/fetch-vendor.sh` from the
repository root to refresh existing browser grammar binaries.

[themes/themes.json](themes/themes.json) includes built-in palettes and schemes
from [Tinted Theming](https://github.com/tinted-theming/schemes/tree/9bd28ed313560db3c5b605c63bc4e309e78e3fc8).
See the [license notices](../android/src/main/assets/licenses/).
