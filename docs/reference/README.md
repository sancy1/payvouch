# Reference demonstration
`PayVouch-reference-core.zip` is a small in-memory demonstration of the safe-execution idea in five languages, using fake providers.

It is **not** part of this codebase and must not be copied into it:
- no persistence, crash recovery, authentication or real provider;
- it predates the draft contracts in languages/, so names differ;
- known flaws: the Java test does not collect errors raised in worker threads, and the Python `resolve` reads state outside the lock.

Extract it outside this repository if you want to run it. Its own README gives the commands.
