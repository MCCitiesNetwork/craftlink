# CraftLink

One repo, two halves that ship together under one version number. Read `docs/superpowers/specs/` for the design and `docs/superpowers/plans/` for the current plan.

## Layout

- `plugin/`: the Paper plugin. Multi-module Gradle build (`api`, `core`, `platform/paper-plugin`). Run Gradle from this folder.
- `xenforo/`: the XenForo add-on `MinecraftCitiesNetwork/craftlink`. Its PHP is in `xenforo/upload/src/addons/MinecraftCitiesNetwork/craftlink/`, linked into the test forum.
- `contract/`: the API. `python3 contract/check.py` checks the samples.
- `scripts/scrub-check.sh`: run before every commit.

## Rules

- **Test forum path.** This repo lives in `xenforo-dev/addons/craftlink`. The add-on's test scripts in `xenforo/dev/e2e/` find the forum **five** folders up, one more than the other add-ons, because the add-on sits inside `xenforo/`.
- **Nothing from the old add-on.** Never copy code, text or images from the add-on this replaces. Its names may appear only in the import code and the design docs. `scripts/scrub-check.sh` enforces this, because the git history will be published.
- **Commits.** Commit only when the user asks. Use git's configured author. Never commit a personal name, an email address or a `/Users/...` path.
- **Versions.** `plugin/gradle.properties` holds the version. The add-on's `addon.json` must match it, without `-SNAPSHOT`.
