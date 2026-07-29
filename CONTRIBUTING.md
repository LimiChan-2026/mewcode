# Contributing to MewCode

Thanks for contributing.

## Before you start

- Search existing issues and pull requests before opening a new one.
- Discuss substantial behaviour or architecture changes in an issue first.
- Do not include API keys, provider responses containing credentials, or personal data in commits, logs, screenshots, or issue reports.
- Security vulnerabilities must follow [SECURITY.md](SECURITY.md), not the public issue tracker.

## Development workflow

1. Fork the repository and create a focused branch from `main`.
2. Make a small, reviewable change with tests where practical.
3. Run the relevant checks locally:

   ```text
   # Windows
   .\gradlew.bat clean test --no-daemon

   # macOS / Linux
   ./gradlew clean test --no-daemon
   ```

4. Update documentation when behaviour, configuration, or user-facing commands change.
5. Open a pull request using the provided template.

## Pull request expectations

- Explain the problem and the proposed solution.
- Keep unrelated formatting or refactoring in separate pull requests.
- State how the change was tested and any known limitations.
- Ensure the pull request contains no local `.mewcode/config.yaml`, session data, build outputs, or generated extracted artifacts.

By contributing, you agree to follow the [Code of Conduct](CODE_OF_CONDUCT.md).
