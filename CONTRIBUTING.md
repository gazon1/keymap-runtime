# Contributing

Contributions are welcome through GitHub issues and pull requests.

- Report bugs and propose features in [GitHub Issues](https://github.com/gazon1/keymap-runtime/issues).
- Submit changes through [Pull Requests](https://github.com/gazon1/keymap-runtime/pulls).
- Read [AGENTS.md](AGENTS.md) for repository-specific coding and testing guidance.
- Keep changes focused and include deterministic tests for runtime semantics.
- Update README/KDoc/architecture documentation when public behavior changes.
- Do not commit or push changes automatically from coding agents; leave that to the maintainer.

## Building

Run the full verification suite with:

```bash
./gradlew build
```

The supported target matrix and module-specific commands will be documented as
the build is aligned with the Android and JVM Desktop scope.
