A little less formality and a little more humor when interacting with the user are generally appreciated.

## Start here

- This repository owns the Aragonite Alexandria Android client, not the Hosting service or the legacy ForestNote app.
- Read `docs/current-state.md` when starting a fresh task. It points to current plans and records the uncommitted implementation checkpoint; dated historical plans are not current deployment authorization.
- For cross-repository work, read `../AragoniteAlexandriaServer/docs/project-map.md` and the other repository's instructions before changing it. Keep shared contracts in their owning project; do not duplicate implementations.
- The Alexandria/Rhizome cloud deployment and porting step is deliberately paused by the user. Do not resume it merely because an older plan says it is next.

## Working agreements

- Preserve existing dirty work and device libraries. Never uninstall or clear app data to bypass a signature mismatch; use certificate-matched in-place upgrades.
- Check `settings.gradle.kts` and `gradle/rhizome-integration-revision.txt` before builds: the sibling Rhizome checkout must be clean and match the exact pin. Do not reset that checkout automatically.
- Keep parsing, storage, recognition and network work off Android's main thread. Do not let incoming sync interrupt active handwriting.
- Reuse shared Penu/menu styling and recognition queues. Controls belong near the top, overlays must not reflow content, small screens remain supported, and images preserve aspect ratio. No pancakes.
- Use Android string resources and the existing reader localization bridge. Titles/buttons use title capitalization; sentences and instructions use normal sentence capitalization.
- One author, multiple devices. Hosting's separate customers do not introduce collaborative multi-user editing into a library.
- Report separately: source implementation, fresh automated tests, installed artifact, framebuffer evidence, and human pen/ghosting observations. An old `/tmp` report is historical evidence, not a new pass.

See the handoff for build commands and device-test boundaries. Keep this file short; update the handoff and owning plans after a meaningful checkpoint. This file is intentionally tracked despite the inherited `AGENTS.md` ignore pattern.
