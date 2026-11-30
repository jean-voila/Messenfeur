# Contributing

Thank you for helping. Messenfeur is in early development, so open an issue before starting a
large change.

- Read [AGENTS.md](AGENTS.md) (working rules, commands, device tests) and
  [docs/architecture.md](docs/architecture.md) (how the core, the apps and the services fit).
- Everything in the repository is written in English. Every new string of the apps goes into
  English and French.
- The Rust core owns the state the apps show. The apps render it and keep no copy.
- Run the tests that cover your change: `cd core && cargo test --workspace`,
  `cd core/instagram-go && go test ./...`, `cd android && ./gradlew :app:testDebugUnitTest`.
- Never work around a service's own security (second factors, captchas, safety numbers,
  registration locks), and never put real account data, tokens or message contents in issues,
  logs, tests or screenshots. Use the demo build for screenshots.
- Visuals follow [design/IDENTITY.md](design/IDENTITY.md).

By contributing, you agree that your contribution is licensed under the
[AGPL-3.0](LICENSE).
