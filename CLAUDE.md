# CraftLink

One repo, two halves that ship together under one version number. The design is in `docs/superpowers/specs/`, the plan in `docs/superpowers/plans/`.

## Layout

- `plugin/`: the Paper plugin. Multi-module Gradle build, run from this folder:
  - `api`: `PlayerLinkedEvent`, `PlayerUnlinkedEvent` (compiles against Paper)
  - `core`: the forum client, contract records, job dispatcher, poller, poll loop, backoff, main-thread handoff, group and status reporters, link service, punishment sync (no Paper, no `api`)
  - `platform/paper-plugin`: the plugin itself: commands, config, messages, job handlers, wiring. It loads feature modules from `plugins/CraftLink/modules/` and stops them after its own threads.
  - `modules/libertybans`, `modules/deportation` and `modules/nuvotifier`: feature modules, a jar each. The first two register with `PunishmentRegistry` in `core`. Only a module's binding class may name the other plugin's types.
- `xenforo/`: the XenForo add-on `MinecraftCitiesNetwork/craftlink`. Its PHP is in `xenforo/upload/src/addons/MinecraftCitiesNetwork/craftlink/`, linked into the test forum.
- `contract/`: the API. Both halves test against `contract/v1/*.json`.
- `docs/bot-api.md`: the forum's API for the network's Discord bot, which lives in another repo.
- `scripts/scrub-check.sh`: run before every commit.

## Commands

| What | Command |
|---|---|
| Plugin build, Checkstyle and tests | `cd plugin && ./gradlew build` |
| Plugin tests only | `cd plugin && ./gradlew test` |
| Plugin test server | `cd plugin && ./gradlew runServer` |
| Add-on checks and zip | `python3 xenforo/build.py` |
| Refresh the test forum after a build | `cd $DF/www && php cmd.php xf-addon:rebuild MinecraftCitiesNetwork/craftlink -n && php cmd.php xf:run-jobs` |
| Check `_data` against what the forum loaded | `php xenforo/dev/data_check.php $DF/www` (after a refresh). It catches typos in the hand-written XML. |
| Add-on browser and HTTP tests | `cd xenforo/dev/e2e && npm ci && DF=$DF npx playwright test` (add a file name, e.g. `display`, to run one). The report is in `$DF/logs/craftlink-e2e-report`. |
| Add-on PHPUnit tests (in-process, each rolled back) | `cd xenforo/php-tests && composer install && vendor/bin/phpunit` |
| Contract samples | `python3 contract/check.py` |
| Old-name check | `zsh scripts/scrub-check.sh` |

`$DF` is the `xenforo-dev` folder. Start the forum with `$DF/start.sh` first.

The tests can use a copy of the forum instead, so several can run at once: set `DF` to the copy, `FORUM_URL` to its address for the browser tests, and `XF_ROOT` to its `www` folder for PHPUnit.

The add-on has two kinds of test:

- **PHPUnit** (`xenforo/php-tests`): the API endpoints, the job queue, group sync, the recompute job, storing punishments and their sync, staff actions, appeals and their form, votes, and user deletion. They boot the forum in-process through `hampel/xenforo-test-framework`, run each test in a transaction that is rolled back, and clear CraftLink's tables first. Assert API error codes, not phrase text: the plugin branches on the codes. Never save an `XF:UserGroup` in a test; it rebuilds permissions and commits the transaction, so insert the row instead.
- **Playwright tests** (`xenforo/dev/e2e/*.spec.js`, run by `@playwright/test`, one at a time), for what needs a real request or a browser: `install`, `api_http` (the JSON wire format against `contract/v1`, keys on a private or closed forum, two servers claiming at once), `bot_api`, `link_page`, `register`, `account`, `resync`, `acp`, `acp_groups`, `acp_punishments`, `punishments`, `actions`, `appeals`, `appeal_form`, `appeal_code`, `votes`, `advanced_forms`, `display`, `widget` and `import`. Each resets its own data, so a retry starts clean. `check(name, actual, expected)` is a soft assertion: a test reports every broken check, not only the first. Minecraft head images are answered locally, so the tests don't reach mc-heads.net. `uninstall_check.sh` runs after an uninstall.

## Rules

- **Test forum path.** This repo lives in `xenforo-dev/addons/craftlink`. The add-on's test scripts in `xenforo/dev/e2e/` find the forum **five** folders up, one more than the other add-ons, because the add-on sits inside `xenforo/`.
- **The import test** adds the old add-on's two `xf_user` columns as a fixture and drops them afterwards. The old add-on itself is never installed on the test forum.
- **Test-only PHP** (`dev/e2e/Dev.php`, `call.php`, `seed.php`) lives outside the add-on folder, so it never ships.
- **Nothing from the old add-on.** Never copy code, text or images from the add-on this replaces. Its names may appear only in the import code, its phrases and the design docs. `scripts/scrub-check.sh` enforces this, because the git history will be published.
- **Commits.** Commit only when the user asks. Use git's configured author. Never commit a personal name, an email address or a `/Users/...` path.
- **CI** (`.github/workflows/ci.yml`) runs the plugin build, the static checks, and the add-on tests on a fresh forum. The XenForo package comes from the private `MCCitiesNetwork/xenforo-release` repo through the `XF_PACKAGE_DEPLOY_KEY` secret. Pull requests from forks never get secrets, so run the add-on tests locally before merging one.
- **Releases** include `hashes.json`, as XenForo's own release builder writes it, so the forum's file health check covers the add-on.
- **Versions.** `plugin/gradle.properties` holds the version. `build.py` writes it into the add-on's `addon.json` (without `-SNAPSHOT`, with XenForo's version_id), so there is one place to bump.
- **Released since 0.1.0.** Forums run it, so a change to the add-on's tables needs an upgrade step in `Setup.php` (`upgrade<version_id>Step1`), never an edit to `installStep1` alone. Releases are tagged with the bare version (`0.1.0`), published as GitHub releases with five files (the zip, `craftlink-paper`, `craftlink-libertybans`, `craftlink-deportation` and `craftlink-nuvotifier`), and followed by a commit opening the next `-SNAPSHOT`.
- **XenForo template pitfalls found here:**
  - `ajax="false"` on `<xf:form>` still makes an AJAX form. Leave the attribute out for a plain form.
  - `<xf:inforow>` ignores `label`. Use `<xf:formrow>` for a labelled row.
  - In the ACP user editor, only the first tab has a Save button. Fields that save with the user go in that tab.
  - Member addresses carry the page number in the route (`page-2`), so a member action reads it with `filterPage($params->page)`.
  - Write each icon's name out in a template. XenForo only serves icons it finds that way.
- **Swapping the add-on's link in the forum** (upgrade and clean install checks): PHP remembers a folder's real place for two minutes. Wait that long before testing, or the web server uses the old files.
