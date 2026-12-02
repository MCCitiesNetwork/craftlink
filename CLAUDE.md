# CraftLink

One repo, two halves that ship together under one version number. The design is in `docs/superpowers/specs/`, the plan in `docs/superpowers/plans/`.

## Layout

- `plugin/`: the Paper plugin. Multi-module Gradle build, run from this folder:
  - `api`: `PlayerLinkedEvent`, `PlayerUnlinkedEvent` (compiles against Paper)
  - `core`: the forum client, contract records, job dispatcher, poller, backoff, link service (no Paper, no `api`)
  - `platform/paper-plugin`: the plugin itself: commands, config, messages, job handlers, wiring
- `xenforo/`: the XenForo add-on `MinecraftCitiesNetwork/craftlink`. Its PHP is in `xenforo/upload/src/addons/MinecraftCitiesNetwork/craftlink/`, linked into the test forum.
- `contract/`: the API. Both halves test against `contract/v1/*.json`.
- `scripts/scrub-check.sh`: run before every commit.

## Commands

| What | Command |
|---|---|
| Plugin build, Checkstyle and tests | `cd plugin && ./gradlew build` |
| Plugin tests only | `cd plugin && ./gradlew test` |
| Plugin test server | `cd plugin && ./gradlew runServer` |
| Add-on checks and zip | `python3 xenforo/build.py` |
| Refresh the test forum after a build | `cd $DF/www && php cmd.php xf-addon:rebuild MinecraftCitiesNetwork/craftlink -n && php cmd.php xf:run-jobs` |
| One add-on test | `DF=$DF node xenforo/dev/e2e/<name>.js` |
| Add-on PHPUnit tests (prototype, in-process, rolled back) | `cd xenforo/php-tests && composer install && vendor/bin/phpunit` |
| Contract samples | `python3 contract/check.py` |
| Old-name check | `zsh scripts/scrub-check.sh` |

`$DF` is the `xenforo-dev` folder. Start the forum with `$DF/start.sh` first.

The add-on tests are: `install`, `api_link_codes`, `api_jobs`, `api_groups`, `api_status`, `link_page`, `register`, `account`, `acp`, `acp_groups`, `display`, `widget`, `contract`, `import` and `user_delete`. Each resets its own data. `uninstall_check.sh` runs after an uninstall.

## Rules

- **Test forum path.** This repo lives in `xenforo-dev/addons/craftlink`. The add-on's test scripts in `xenforo/dev/e2e/` find the forum **five** folders up, one more than the other add-ons, because the add-on sits inside `xenforo/`.
- **The import test** adds the old add-on's two `xf_user` columns as a fixture and drops them afterwards. The old add-on itself is never installed on the test forum.
- **Test-only PHP** (`dev/e2e/Dev.php`, `call.php`, `seed.php`) lives outside the add-on folder, so it never ships.
- **Nothing from the old add-on.** Never copy code, text or images from the add-on this replaces. Its names may appear only in the import code, its phrases and the design docs. `scripts/scrub-check.sh` enforces this, because the git history will be published.
- **Commits.** Commit only when the user asks. Use git's configured author. Never commit a personal name, an email address or a `/Users/...` path.
- **Versions.** `plugin/gradle.properties` holds the version. `build.py` writes it into the add-on's `addon.json` (without `-SNAPSHOT`, with XenForo's version_id), so there is one place to bump.
- **XenForo template pitfalls found here:**
  - `ajax="false"` on `<xf:form>` still makes an AJAX form. Leave the attribute out for a plain form.
  - `<xf:inforow>` ignores `label`. Use `<xf:formrow>` for a labelled row.
  - In the ACP user editor, only the first tab has a Save button. Fields that save with the user go in that tab.
