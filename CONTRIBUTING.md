# Contributing
1. Pick a sprint in docs/delivery/backlog/sprints.csv whose dependencies are done.
2. Read its prompt in docs/delivery/prompts/ and the rules in AGENTS.md.
3. Branch: `<language>/<sprint-id>-short-name`, for example `python/P1.3-S1-money`.
4. Tests first. Commit messages: `feat(python/core): ...`, `spec: ...`, `ci: ...`.
5. Open a pull request using the template and attach the sprint evidence record.

Money, state and cryptography changes need a second reviewer. A solo developer re-reviews after a day and flags the change for outside review.

## Changing shared behaviour
Edit specification/ and conformance/ first, record a decision in docs/architecture/decisions/, then update each released language.
