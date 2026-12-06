# kmpy-h11

Kotlin Multiplatform transliteration scaffold for [h11 `v0.16.0`][upstream].

- **Upstream archive**: `h11-0.16.0.tar.gz`
- **SHA-256**: `4e35b956cf45792e4caa5885e69fba00bdbc6ffafbfa020300e549b208ee5ff1`
- **License**: `MIT`
- **Kotlin namespace**: `io.github.kotlinmania.h11`
- **Package source root**: `tmp/h11-0.16.0/h11/` (11 package `.py` modules)
- **Upstream source inventory (excl. tests/docs)**: 13 `.py`
- **Sibling `kmpy-*` dependencies**: none (zero-dependency leaf)

## Transliteration & Verification

```sh
./scripts/regenerate-python.sh
./scripts/regenerate-python.sh --check
./gradlew test
./gradlew build
```

[upstream]: https://github.com/python-hyper/h11
