# CraftLink Foundation Implementation Plan

> **Historical.** This is the plan as it was carried out. The code has changed since, so some classes and fields named here no longer exist. The specs in `../specs/` describe the current design.

**Goal:** A player can link their Minecraft account to their forum account through `/link`, the forum and the plugin exchange work through a job queue, and old MineSync links can be imported.
**Spec:** `docs/superpowers/specs/2026-12-01-foundation-design.md`

## What changed during implementation

The plan below is kept as written. These are the differences from it, and the reasons:

- **ACP fields, not an ACP tab.** In the ACP user editor only the first tab has a Save button, and the other tabs load separately. The Minecraft fields sit in a "Minecraft account" section above Save instead.
- **A message page after linking, not a redirect.** A redirect after a plain form drops the success message, so the link page shows "Your Minecraft account is linked" itself.
- **Blank names stay blank on import.** The name column holds 17 characters, too few for a UUID. Pages show the UUID when the name is blank.
- **The import entry is always in the menu.** XenForo can't hide an admin menu entry by condition. The page says when there is nothing to import.
- **80 plugin tests, not 79.** An extra client test covers XenForo's missing-key replies (`no_api_key_in_request`, `api_key_not_found`), which would otherwise look like an outage.
- **Deleting a user unlinks them** (`user_delete.js`). Links live in their own table, so they must be removed with the user. Found in review after the plan was written.
- **`xf-addon:create` asks for a version string too.** The answers in Task 12 are one short; `addon.json` was corrected by hand.
- **`ajax="false"` on `<xf:form>` still makes an AJAX form.** Leave the attribute out for a plain form.
- **Configurate's `net.kyori.option` is relocated too**, because Paper ships its own copy.

## Conventions for every task

**Paths**
- `REPO` is this repo: `xenforo-dev/addons/craftlink`.
- `DF` is the test forum folder: `xenforo-dev`.
- Plugin commands run in `REPO/plugin`. Add-on commands run in `REPO/xenforo`.
- The add-on's PHP is in `REPO/xenforo/upload/src/addons/MinecraftCitiesNetwork/craftlink/`, called `ADDON` below.

**Plugin rules (from the playbook)**
- Every reference-typed parameter and return gets `@NotNull` or `@Nullable`.
- No wildcard or static imports. Tests use `Assertions.x(...)`.
- Records for data. Constructor injection. `java.util.logging`.
- Base package: `com.minecraftcitiesnetwork.craftlink`.

**Add-on test scripts**
- They are plain Node scripts in `REPO/xenforo/dev/e2e/`. Run each one as `DF=$DF node <script>`. It exits with 1 when any check fails, and prints `ok` or `FAIL` per check.
- The forum must be running (`$DF/start.sh`).
- The forum folder is **five** levels above `dev/e2e/` (`e2e → dev → xenforo → craftlink → addons → xenforo-dev`). That is one more than the other add-ons, because the add-on sits inside `xenforo/`.

**Commits**
- The workspace rule is to commit only when the user asks. Each "Commit" step therefore means: **run `zsh scripts/scrub-check.sh` (from Task 1 on), ask the user, then commit with git's configured author.**
- Never commit a personal name, an email address or a `/Users/...` path.

---

## Task 1: Repo basics and the API contract

**Files:**
- **Create:**
  - `README.md`
  - `LICENSE`
  - `.gitignore`
  - `.gitattributes`
  - `CLAUDE.md`
  - `contract/check.py`
  - `scripts/scrub-check.sh`
  - `contract/v1/README.md`
  - `contract/v1/*.json` (11 samples)
- **Test:** `contract/check.py`

**Interfaces:** the sample file names below. The plugin's tests read them from the classpath as `/v1/<name>` (Task 4), and the add-on's contract test reads them from disk (Task 17).

- [ ] Write the failing check `contract/check.py`:

```python
#!/usr/bin/env python3
"""Checks contract/v1: every sample parses as JSON, and the README lists exactly the samples that exist."""
import json
import pathlib
import re
import sys

root = pathlib.Path(__file__).resolve().parent / "v1"
readme = root / "README.md"
if not readme.exists():
    sys.exit("contract/v1/README.md is missing")

errors = []
listed = set(re.findall(r"`([a-z0-9.-]+\.json)`", readme.read_text()))
present = {p.name for p in root.glob("*.json")}
errors += [f"README lists {n}, which does not exist" for n in sorted(listed - present)]
errors += [f"{n} is not listed in the README" for n in sorted(present - listed)]
for p in sorted(root.glob("*.json")):
    try:
        json.loads(p.read_text())
    except json.JSONDecodeError as e:
        errors.append(f"{p.name}: {e}")
for e in errors:
    print(e)
sys.exit(1 if errors else 0)
```

- [ ] Run `python3 contract/check.py`. Expect it to FAIL with `contract/v1/README.md is missing`.
- [ ] Write `contract/v1/README.md`. It describes, in plain language, the transport rules and every endpoint. Each endpoint's sample file names go in backticks.
  - **Transport rules:**
    - Every request goes to `<forum-url>/index.php?api/craftlink/<path>`. This form works on every forum, with or without URL rewriting. `/api/craftlink/...` only works where the web server rewrites URLs.
    - Header `XF-Api-Key` carries a guest key with the `craftlink:server` scope.
    - Request bodies are JSON with `Content-Type: application/json` exactly. XenForo ignores the body if a charset is appended.
    - Errors use XenForo's body: `errors[]` with `code`, `message` and `params`.
    - `api_version` is `1`.
  - **Endpoints and samples:**

| Endpoint | Samples |
|---|---|
| `GET handshake` | `handshake.response.json` |
| `POST link-codes` | `link-codes.request.json`, `link-codes.response.json`, `link-codes.already-linked.response.json` (409) |
| `POST jobs/claim` | `jobs-claim.request.json`, `jobs-claim.response.json`, `jobs-claim.empty.response.json` |
| `POST jobs/{id}/complete` | `job-complete.response.json` |
| `POST jobs/{id}/fail` | `job-fail.request.json`, `job-fail.response.json` |
| Any endpoint, key lacks the scope | `error.missing-scope.response.json` (403) |

  - **Job types:** `linked` and `unlinked`, both with payload `forum_user_id` (integer) and `forum_username` (string).
  - **Rules:**
    - The lease is 60 seconds.
    - `limit` is clamped to 1–50 and defaults to 20.
    - Completing or failing a job the key does not hold returns 404 `craftlink_job_not_held`.

- [ ] Write the samples. Message texts are only examples: the contract fixes the keys and JSON types, not the wording.

`handshake.response.json`
```json
{"api_version": 1, "addon_version": "0.1.0", "server_name": "Survival"}
```
`link-codes.request.json`
```json
{"uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5", "name": "Notch"}
```
`link-codes.response.json`
```json
{"url": "https://forum.example.com/index.php?craftlink/link/0123456789abcdef0123456789abcdef/", "expires_at": 1767225600}
```
`link-codes.already-linked.response.json`
```json
{"errors": [{"code": "craftlink_already_linked", "message": "This Minecraft account is already linked to Steve.", "params": {"forum_username": "Steve"}}]}
```
`jobs-claim.request.json`
```json
{"limit": 20}
```
`jobs-claim.response.json`
```json
{"jobs": [
  {"id": 12, "type": "linked", "uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5", "name": "Notch", "payload": {"forum_user_id": 3, "forum_username": "Steve"}},
  {"id": 13, "type": "unlinked", "uuid": "853c80ef-3c37-49fd-aa49-938b674adae6", "name": "jeb_", "payload": {"forum_user_id": 4, "forum_username": "Alex"}}
], "lease_seconds": 60}
```
`jobs-claim.empty.response.json`
```json
{"jobs": [], "lease_seconds": 60}
```
`job-complete.response.json` and `job-fail.response.json`
```json
{"success": true}
```
`job-fail.request.json`
```json
{"reason": "Unknown job type: renamed"}
```
`error.missing-scope.response.json`
```json
{"errors": [{"code": "missing_scope", "message": "The API key provided does not have the scope required for this request (craftlink:server).", "params": {"scope": "craftlink:server"}}]}
```

- [ ] Write the remaining repo files:
  - **`LICENSE`:** the GPL-3.0 text, from `gh api licenses/gpl-3.0 --jq .body > LICENSE`.
  - **`.gitignore`:**
    ```text
    .DS_Store
    plugin/.gradle/
    plugin/**/build/
    plugin/run/
    .idea/
    *.iml
    xenforo/dist/
    xenforo_*.zip
    ```
  - **`.gitattributes`:**
    ```text
    * text=auto eol=lf
    *.bat text eol=crlf
    ```
  - **`README.md`:**
    - one paragraph on what CraftLink does
    - the layout (`plugin/`, `xenforo/`, `contract/`)
    - "Licensed under GPL-3.0"
  - **`CLAUDE.md`:**
    - the layout
    - the five-levels-up rule for `dev/e2e`
    - the commit rule
    - "never copy code, text or images from the add-on this replaces. Run `scripts/scrub-check.sh` before every commit."
- [ ] Write `scripts/scrub-check.sh`. It fails when the old product's name appears outside the import code, which keeps the repo and its history clean for open-sourcing:

```sh
#!/bin/zsh
# Fails if the old product's name appears outside the files that import its data.
# Run before every commit: git history is published with the code.
cd ${0:A:h:h}
allowed='(^docs/superpowers/|Admin/Controller/Import\.php|Job/ImportLinks\.php|Service/LinkImporter\.php|mcn_craftlink_import\.html|dev/e2e/import\.js|dev/phrases\.json|scripts/scrub-check\.sh$)'
hits=$(git ls-files -co --exclude-standard | grep -Ev "$allowed" | xargs grep -n -i -E 'nanocode|minesync|ncms_' 2>/dev/null)
if [[ -n $hits ]]; then echo "FAIL old product named outside the import code:\n$hits"; exit 1; fi
echo "ok   no old product names outside the import code"
```

  - `docs/superpowers/` is allowed because the user chose to publish the design docs, which name the old product only to describe the import.
  - `dev/phrases.json` is allowed only because it holds the import page's phrases. Before each commit, check that its hits are import phrases only (`grep -n -i minesync xenforo/dev/phrases.json`).
- [ ] Run `zsh scripts/scrub-check.sh`. Expect `ok`.
- [ ] Run `python3 contract/check.py`. Expect PASS (exit 0, no output).
- [ ] Commit: "Add repo basics and API contract v1"

---

## Task 2: Plugin scaffold

**Files:**
- **Create, under `plugin/`, from the playbook's multi-module template:**
  - `settings.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`
  - `buildSrc/settings.gradle.kts`, `buildSrc/build.gradle.kts`
  - `buildSrc/src/main/kotlin/craftlink-conventions.gradle.kts`, `buildSrc/src/main/kotlin/craftlink-shared-relocation.gradle.kts`
  - `config/checkstyle/checkstyle.xml`, `.editorconfig`
  - `api/build.gradle.kts`, `core/build.gradle.kts`, `platform/paper-plugin/build.gradle.kts`
  - `platform/paper-plugin/src/main/resources/paper-plugin.yml`
  - `platform/paper-plugin/src/main/java/com/minecraftcitiesnetwork/craftlink/paper/CraftLinkPlugin.java`
- **Test:** `platform/paper-plugin/src/test/java/com/minecraftcitiesnetwork/craftlink/paper/PluginDescriptorTest.java`

**Interfaces:**
- Gradle projects `:api`, `:core` and `:platform:paper-plugin`.
- Main class `com.minecraftcitiesnetwork.craftlink.paper.CraftLinkPlugin`.

- [ ] Write the files from the playbook's `references/multi-module.md` and `references/single-project.md`, with these substitutions:
  - `<group>` = `com.minecraftcitiesnetwork`, `<plugin>` = `craftlink`, `<Plugin>` = `CraftLink`
  - `rootProject.name = "craftlink-parent"`
  - `archivesName = "craftlink-paper"`
  - copy `checkstyle.xml` and `editorconfig.txt` unchanged from the playbook's references.
- [ ] Set `gradle.properties` to `version=0.1.0-SNAPSHOT`.
- [ ] Set `gradle/libs.versions.toml`. The versions are taken from GriefPreventionUI, which builds today against Paper 26.3:

```toml
[versions]
java = "25"
minecraft = "26.3"
paper-api = "26.3.build.244-stable"
annotations = "24.1.0"
configurate = "4.2.0"
plugin-infrastructure = "1.0.0-SNAPSHOT"
gson = "GSON_VERSION"
junit = "5.14.3"
checkstyle = "14.4.0"
shadow = "9.4.1"
run-paper = "3.1.0"

[libraries]
shadow-gradle-plugin = { module = "com.gradleup.shadow:shadow-gradle-plugin", version.ref = "shadow" }
paper-api = { module = "io.papermc.paper:paper-api", version.ref = "paper-api" }
annotations = { module = "org.jetbrains:annotations", version.ref = "annotations" }
configurate-yaml = { module = "org.spongepowered:configurate-yaml", version.ref = "configurate" }
plugin-infrastructure = { module = "com.minecraftcitiesnetwork:plugin-infrastructure", version.ref = "plugin-infrastructure" }
gson = { module = "com.google.code.gson:gson", version.ref = "gson" }
junit-bom = { module = "org.junit:junit-bom", version.ref = "junit" }
junit-jupiter = { module = "org.junit.jupiter:junit-jupiter" }
junit-platform-launcher = { module = "org.junit.platform:junit-platform-launcher" }

[plugins]
run-paper = { id = "xyz.jpenilla.run-paper", version.ref = "run-paper" }
```

- [ ] Fill in the Gson version: `GSON_VERSION` is the version Paper ships. Find it with `./gradlew :platform:paper-plugin:dependencyInsight --dependency gson --configuration compileClasspath` once the build resolves. Until then, temporarily leave the `gson` lines out of the catalog.
- [ ] Add two Maven repositories to the conventions plugin, after `papermc-repo`, the same as GriefPreventionUI:
  - `https://maven.minecraftcitiesnetwork.com/snapshots` with `mavenContent { snapshotsOnly() }`
  - `https://maven.minecraftcitiesnetwork.com/releases` with `mavenContent { releasesOnly() }`
- [ ] Set the relocation list in `craftlink-shared-relocation` to `org.spongepowered`, `io.leangen.geantyref`, `org.yaml` and `com.minecraftcitiesnetwork.pluginInfrastructure`.
- [ ] Set the module dependencies:
  - **`api`:** `compileOnlyApi(libs.paper.api)` and `testImplementation(libs.paper.api)`. The events are Bukkit events, as the spec says.
  - **`core`:** no project dependencies, plus `compileOnly(libs.gson)` and `testImplementation(libs.gson)`. It also needs `sourceSets { test { resources.srcDir(rootProject.file("../contract")) } }`, so the contract samples are on the test classpath as `/v1/...`.
    - This departs from the playbook template, where core depends on `api`. Here `api` holds Bukkit events and needs Paper, and core must not. The paper module depends on both instead. Tell the user about this departure.
  - **`platform/paper-plugin`:** the template's dependencies, plus `implementation(libs.plugin.infrastructure)` and `testImplementation(libs.paper.api)` in place of `testRuntimeOnly`, because the paper tests compile against Adventure types.
- [ ] Generate the wrapper: `gradle wrapper --gradle-version 9.8.2`.
- [ ] Write the failing test `PluginDescriptorTest`. Use the template's test with `<Plugin>Plugin` = `CraftLinkPlugin`, in package `com.minecraftcitiesnetwork.craftlink.paper`.
- [ ] Run `./gradlew :platform:paper-plugin:test --tests "*PluginDescriptorTest"`. Expect it to FAIL: `CraftLinkPlugin` and `paper-plugin.yml` don't exist yet.
- [ ] Write `CraftLinkPlugin`, an empty `onEnable` and `onDisable` per the template, and `paper-plugin.yml`. `api-version: "26.3"` matches GriefPreventionUI, which runs on Paper 26.3. LuckPerms isn't declared yet: piece 2 is the first to use it, and declares it there.

```yaml
name: CraftLink
version: "${version}"
main: com.minecraftcitiesnetwork.craftlink.paper.CraftLinkPlugin
api-version: "26.3"
description: Links Minecraft accounts to XenForo forum accounts.
website: https://github.com/MCCitiesNetwork/craftlink

permissions: {}
```

- [ ] Run the same test command. Expect PASS with 1 test (check the count in `platform/paper-plugin/build/test-results/test/*.xml`).
- [ ] Run `./gradlew build`. Expect `BUILD SUCCESSFUL` with `checkstyleMain` and `test` executed.
- [ ] Commit: "Scaffold the CraftLink plugin"

---

## Task 3: Backoff

**Files:**
- **Create:** `core/src/main/java/com/minecraftcitiesnetwork/craftlink/poll/Backoff.java`
- **Test:** `core/src/test/java/com/minecraftcitiesnetwork/craftlink/poll/BackoffTest.java`

**Interfaces:**
```java
public Backoff(@NotNull LongSupplier baseSeconds)
public long delaySeconds()
public boolean recordFailure()   // true when this failure starts an outage
public boolean recordSuccess()   // true when this success ends an outage
public boolean backingOff()
public static final long MAX_SECONDS = 300
```

- [ ] Write the failing test:

```java
package com.minecraftcitiesnetwork.craftlink.poll;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class BackoffTest {

    @Test
    void withoutFailuresTheDelayIsTheBaseInterval() {
        Assertions.assertEquals(10, new Backoff(() -> 10).delaySeconds());
    }

    @Test
    void eachFailureDoublesTheDelayUpToFiveMinutes() {
        Backoff backoff = new Backoff(() -> 10);
        long[] expected = {20, 40, 80, 160, 300, 300};
        for (long delay : expected) {
            backoff.recordFailure();
            Assertions.assertEquals(delay, backoff.delaySeconds());
        }
    }

    @Test
    void onlyTheFirstFailureStartsAnOutage() {
        Backoff backoff = new Backoff(() -> 10);
        Assertions.assertTrue(backoff.recordFailure());
        Assertions.assertFalse(backoff.recordFailure());
        Assertions.assertTrue(backoff.backingOff());
    }

    @Test
    void aSuccessAfterFailuresEndsTheOutageAndResetsTheDelay() {
        Backoff backoff = new Backoff(() -> 10);
        backoff.recordFailure();
        Assertions.assertTrue(backoff.recordSuccess());
        Assertions.assertEquals(10, backoff.delaySeconds());
        Assertions.assertFalse(backoff.backingOff());
    }

    @Test
    void aSuccessWithoutAnOutageEndsNothing() {
        Assertions.assertFalse(new Backoff(() -> 10).recordSuccess());
    }

    @Test
    void aChangedBaseIntervalIsUsedAtOnce() {
        AtomicLong base = new AtomicLong(10);
        Backoff backoff = new Backoff(base::get);
        base.set(30);
        Assertions.assertEquals(30, backoff.delaySeconds());
    }
}
```

- [ ] Run `./gradlew :core:test --tests "*BackoffTest"`. Expect it to FAIL: `Backoff` does not exist.
- [ ] Implement `Backoff`:
  - It has a `long current` field, where 0 means not backing off.
  - `current` is `volatile`: the poll thread writes it, and `/craftlink status` reads it on the main thread.
  - `delaySeconds()` returns `current == 0 ? base : current`.
  - `recordFailure()` sets `current = Math.min(MAX_SECONDS, (current == 0 ? base : current) * 2)` and returns whether `current` was 0 before.
  - `recordSuccess()` sets `current` to 0 and returns whether it was non-zero before.
  - Javadoc on the class says only the poll thread changes it.
- [ ] Run the same command. Expect PASS with 6 tests.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Add poll backoff"

---

## Task 4: Contract records and JSON parsing

**Files:**
- **Create, in `core/src/main/java/com/minecraftcitiesnetwork/craftlink/forum/`:**
  - `Handshake.java`, `LinkCode.java`, `Job.java`, `ClaimedJobs.java`, `ForumError.java`
  - `ForumException.java`, `ForumJson.java`
- **Test:**
  - `core/src/test/java/com/minecraftcitiesnetwork/craftlink/forum/ForumJsonTest.java`
  - `core/src/test/java/com/minecraftcitiesnetwork/craftlink/ContractSamples.java`

**Interfaces:**
```java
public record Handshake(int apiVersion, @NotNull String addonVersion, @NotNull String serverName)
public record LinkCode(@NotNull String url, long expiresAt)
public record Job(long id, @NotNull String type, @NotNull UUID player, @NotNull String playerName, @NotNull JsonObject payload)
public record ClaimedJobs(@NotNull List<Job> jobs, int leaseSeconds)
public record ForumError(@NotNull String code, @NotNull String message, @NotNull Map<String, String> params)
public final class ForumException extends RuntimeException {
    public enum Kind { UNREACHABLE, KEY_REJECTED, SERVER_ERROR, BAD_RESPONSE }
    public ForumException(@NotNull Kind kind, @NotNull String message)
    public ForumException(@NotNull Kind kind, @NotNull String message, @NotNull Throwable cause)
    public @NotNull Kind kind()
}
public final class ForumJson {
    public static @NotNull Handshake handshake(@NotNull String body)
    public static @NotNull LinkCode linkCode(@NotNull String body)
    public static @NotNull ClaimedJobs claimedJobs(@NotNull String body)
    public static @NotNull Optional<ForumError> error(@NotNull String body)
}
```

- [ ] Write the test helper and the failing test:

```java
package com.minecraftcitiesnetwork.craftlink;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;

/** The API contract samples in contract/v1, read from the test classpath. */
public final class ContractSamples {

    private ContractSamples() {
    }

    public static @NotNull String read(@NotNull String name) {
        try (InputStream stream = ContractSamples.class.getResourceAsStream("/v1/" + name)) {
            Assertions.assertNotNull(stream, name + " is not in contract/v1");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
```

```java
package com.minecraftcitiesnetwork.craftlink.forum;

import com.minecraftcitiesnetwork.craftlink.ContractSamples;
import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class ForumJsonTest {

    @Test
    void theHandshakeSampleParses() {
        Assertions.assertEquals(new Handshake(1, "0.1.0", "Survival"),
                ForumJson.handshake(ContractSamples.read("handshake.response.json")));
    }

    @Test
    void theLinkCodeSampleParses() {
        Assertions.assertEquals(
                new LinkCode("https://forum.example.com/index.php?craftlink/link/0123456789abcdef0123456789abcdef/", 1767225600L),
                ForumJson.linkCode(ContractSamples.read("link-codes.response.json")));
    }

    @Test
    void theClaimSampleParsesBothJobs() {
        ClaimedJobs claimed = ForumJson.claimedJobs(ContractSamples.read("jobs-claim.response.json"));

        Assertions.assertEquals(60, claimed.leaseSeconds());
        Assertions.assertEquals(2, claimed.jobs().size());
        Job first = claimed.jobs().get(0);
        Assertions.assertEquals(12L, first.id());
        Assertions.assertEquals("linked", first.type());
        Assertions.assertEquals(UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5"), first.player());
        Assertions.assertEquals("Notch", first.playerName());
        Assertions.assertEquals("Steve", first.payload().get("forum_username").getAsString());
        Assertions.assertEquals(3, first.payload().get("forum_user_id").getAsInt());
    }

    @Test
    void anEmptyClaimParses() {
        Assertions.assertTrue(ForumJson.claimedJobs(ContractSamples.read("jobs-claim.empty.response.json"))
                .jobs().isEmpty());
    }

    @Test
    void theAlreadyLinkedErrorCarriesTheForumUsername() {
        ForumError error = ForumJson.error(ContractSamples.read("link-codes.already-linked.response.json")).orElseThrow();

        Assertions.assertEquals("craftlink_already_linked", error.code());
        Assertions.assertEquals("Steve", error.params().get("forum_username"));
    }

    @Test
    void anErrorWithEmptyParamsHasNoParams() {
        // XenForo encodes empty params as [] rather than {}.
        ForumError error = ForumJson.error("{\"errors\":[{\"code\":\"x\",\"message\":\"y\",\"params\":[]}]}").orElseThrow();

        Assertions.assertTrue(error.params().isEmpty());
    }

    @Test
    void aBodyWithoutErrorsIsNotAnError() {
        Assertions.assertTrue(ForumJson.error("{\"success\":true}").isEmpty());
    }

    @Test
    void aBodyMissingAFieldIsABadResponse() {
        ForumException ex = Assertions.assertThrows(ForumException.class,
                () -> ForumJson.handshake("{\"api_version\":1}"));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, ex.kind());
    }

    @Test
    void aJobWithAnInvalidUuidIsABadResponse() {
        String body = "{\"jobs\":[{\"id\":1,\"type\":\"linked\",\"uuid\":\"nope\",\"name\":\"x\",\"payload\":{}}],"
                + "\"lease_seconds\":60}";

        ForumException ex = Assertions.assertThrows(ForumException.class, () -> ForumJson.claimedJobs(body));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, ex.kind());
    }

    @Test
    void aBodyThatIsNotJsonIsABadResponse() {
        ForumException ex = Assertions.assertThrows(ForumException.class, () -> ForumJson.handshake("<html>"));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, ex.kind());
    }
}
```

- [ ] Run `./gradlew :core:test --tests "*ForumJsonTest"`. Expect it to FAIL: the types don't exist.
- [ ] Implement the records and `ForumException` as declared.
- [ ] Implement `ForumJson`:
  - **Parsing:** use `JsonParser.parseString`, and read each field by name through private helpers `object`, `string`, `integer` and `longValue`.
  - **Errors:** each helper throws `ForumException(BAD_RESPONSE, "missing or invalid field <name>")`. Catch `JsonParseException`, `IllegalStateException` and `IllegalArgumentException` (from `UUID.fromString`) and rethrow them as `BAD_RESPONSE`.
  - **Payload:** a payload that is absent or a JSON array becomes an empty `JsonObject`.
  - **`error()`:** returns empty unless the body has a non-empty `errors` array. It reads `params` only when it is an object, converting each value with `getAsString()`.
- [ ] Run the same command. Expect PASS with 10 tests.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Parse the API contract"

---

## Task 5: HTTP forum client

**Files:**
- **Create, in `core/src/main/java/com/minecraftcitiesnetwork/craftlink/forum/`:**
  - `ForumApi.java`, `HttpForumApi.java`, `ForumConnection.java`, `LinkCodeOutcome.java`
- **Test:**
  - `core/src/test/java/com/minecraftcitiesnetwork/craftlink/forum/HttpForumApiTest.java`
  - `core/src/test/java/com/minecraftcitiesnetwork/craftlink/forum/FakeForumServer.java`

**Interfaces:**
```java
public record ForumConnection(@NotNull String baseUrl, @NotNull String apiKey)
public sealed interface LinkCodeOutcome {
    record Issued(@NotNull LinkCode code) implements LinkCodeOutcome {}
    record AlreadyLinked(@NotNull String forumUsername) implements LinkCodeOutcome {}
}
public interface ForumApi {
    @NotNull CompletableFuture<Handshake> handshake();
    @NotNull CompletableFuture<LinkCodeOutcome> requestLinkCode(@NotNull UUID player, @NotNull String name);
    @NotNull CompletableFuture<ClaimedJobs> claimJobs(int limit);
    @NotNull CompletableFuture<Void> complete(long jobId);
    @NotNull CompletableFuture<Void> fail(long jobId, @NotNull String reason);
}
public HttpForumApi(@NotNull HttpClient http, @NotNull Supplier<ForumConnection> connection)
```

- [ ] Write the fake server:

```java
package com.minecraftcitiesnetwork.craftlink.forum;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A local HTTP server that records each request and answers with one scripted response. */
final class FakeForumServer implements AutoCloseable {

    /** {@code route} is the raw query string, such as {@code api/craftlink/handshake}. */
    record Request(@NotNull String method, @NotNull String path, @NotNull String route, @Nullable String apiKey,
                   @Nullable String contentType, @NotNull String body) {
    }

    final List<Request> requests = new ArrayList<>();
    private final HttpServer server;
    private int status = 200;
    private String responseBody = "{}";

    FakeForumServer() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            synchronized (this.requests) {
                String query = exchange.getRequestURI().getRawQuery();
                this.requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        query == null ? "" : query, exchange.getRequestHeaders().getFirst("XF-Api-Key"),
                        exchange.getRequestHeaders().getFirst("Content-Type"), body));
            }
            byte[] bytes = this.responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().putAll(Map.of("Content-Type", List.of("application/json")));
            exchange.sendResponseHeaders(this.status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        this.server.start();
    }

    void respond(int status, @NotNull String body) {
        this.status = status;
        this.responseBody = body;
    }

    @NotNull String baseUrl() {
        return "http://127.0.0.1:" + this.server.getAddress().getPort();
    }

    @NotNull Request onlyRequest() {
        synchronized (this.requests) {
            if (this.requests.size() != 1) {
                throw new AssertionError("expected one request, got " + this.requests);
            }
            return this.requests.get(0);
        }
    }

    @Override
    public void close() {
        this.server.stop(0);
    }
}
```

- [ ] Write the failing test:

```java
package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonParser;
import com.minecraftcitiesnetwork.craftlink.ContractSamples;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpForumApiTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    private FakeForumServer server;
    private HttpForumApi api;

    @BeforeEach
    void start() throws IOException {
        this.server = new FakeForumServer();
        this.api = apiFor(this.server.baseUrl());
    }

    @AfterEach
    void stop() {
        this.server.close();
    }

    @Test
    void theHandshakeSendsTheKeyAndReadsTheReply() throws Exception {
        this.server.respond(200, ContractSamples.read("handshake.response.json"));

        Handshake handshake = this.api.handshake().get(5, TimeUnit.SECONDS);

        Assertions.assertEquals("Survival", handshake.serverName());
        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("GET", request.method());
        Assertions.assertEquals("/index.php", request.path());
        Assertions.assertEquals("api/craftlink/handshake", request.route());
        Assertions.assertEquals("test-key", request.apiKey());
    }

    @Test
    void aLinkCodeRequestSendsTheContractBodyWithAnExactContentType() throws Exception {
        this.server.respond(200, ContractSamples.read("link-codes.response.json"));

        LinkCodeOutcome outcome = this.api.requestLinkCode(NOTCH, "Notch").get(5, TimeUnit.SECONDS);

        Assertions.assertInstanceOf(LinkCodeOutcome.Issued.class, outcome);
        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("POST", request.method());
        Assertions.assertEquals("api/craftlink/link-codes", request.route());
        // XenForo only parses a JSON body when the header is exactly this, with no charset.
        Assertions.assertEquals("application/json", request.contentType());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("link-codes.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void anAlreadyLinkedConflictNamesTheForumUser() throws Exception {
        this.server.respond(409, ContractSamples.read("link-codes.already-linked.response.json"));

        LinkCodeOutcome outcome = this.api.requestLinkCode(NOTCH, "Notch").get(5, TimeUnit.SECONDS);

        Assertions.assertEquals(new LinkCodeOutcome.AlreadyLinked("Steve"), outcome);
    }

    @Test
    void aMissingScopeIsARejectedKey() {
        this.server.respond(403, ContractSamples.read("error.missing-scope.response.json"));

        Assertions.assertEquals(ForumException.Kind.KEY_REJECTED, failureKind(this.api.handshake()));
    }

    @Test
    void anUnauthorisedReplyIsARejectedKey() {
        this.server.respond(401, "{\"errors\":[{\"code\":\"api_key_not_found\",\"message\":\"x\",\"params\":[]}]}");

        Assertions.assertEquals(ForumException.Kind.KEY_REJECTED, failureKind(this.api.handshake()));
    }

    @Test
    void aServerErrorIsAServerError() {
        this.server.respond(500, "oops");

        Assertions.assertEquals(ForumException.Kind.SERVER_ERROR, failureKind(this.api.handshake()));
    }

    @Test
    void anUnexpectedClientErrorIsABadResponse() {
        this.server.respond(400, "{\"errors\":[{\"code\":\"craftlink_invalid_uuid\",\"message\":\"x\",\"params\":[]}]}");

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE,
                failureKind(this.api.requestLinkCode(NOTCH, "Notch")));
    }

    @Test
    void aForumThatIsNotListeningIsUnreachable() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        HttpForumApi unreachable = apiFor("http://127.0.0.1:" + closedPort);

        Assertions.assertEquals(ForumException.Kind.UNREACHABLE, failureKind(unreachable.handshake()));
    }

    @Test
    void claimingSendsTheLimitAndReadsTheJobs() throws Exception {
        this.server.respond(200, ContractSamples.read("jobs-claim.response.json"));

        ClaimedJobs claimed = this.api.claimJobs(20).get(5, TimeUnit.SECONDS);

        Assertions.assertEquals(2, claimed.jobs().size());
        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/jobs/claim", request.route());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("jobs-claim.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void completingPostsToTheJobsPath() throws Exception {
        this.server.respond(200, ContractSamples.read("job-complete.response.json"));

        this.api.complete(12).get(5, TimeUnit.SECONDS);

        Assertions.assertEquals("api/craftlink/jobs/12/complete", this.server.onlyRequest().route());
    }

    @Test
    void aJobAnotherServerNowHoldsIsNotAnError() throws Exception {
        this.server.respond(404, "{\"errors\":[{\"code\":\"craftlink_job_not_held\",\"message\":\"x\",\"params\":[]}]}");

        // Its lease ran out and another server claimed it; that server will finish it.
        Assertions.assertDoesNotThrow(() -> this.api.complete(12).get(5, TimeUnit.SECONDS));
        Assertions.assertDoesNotThrow(() -> this.api.fail(12, "x").get(5, TimeUnit.SECONDS));
    }

    @Test
    void failingSendsTheReason() throws Exception {
        this.server.respond(200, ContractSamples.read("job-fail.response.json"));

        this.api.fail(12, "Unknown job type: renamed").get(5, TimeUnit.SECONDS);

        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/jobs/12/fail", request.route());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("job-fail.request.json")),
                JsonParser.parseString(request.body()));
    }

    private static @NotNull HttpForumApi apiFor(@NotNull String baseUrl) {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        return new HttpForumApi(http, () -> new ForumConnection(baseUrl, "test-key"));
    }

    private static ForumException.@NotNull Kind failureKind(@NotNull CompletableFuture<?> future) {
        ExecutionException ex = Assertions.assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        ForumException cause = Assertions.assertInstanceOf(ForumException.class, ex.getCause());
        return cause.kind();
    }
}
```

- [ ] Run `./gradlew :core:test --tests "*HttpForumApiTest"`. Expect it to FAIL: the types don't exist.
- [ ] Implement `HttpForumApi`:
  - **Request URL:** `URI.create(connection.baseUrl() + "/index.php?api/craftlink/" + path)`. Don't use `/api/...`: it needs URL rewriting on the forum's web server.
  - **Timeout:** 10 seconds.
  - **Headers:** `XF-Api-Key`. When a body is sent, add `Content-Type: application/json` exactly, with the body from `JsonObject.toString()`.
  - **Sending:** `http.sendAsync(request, BodyHandlers.ofString())`.
  - **`handle` step:** map the outcome as below, then parse the body with `ForumJson`.

| Outcome | Result |
|---|---|
| A transport exception | `ForumException(UNREACHABLE, "Can't reach " + baseUrl + ": " + cause)` |
| 401 or 403 | `KEY_REJECTED`, with the error message if one is present |
| 409 with code `craftlink_already_linked` (in `requestLinkCode` only) | `AlreadyLinked(params.forum_username)` |
| 5xx | `SERVER_ERROR` |
| 404 with code `craftlink_job_not_held` (in `complete` and `fail` only) | Success: another server now holds the job and will finish it |
| Any other non-2xx | `BAD_RESPONSE`, with the error code |

  - **Construction:** the plugin builds the `HttpClient` with `version(HTTP_1_1)`, `connectTimeout(10s)` and its executor. HTTP/1.1 avoids an h2c upgrade attempt that some PHP servers reject.
- [ ] Run the same command. Expect PASS with 12 tests.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Add the HTTP forum client"

---

## Task 6: Job dispatcher

**Files:**
- **Create, in `core/src/main/java/com/minecraftcitiesnetwork/craftlink/job/`:** `JobHandler.java`, `JobDispatcher.java`
- **Test:**
  - `core/src/test/java/com/minecraftcitiesnetwork/craftlink/job/JobDispatcherTest.java`
  - `core/src/test/java/com/minecraftcitiesnetwork/craftlink/FakeForumApi.java`

**Interfaces:**
```java
public interface JobHandler { @NotNull CompletableFuture<Void> handle(@NotNull Job job); }
public JobDispatcher(@NotNull ForumApi forum, @NotNull Map<String, JobHandler> handlers)
public @NotNull CompletableFuture<Void> dispatch(@NotNull Job job)
```

- [ ] Write the fake. Tasks 7 and 8 reuse it:

```java
package com.minecraftcitiesnetwork.craftlink;

import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
import com.minecraftcitiesnetwork.craftlink.forum.ForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/** A scripted ForumApi that records what was sent to it. */
public final class FakeForumApi implements ForumApi {

    public Supplier<CompletableFuture<Handshake>> handshake =
            () -> CompletableFuture.completedFuture(new Handshake(1, "0.1.0", "Survival"));
    public Supplier<CompletableFuture<ClaimedJobs>> claim =
            () -> CompletableFuture.completedFuture(new ClaimedJobs(List.of(), 60));
    public Supplier<CompletableFuture<LinkCodeOutcome>> linkCode = () -> failing(ForumException.Kind.SERVER_ERROR);
    public Supplier<CompletableFuture<Void>> completeReply = () -> CompletableFuture.completedFuture(null);
    public final List<Long> completed = new ArrayList<>();
    public final Map<Long, String> failed = new LinkedHashMap<>();
    public int handshakeCalls;
    public int claimCalls;
    public int linkCodeCalls;

    public static <T> @NotNull CompletableFuture<T> failing(ForumException.@NotNull Kind kind) {
        return CompletableFuture.failedFuture(new ForumException(kind, kind.name()));
    }

    @Override
    public @NotNull CompletableFuture<Handshake> handshake() {
        this.handshakeCalls++;
        return this.handshake.get();
    }

    @Override
    public @NotNull CompletableFuture<LinkCodeOutcome> requestLinkCode(@NotNull UUID player, @NotNull String name) {
        this.linkCodeCalls++;
        return this.linkCode.get();
    }

    @Override
    public @NotNull CompletableFuture<ClaimedJobs> claimJobs(int limit) {
        this.claimCalls++;
        return this.claim.get();
    }

    @Override
    public @NotNull CompletableFuture<Void> complete(long jobId) {
        this.completed.add(jobId);
        return this.completeReply.get();
    }

    @Override
    public @NotNull CompletableFuture<Void> fail(long jobId, @NotNull String reason) {
        this.failed.put(jobId, reason);
        return CompletableFuture.completedFuture(null);
    }
}
```

- [ ] Write the failing test:

```java
package com.minecraftcitiesnetwork.craftlink.job;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class JobDispatcherTest {

    private final FakeForumApi forum = new FakeForumApi();

    @Test
    void aHandledJobIsCompleted() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum,
                Map.of("linked", job -> CompletableFuture.completedFuture(null)));

        dispatcher.dispatch(job(12, "linked")).join();

        Assertions.assertEquals(List.of(12L), this.forum.completed);
        Assertions.assertTrue(this.forum.failed.isEmpty());
    }

    @Test
    void aHandlerFailureIsReportedWithItsMessage() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum,
                Map.of("linked", job -> CompletableFuture.failedFuture(new IllegalStateException("no forum user"))));

        dispatcher.dispatch(job(12, "linked")).join();

        Assertions.assertEquals(Map.of(12L, "no forum user"), this.forum.failed);
        Assertions.assertTrue(this.forum.completed.isEmpty());
    }

    @Test
    void aHandlerThatThrowsIsReportedToo() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of("linked", job -> {
            throw new IllegalArgumentException("bad payload");
        }));

        dispatcher.dispatch(job(12, "linked")).join();

        Assertions.assertEquals(Map.of(12L, "bad payload"), this.forum.failed);
    }

    @Test
    void aFailureWithoutAMessageIsReportedByItsType() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum,
                Map.of("linked", job -> CompletableFuture.failedFuture(new NullPointerException())));

        dispatcher.dispatch(job(12, "linked")).join();

        Assertions.assertEquals(Map.of(12L, "NullPointerException"), this.forum.failed);
    }

    @Test
    void anUnknownTypeIsFailedWithoutAHandler() {
        JobDispatcher dispatcher = new JobDispatcher(this.forum, Map.of());

        dispatcher.dispatch(job(13, "renamed")).join();

        Assertions.assertEquals(Map.of(13L, "Unknown job type: renamed"), this.forum.failed);
    }

    private static @NotNull Job job(long id, @NotNull String type) {
        return new Job(id, type, UUID.randomUUID(), "Notch", new JsonObject());
    }
}
```

- [ ] Run `./gradlew :core:test --tests "*JobDispatcherTest"`. Expect it to FAIL: the types don't exist.
- [ ] Implement `JobDispatcher.dispatch`:
  1. Look up the handler. If there is none, return `forum.fail(id, "Unknown job type: " + type)`.
  2. Otherwise call the handler inside a `try`, so a synchronous throw becomes a failed future.
  3. Then `handle((v, ex) -> ex == null ? forum.complete(id) : forum.fail(id, reasonOf(ex)))` followed by `.thenCompose(f -> f)`.
  - `reasonOf` unwraps a `CompletionException` and uses the message, or the simple class name when the message is null.
  - Forum errors from `complete` or `fail` propagate to the caller, so the poller sees an outage.
- [ ] Run the same command. Expect PASS with 5 tests.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Add the job dispatcher"

---

## Task 7: Poller and connection state

**Files:**
- **Create, in `core/src/main/java/com/minecraftcitiesnetwork/craftlink/poll/`:**
  - `Poller.java`, `ConnectionStatus.java`, `HandshakeResult.java`
- **Create:** `core/src/main/java/com/minecraftcitiesnetwork/craftlink/forum/ForumFailures.java`
- **Test:**
  - `core/src/test/java/com/minecraftcitiesnetwork/craftlink/poll/PollerTest.java`
  - `core/src/test/java/com/minecraftcitiesnetwork/craftlink/RecordingLog.java`

**Interfaces:**
```java
public record ConnectionStatus(@NotNull State state, @Nullable String serverName, @Nullable Instant lastSuccess,
                               long nextDelaySeconds, boolean backingOff) {
    public enum State { NOT_CONNECTED, CONNECTED, KEY_REJECTED, VERSION_MISMATCH }
}
public sealed interface HandshakeResult {
    record Connected(@NotNull String serverName) implements HandshakeResult {}
    record KeyRejected() implements HandshakeResult {}
    record VersionMismatch(int forumVersion) implements HandshakeResult {}
    record Unreachable(@NotNull ForumException cause) implements HandshakeResult {}
}
public Poller(@NotNull ForumApi forum, @NotNull JobDispatcher dispatcher, @NotNull Backoff backoff,
              @NotNull Clock clock, @NotNull Logger logger)
public static final int API_VERSION = 1
public static final int CLAIM_LIMIT = 20
public @NotNull CompletableFuture<HandshakeResult> handshake()
public @NotNull CompletableFuture<Long> pollOnce()   // the delay in seconds before the next poll
public @NotNull ConnectionStatus status()
public final class ForumFailures {   // in forum; Task 8 uses it too
    public static @NotNull ForumException unwrap(@NotNull Throwable failure)
}
```

- [ ] Write the log helper:

```java
package com.minecraftcitiesnetwork.craftlink;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;

/** A logger whose records a test can count. */
public final class RecordingLog extends Handler {

    public final List<LogRecord> records = new ArrayList<>();
    public final Logger logger;

    public RecordingLog() {
        this.logger = Logger.getAnonymousLogger();
        this.logger.setUseParentHandlers(false);
        this.logger.addHandler(this);
    }

    public long count(@NotNull Level level) {
        return this.records.stream().filter(r -> r.getLevel().equals(level)).count();
    }

    public @NotNull String last() {
        return this.records.get(this.records.size() - 1).getMessage();
    }

    @Override
    public void publish(@NotNull LogRecord record) {
        this.records.add(record);
    }

    @Override
    public void flush() {
    }

    @Override
    public void close() {
    }
}
```

- [ ] Write the failing test:

```java
package com.minecraftcitiesnetwork.craftlink.poll;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.RecordingLog;
import com.minecraftcitiesnetwork.craftlink.forum.ClaimedJobs;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.Handshake;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.job.JobDispatcher;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PollerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private final FakeForumApi forum = new FakeForumApi();
    private final RecordingLog log = new RecordingLog();
    private final List<Long> handled = new ArrayList<>();
    private final Poller poller = new Poller(this.forum,
            new JobDispatcher(this.forum, Map.of("linked", job -> {
                this.handled.add(job.id());
                return CompletableFuture.completedFuture(null);
            })),
            new Backoff(() -> 10), Clock.fixed(NOW, ZoneOffset.UTC), this.log.logger);

    @Test
    void aSuccessfulHandshakeConnects() {
        Assertions.assertEquals(new HandshakeResult.Connected("Survival"), this.poller.handshake().join());
        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.status().state());
        Assertions.assertEquals("Survival", this.poller.status().serverName());
    }

    @Test
    void aRejectedKeyStopsPollingUntilTheNextHandshake() {
        this.forum.handshake = () -> FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);

        Assertions.assertEquals(new HandshakeResult.KeyRejected(), this.poller.handshake().join());
        this.poller.pollOnce().join();
        this.poller.pollOnce().join();

        Assertions.assertEquals(ConnectionStatus.State.KEY_REJECTED, this.poller.status().state());
        Assertions.assertEquals(1, this.forum.handshakeCalls);
        Assertions.assertEquals(0, this.forum.claimCalls);
        Assertions.assertEquals(1, this.log.count(Level.SEVERE));
    }

    @Test
    void aDifferentApiVersionIsRefusedAndNamesBothVersions() {
        this.forum.handshake = () -> CompletableFuture.completedFuture(new Handshake(2, "2.0.0", "Survival"));

        Assertions.assertEquals(new HandshakeResult.VersionMismatch(2), this.poller.handshake().join());
        Assertions.assertEquals(ConnectionStatus.State.VERSION_MISMATCH, this.poller.status().state());
        Assertions.assertTrue(this.log.last().contains("1") && this.log.last().contains("2"), this.log.last());
    }

    @Test
    void anUnreachableForumAtStartIsRetriedOnTheNextPoll() {
        this.forum.handshake = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);
        this.poller.handshake().join();

        this.forum.handshake = () -> CompletableFuture.completedFuture(new Handshake(1, "0.1.0", "Survival"));
        this.poller.pollOnce().join();

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.status().state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    @Test
    void claimedJobsAreDispatchedAndTheNextPollWaitsTheBaseInterval() {
        this.poller.handshake().join();
        this.forum.claim = () -> CompletableFuture.completedFuture(new ClaimedJobs(List.of(
                new Job(1, "linked", UUID.randomUUID(), "a", new JsonObject()),
                new Job(2, "linked", UUID.randomUUID(), "b", new JsonObject())), 60));

        long delay = this.poller.pollOnce().join();

        Assertions.assertEquals(List.of(1L, 2L), this.handled);
        Assertions.assertEquals(List.of(1L, 2L), this.forum.completed);
        Assertions.assertEquals(10, delay);
        Assertions.assertEquals(NOW, this.poller.status().lastSuccess());
    }

    @Test
    void anOutageBacksOffAndWarnsOnce() {
        this.poller.handshake().join();
        this.forum.claim = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        List<Long> delays = List.of(this.poller.pollOnce().join(), this.poller.pollOnce().join(),
                this.poller.pollOnce().join());

        Assertions.assertEquals(List.of(20L, 40L, 80L), delays);
        Assertions.assertEquals(1, this.log.count(Level.WARNING));
        Assertions.assertTrue(this.poller.status().backingOff());
    }

    @Test
    void recoveringFromAnOutageLogsOnceAndResetsTheDelay() {
        this.poller.handshake().join();
        this.forum.claim = () -> FakeForumApi.failing(ForumException.Kind.SERVER_ERROR);
        this.poller.pollOnce().join();
        this.forum.claim = () -> CompletableFuture.completedFuture(new ClaimedJobs(List.of(), 60));

        long delay = this.poller.pollOnce().join();

        Assertions.assertEquals(10, delay);
        Assertions.assertEquals(1, this.log.count(Level.INFO));
        Assertions.assertFalse(this.poller.status().backingOff());
    }

    @Test
    void aKeyRevokedWhilePollingStopsPolling() {
        this.poller.handshake().join();
        this.forum.claim = () -> FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);

        this.poller.pollOnce().join();
        this.poller.pollOnce().join();

        Assertions.assertEquals(ConnectionStatus.State.KEY_REJECTED, this.poller.status().state());
        Assertions.assertEquals(1, this.forum.claimCalls);
    }

    @Test
    void aHandshakeAfterARejectedKeyReconnects() {
        this.forum.handshake = () -> FakeForumApi.failing(ForumException.Kind.KEY_REJECTED);
        this.poller.handshake().join();
        this.forum.handshake = () -> CompletableFuture.completedFuture(new Handshake(1, "0.1.0", "Survival"));

        this.poller.handshake().join();

        Assertions.assertEquals(ConnectionStatus.State.CONNECTED, this.poller.status().state());
    }
}
```

- [ ] Run `./gradlew :core:test --tests "*PollerTest"`. Expect it to FAIL: the types don't exist.
- [ ] Implement `Poller`. State lives in `volatile` fields, because `/craftlink status` reads it from the main thread. Javadoc says polls must not overlap: the caller schedules the next poll only after `pollOnce` completes.

```java
public @NotNull CompletableFuture<HandshakeResult> handshake() {
    return this.forum.handshake().handle((handshake, ex) -> {
        if (ex != null) {
            ForumException failure = ForumFailures.unwrap(ex);
            if (failure.kind() == ForumException.Kind.KEY_REJECTED) {
                this.state = ConnectionStatus.State.KEY_REJECTED;
                this.logger.severe("The forum rejected the API key. Check api-key in config.yml and that the key "
                        + "has the craftlink:server scope, then run /craftlink reload.");
                return new HandshakeResult.KeyRejected();
            }
            this.state = ConnectionStatus.State.NOT_CONNECTED;
            return new HandshakeResult.Unreachable(failure);
        }
        if (handshake.apiVersion() != API_VERSION) {
            this.state = ConnectionStatus.State.VERSION_MISMATCH;
            this.logger.severe("The forum uses CraftLink API version " + handshake.apiVersion()
                    + ", but this plugin needs version " + API_VERSION + ". Update the plugin or the add-on.");
            return new HandshakeResult.VersionMismatch(handshake.apiVersion());
        }
        this.state = ConnectionStatus.State.CONNECTED;
        this.serverName = handshake.serverName();
        return new HandshakeResult.Connected(handshake.serverName());
    });
}

public @NotNull CompletableFuture<Long> pollOnce() {
    CompletableFuture<Void> work = switch (this.state) {
        case CONNECTED -> claimAndDispatch();
        case NOT_CONNECTED -> handshake().thenCompose(result -> switch (result) {
            case HandshakeResult.Connected connected -> claimAndDispatch();
            case HandshakeResult.Unreachable unreachable -> CompletableFuture.failedFuture(unreachable.cause());
            case HandshakeResult.KeyRejected rejected -> CompletableFuture.completedFuture(null);
            case HandshakeResult.VersionMismatch mismatch -> CompletableFuture.completedFuture(null);
        });
        case KEY_REJECTED, VERSION_MISMATCH -> CompletableFuture.completedFuture(null);
    };
    return work.handle((ignored, ex) -> {
        if (ex == null) {
            recordSuccess();
        } else {
            recordFailure(ForumFailures.unwrap(ex));
        }
        return this.backoff.delaySeconds();
    });
}
```

  - **`claimAndDispatch`:** `forum.claimJobs(CLAIM_LIMIT)`, then dispatch each job in order, chaining each `dispatch` after the previous one, so jobs run one at a time.
  - **`recordSuccess`:** acts only when `state == CONNECTED`. It sets `lastSuccess = clock.instant()`, and if `backoff.recordSuccess()` returns true it logs INFO "The forum is reachable again."
  - **`recordFailure`:**
    - `KEY_REJECTED`: set the state and log SEVERE, as in `handshake`.
    - Otherwise, if `backoff.recordFailure()` returns true, log one WARNING: "Can't reach the forum: <message>. Retrying with a growing delay, up to 5 minutes."
  - **`ForumFailures.unwrap`:** strips `CompletionException`. A non-`ForumException` cause becomes `ForumException(BAD_RESPONSE, cause.toString(), cause)`. It is a public utility class with a private constructor, because Task 8 uses it too.
- [ ] Run the same command. Expect PASS with 9 tests.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Add the poller"

---

## Task 8: Link service

**Files:**
- **Create, in `core/src/main/java/com/minecraftcitiesnetwork/craftlink/link/`:** `LinkService.java`, `LinkResult.java`
- **Test:** `core/src/test/java/com/minecraftcitiesnetwork/craftlink/link/LinkServiceTest.java`

**Interfaces:**
```java
public sealed interface LinkResult {
    record Issued(@NotNull String url) implements LinkResult {}
    record AlreadyLinked(@NotNull String forumUsername) implements LinkResult {}
    record Unavailable() implements LinkResult {}
    record Unreachable() implements LinkResult {}
}
public LinkService(@NotNull ForumApi forum, @NotNull Supplier<ConnectionStatus.State> state)
public @NotNull CompletableFuture<LinkResult> requestLink(@NotNull UUID player, @NotNull String name)
```

- [ ] Write the failing test:

```java
package com.minecraftcitiesnetwork.craftlink.link;

import com.minecraftcitiesnetwork.craftlink.FakeForumApi;
import com.minecraftcitiesnetwork.craftlink.forum.ForumException;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCode;
import com.minecraftcitiesnetwork.craftlink.forum.LinkCodeOutcome;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class LinkServiceTest {

    private static final UUID PLAYER = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    private final FakeForumApi forum = new FakeForumApi();

    @Test
    void aConnectedServerGetsTheLinkUrl() {
        this.forum.linkCode = () -> CompletableFuture.completedFuture(
                new LinkCodeOutcome.Issued(new LinkCode("https://forum/craftlink/link/abc/", 1L)));

        LinkResult result = service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join();

        Assertions.assertEquals(new LinkResult.Issued("https://forum/craftlink/link/abc/"), result);
    }

    @Test
    void anAlreadyLinkedPlayerIsToldTheirForumName() {
        this.forum.linkCode = () -> CompletableFuture.completedFuture(new LinkCodeOutcome.AlreadyLinked("Steve"));

        Assertions.assertEquals(new LinkResult.AlreadyLinked("Steve"),
                service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    @Test
    void aRejectedKeyIsUnavailableWithoutAskingTheForum() {
        Assertions.assertInstanceOf(LinkResult.Unavailable.class,
                service(ConnectionStatus.State.KEY_REJECTED).requestLink(PLAYER, "Notch").join());
        Assertions.assertEquals(0, this.forum.linkCodeCalls);
    }

    @Test
    void aVersionMismatchIsUnavailableWithoutAskingTheForum() {
        Assertions.assertInstanceOf(LinkResult.Unavailable.class,
                service(ConnectionStatus.State.VERSION_MISMATCH).requestLink(PLAYER, "Notch").join());
        Assertions.assertEquals(0, this.forum.linkCodeCalls);
    }

    @Test
    void anUnreachableForumIsUnreachable() {
        this.forum.linkCode = () -> FakeForumApi.failing(ForumException.Kind.UNREACHABLE);

        Assertions.assertInstanceOf(LinkResult.Unreachable.class,
                service(ConnectionStatus.State.NOT_CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    @Test
    void aServerErrorIsUnreachable() {
        this.forum.linkCode = () -> FakeForumApi.failing(ForumException.Kind.SERVER_ERROR);

        Assertions.assertInstanceOf(LinkResult.Unreachable.class,
                service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    @Test
    void aBadResponseIsUnavailable() {
        this.forum.linkCode = () -> FakeForumApi.failing(ForumException.Kind.BAD_RESPONSE);

        Assertions.assertInstanceOf(LinkResult.Unavailable.class,
                service(ConnectionStatus.State.CONNECTED).requestLink(PLAYER, "Notch").join());
    }

    private LinkService service(ConnectionStatus.State state) {
        return new LinkService(this.forum, () -> state);
    }
}
```

- [ ] Run `./gradlew :core:test --tests "*LinkServiceTest"`. Expect it to FAIL: the types don't exist.
- [ ] Implement `requestLink`:
  - If the state is `KEY_REJECTED` or `VERSION_MISMATCH`, return `Unavailable` at once.
  - Otherwise call `forum.requestLinkCode` and map the outcome:

| Outcome | Result |
|---|---|
| `Issued` | `Issued(url)` |
| `AlreadyLinked` | `AlreadyLinked` |
| `UNREACHABLE` or `SERVER_ERROR` | `Unreachable` |
| Any other failure | `Unavailable` |

  - The returned future never fails. Use `ForumFailures.unwrap` to read the failure kind.
- [ ] Run the same command. Expect PASS with 7 tests.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Add the link service"

---

## Task 9: Settings and messages

**Files:**
- **Create, in `platform/paper-plugin/src/main/java/com/minecraftcitiesnetwork/craftlink/paper/config/`:**
  - `ConfigKeyGaps.java` (the playbook's `configuration` code)
  - `PluginFiles.java` (as in GriefPreventionUI: `load(dataFolder, fileName, bundledBytes)` and `parse(bytes)`)
  - `CraftLinkSettings.java`, `OnLinkSettings.java`
- **Create, in `platform/paper-plugin/src/main/java/com/minecraftcitiesnetwork/craftlink/paper/message/`:** `MessageKeys.java`
- **Create, in `platform/paper-plugin/src/main/resources/`:** `config.yml`, `messages.yml`
- **Test, in `platform/paper-plugin/src/test/java/com/minecraftcitiesnetwork/craftlink/paper/`:**
  - `TestFiles.java` (as in GriefPreventionUI, package changed)
  - `config/CraftLinkSettingsTest.java`
  - `message/MessageKeysTest.java` (the playbook's guard test, using `TestFiles.shippedMessages()` and `shippedMessageKeys()`)
  - `message/MessagesMergeTest.java`

**Interfaces:**
```java
@ConfigSerializable
public record CraftLinkSettings(
        @Setting("forum-url") @Required @NotNull String forumUrl,
        @Setting("api-key") @Required @NotNull String apiKey,
        @Setting("poll-interval-seconds") long pollIntervalSeconds,
        @Setting("on-link") @Required @NotNull OnLinkSettings onLink) {
    public @NotNull ForumConnection connection()
}
@ConfigSerializable
public record OnLinkSettings(@Setting("commands") @Required @NotNull List<String> commands)
```
`MessageKeys` constants:
- `LINK_OPEN`, `LINK_ALREADY_LINKED`, `LINK_UNAVAILABLE`, `LINK_FORUM_UNREACHABLE`, `LINK_PLAYERS_ONLY`, `LINK_LINKED`
- `STATUS_CONNECTED`, `STATUS_NOT_CONNECTED`, `STATUS_KEY_REJECTED`, `STATUS_VERSION_MISMATCH`, `STATUS_LAST_POLL`, `STATUS_NEVER_POLLED`, `STATUS_BACKING_OFF`
- `RELOAD_SUCCESS`, `RELOAD_FAILED`

- [ ] Write the failing tests:

```java
package com.minecraftcitiesnetwork.craftlink.paper.config;

import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.serialize.SerializationException;

class CraftLinkSettingsTest {

    @Test
    void theBundledConfigParsesWithItsDefaults() throws SerializationException {
        CraftLinkSettings settings = TestFiles.bundledNode("config.yml").get(CraftLinkSettings.class);

        Assertions.assertNotNull(settings);
        Assertions.assertEquals("https://forum.example.com", settings.forumUrl());
        Assertions.assertEquals("", settings.apiKey());
        Assertions.assertEquals(10, settings.pollIntervalSeconds());
        Assertions.assertTrue(settings.onLink().commands().isEmpty());
    }

    @Test
    void aPollIntervalBelowTwoSecondsIsRaisedToTwo() throws IOException {
        Assertions.assertEquals(2, parse(yaml("1")).pollIntervalSeconds());
    }

    @Test
    void aPollIntervalOfTwoSecondsIsKept() throws IOException {
        Assertions.assertEquals(2, parse(yaml("2")).pollIntervalSeconds());
    }

    @Test
    void aMissingPollIntervalUsesTenSeconds() throws IOException {
        Assertions.assertEquals(10, parse("forum-url: https://f\napi-key: k\non-link:\n  commands: []\n")
                .pollIntervalSeconds());
    }

    @Test
    void trailingSlashesAreRemovedFromTheForumUrl() throws IOException {
        Assertions.assertEquals("https://forum.example.com",
                parse("forum-url: https://forum.example.com//\napi-key: k\non-link:\n  commands: []\n").forumUrl());
    }

    @Test
    void aMissingApiKeyFailsTheLoad() {
        Assertions.assertThrows(SerializationException.class,
                () -> parse("forum-url: https://f\non-link:\n  commands: []\n"));
    }

    @Test
    void theConnectionCarriesTheUrlAndKey() throws IOException {
        CraftLinkSettings settings = parse(yaml("10"));

        Assertions.assertEquals("https://f", settings.connection().baseUrl());
        Assertions.assertEquals("k", settings.connection().apiKey());
    }

    private static @NotNull String yaml(@NotNull String poll) {
        return "forum-url: https://f\napi-key: k\npoll-interval-seconds: " + poll + "\non-link:\n  commands: []\n";
    }

    private static @NotNull CraftLinkSettings parse(@NotNull String yaml) throws IOException {
        CraftLinkSettings settings = PluginFiles.parse(yaml.getBytes(StandardCharsets.UTF_8)).get(CraftLinkSettings.class);
        Assertions.assertNotNull(settings);
        return settings;
    }
}
```

```java
package com.minecraftcitiesnetwork.craftlink.paper.message;

import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import com.minecraftcitiesnetwork.craftlink.paper.config.PluginFiles;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;

class MessagesMergeTest {

    @Test
    void theOperatorsWordingWinsAndMissingKeysComeFromTheShippedFile() throws IOException {
        ConfigurationNode operator = PluginFiles.parse(
                "link:\n  unavailable: 'Ask an admin.'\n".getBytes(StandardCharsets.UTF_8));
        operator.mergeFrom(TestFiles.bundledNode("messages.yml"));
        MessageContainer messages = new MessageContainer();

        messages.load(operator);

        Assertions.assertEquals("Ask an admin.", messages.miniMessageFormattedFor(MessageKeys.LINK_UNAVAILABLE));
        Assertions.assertEquals(TestFiles.shippedMessages().miniMessageFormattedFor(MessageKeys.LINK_LINKED),
                messages.miniMessageFormattedFor(MessageKeys.LINK_LINKED));
    }
}
```

  - `MessageKeysTest` is copied from the playbook's `localisation` pattern, using `TestFiles.shippedMessages()` and `TestFiles.shippedMessageKeys()`.
- [ ] Run `./gradlew :platform:paper-plugin:test --tests "*SettingsTest" --tests "*Messages*Test" --tests "*MessageKeysTest"`. Expect it to FAIL: the classes and files don't exist.
- [ ] Implement:
  - **`CraftLinkSettings` compact constructor:**
    - `pollIntervalSeconds <= 0` becomes `10`, otherwise `Math.max(2, value)`.
    - Strip trailing `/` from `forumUrl`.
    - `connection()` returns `new ForumConnection(forumUrl, apiKey)`.
  - **`config.yml`** (comments newly written, in plain language):

```yaml
# The forum's address, without a trailing slash. Example: https://forum.example.com
forum-url: https://forum.example.com

# A XenForo API key for this server. In the ACP go to Setup > API keys, add a "Guest" key,
# and give it only the craftlink:server scope. Use a separate key for each server.
api-key: ''

# How often this server asks the forum for new work, in seconds. Minimum 2.
poll-interval-seconds: 10

on-link:
  # Console commands run on this server when a player links their account here.
  # Placeholders: <player> (Minecraft name), <uuid>, <forum_user> (forum username).
  # Example: - 'lp user <player> parent add linked'
  commands: []
```

  - **`messages.yml`**, with the header vocabulary from `localisation`:

```yaml
# <green> happened  <red> did not  <yellow> a state  <gold> the subject
# <white> a live value or a command  <gray> a hint  <dark_gray> structure only
# <prefix> is on lines that stand alone.
prefix: '<gradient:#5BC0EB:#9BC53D><b>CraftLink</b></gradient> <dark_gray>»<reset>'

link:
  # <url>. Clicking the line opens the link.
  open: '<prefix> <green>Click here to link your forum account: <white><u><url></u></white>'
  # <forum_user>
  already-linked: '<prefix> <yellow>Your account is already linked to <gold><forum_user></gold>.'
  unavailable: '<prefix> <red>Linking is unavailable right now. Please tell a staff member.'
  forum-unreachable: '<prefix> <red>The forum can''t be reached right now. Try again in a minute.'
  players-only: '<prefix> <red>Only players can link an account.'
  # <forum_user>
  linked: '<prefix> <green>Your account is now linked to <gold><forum_user></gold>.'

status:
  # <url> <server>
  connected: '<prefix> <green>Connected to <white><url></white> as <gold><server></gold>.'
  # <url>
  not-connected: '<prefix> <yellow>Not connected to <white><url></white> yet.'
  key-rejected: '<prefix> <red>The forum rejected the API key. Check <white>api-key</white> in config.yml.'
  version-mismatch: '<prefix> <red>The forum and this plugin use different API versions. Update one of them.'
  # <time>
  last-poll: '<gray>Last successful poll: <white><time></white>.'
  never-polled: '<gray>No successful poll yet.'
  # <seconds>
  backing-off: '<gray>The forum is unreachable. Next try in <white><seconds></white> seconds.'

reload:
  success: '<prefix> <green>CraftLink reloaded.'
  failed: '<prefix> <red>Reload failed, so the previous settings are still in use. See the console.'
```

  - **`MessageKeys`:** one constant per key above, valued as the dotted path (for example `LINK_OPEN = "link.open"`).
- [ ] Run the same command. Expect PASS: 7 + 1 + 2 tests.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Add settings and messages"

---

## Task 10: Events and job handlers

**Files:**
- **Create, in `api/src/main/java/com/minecraftcitiesnetwork/craftlink/api/event/`:** `PlayerLinkedEvent.java`, `PlayerUnlinkedEvent.java`
- **Create, in `platform/paper-plugin/src/main/java/com/minecraftcitiesnetwork/craftlink/paper/job/`:**
  - `CommandPlaceholders.java`, `ForumUser.java`, `LinkedJobHandler.java`, `UnlinkedJobHandler.java`
- **Test:**
  - `api/src/test/java/com/minecraftcitiesnetwork/craftlink/api/event/PlayerLinkedEventTest.java`
  - in `platform/paper-plugin/src/test/java/com/minecraftcitiesnetwork/craftlink/paper/job/`: `CommandPlaceholdersTest.java`, `LinkedJobHandlerTest.java`, `UnlinkedJobHandlerTest.java`

**Interfaces:**
```java
public final class PlayerLinkedEvent extends Event {   // same shape for PlayerUnlinkedEvent
    public PlayerLinkedEvent(@NotNull UUID player, @NotNull String playerName, int forumUserId, @NotNull String forumUsername)
    public @NotNull UUID player(); public @NotNull String playerName(); public int forumUserId(); public @NotNull String forumUsername()
    public static @NotNull HandlerList getHandlerList(); public @NotNull HandlerList getHandlers()
}
public record ForumUser(int id, @NotNull String username) { public static @NotNull ForumUser from(@NotNull Job job) }
public final class CommandPlaceholders {
    public static @NotNull String fill(@NotNull String command, @NotNull String player, @NotNull UUID uuid, @NotNull String forumUser)
}
public LinkedJobHandler(@NotNull AtomicReference<CraftLinkSettings> settings, @NotNull MessageContainer messages,
                        @NotNull Function<UUID, Audience> onlinePlayers, @NotNull Consumer<String> console,
                        @NotNull Consumer<Event> events, @NotNull Executor mainThread)
public UnlinkedJobHandler(@NotNull Consumer<Event> events, @NotNull Executor mainThread)
```

- [ ] Write the failing tests:

```java
package com.minecraftcitiesnetwork.craftlink.api.event;

import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PlayerLinkedEventTest {

    @Test
    void theEventCarriesThePlayerAndForumAccount() {
        UUID player = UUID.randomUUID();

        PlayerLinkedEvent event = new PlayerLinkedEvent(player, "Notch", 3, "Steve");

        Assertions.assertEquals(player, event.player());
        Assertions.assertEquals("Notch", event.playerName());
        Assertions.assertEquals(3, event.forumUserId());
        Assertions.assertEquals("Steve", event.forumUsername());
        Assertions.assertSame(PlayerLinkedEvent.getHandlerList(), event.getHandlers());
    }
}
```

```java
package com.minecraftcitiesnetwork.craftlink.paper.job;

import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class CommandPlaceholdersTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    @Test
    void everyPlaceholderIsFilled() {
        Assertions.assertEquals("say Notch 069a79f4-44e9-4726-a5be-fca90e38aaf5 is Steve",
                CommandPlaceholders.fill("say <player> <uuid> is <forum_user>", "Notch", NOTCH, "Steve"));
    }

    @Test
    void aLineBreakInTheForumNameIsRemoved() {
        // A forum name must never split one console command into two lines.
        Assertions.assertEquals("say Steveop Notch",
                CommandPlaceholders.fill("say <forum_user>", "Notch", NOTCH, "Steve\nop Notch"));
    }

    @Test
    void aCommandWithoutPlaceholdersIsUnchanged() {
        Assertions.assertEquals("broadcast hi", CommandPlaceholders.fill("broadcast hi", "Notch", NOTCH, "Steve"));
    }
}
```

```java
package com.minecraftcitiesnetwork.craftlink.paper.job;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.api.event.PlayerLinkedEvent;
import com.minecraftcitiesnetwork.craftlink.forum.Job;
import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import com.minecraftcitiesnetwork.craftlink.paper.config.CraftLinkSettings;
import com.minecraftcitiesnetwork.craftlink.paper.config.OnLinkSettings;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class LinkedJobHandlerTest {

    private static final UUID PLAYER = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    private static final class RecordingAudience implements Audience {
        final List<Component> received = new ArrayList<>();

        @Override
        public void sendMessage(@NotNull Component message) {
            this.received.add(message);
        }
    }

    private final MessageContainer messages = TestFiles.shippedMessages();
    private final RecordingAudience audience = new RecordingAudience();
    private final List<String> console = new ArrayList<>();
    private final List<Event> events = new ArrayList<>();

    @Test
    void everyOnLinkCommandRunsWithItsPlaceholdersFilled() {
        handler(this.audience, List.of("lp user <player> parent add linked", "say <forum_user>"))
                .handle(job(true)).join();

        Assertions.assertEquals(List.of("lp user Notch parent add linked", "say Steve"), this.console);
    }

    @Test
    void anOnlinePlayerIsToldTheirAccountIsLinked() {
        handler(this.audience, List.of()).handle(job(true)).join();

        Assertions.assertEquals(List.of(this.messages.messageFor(MessageKeys.LINK_LINKED,
                MessageContainer.value("forum_user", "Steve"))), this.audience.received);
    }

    @Test
    void anOfflinePlayerGetsNoMessageButCommandsStillRun() {
        handler(null, List.of("say <player>")).handle(job(true)).join();

        Assertions.assertEquals(List.of("say Notch"), this.console);
    }

    @Test
    void theLinkedEventCarriesTheForumAccount() {
        handler(this.audience, List.of()).handle(job(true)).join();

        PlayerLinkedEvent event = Assertions.assertInstanceOf(PlayerLinkedEvent.class, this.events.get(0));
        Assertions.assertEquals(PLAYER, event.player());
        Assertions.assertEquals(3, event.forumUserId());
        Assertions.assertEquals("Steve", event.forumUsername());
    }

    @Test
    void aJobWithoutTheForumAccountFailsAndRunsNothing() {
        CompletionException ex = Assertions.assertThrows(CompletionException.class,
                () -> handler(this.audience, List.of("say hi")).handle(job(false)).join());

        Assertions.assertInstanceOf(IllegalArgumentException.class, ex.getCause());
        Assertions.assertTrue(this.console.isEmpty());
    }

    private @NotNull LinkedJobHandler handler(@Nullable Audience online, @NotNull List<String> commands) {
        AtomicReference<CraftLinkSettings> settings = new AtomicReference<>(
                new CraftLinkSettings("https://f", "k", 10, new OnLinkSettings(commands)));
        return new LinkedJobHandler(settings, this.messages, id -> online, this.console::add, this.events::add,
                Runnable::run);
    }

    private static @NotNull Job job(boolean withForumUser) {
        JsonObject payload = new JsonObject();
        if (withForumUser) {
            payload.addProperty("forum_user_id", 3);
            payload.addProperty("forum_username", "Steve");
        }
        return new Job(12, "linked", PLAYER, "Notch", payload);
    }
}
```

  - **`UnlinkedJobHandlerTest`:**
    - `theUnlinkedEventCarriesTheForumAccount`: same shape as above, asserting a `PlayerUnlinkedEvent` with id 3 and "Steve".
    - `aJobWithoutTheForumAccountFails`.
- [ ] Run `./gradlew :api:test :platform:paper-plugin:test --tests "*Event*Test" --tests "*Placeholders*" --tests "*JobHandlerTest"`. Expect it to FAIL: the classes don't exist.
- [ ] Implement:
  - **Events:** standard Bukkit events, each with a `private static final HandlerList HANDLERS` and synchronous construction.
  - **`ForumUser.from(job)`:** reads `forum_user_id` and `forum_username`. A missing or wrong-typed field throws `IllegalArgumentException("Job " + id + " has no forum account")`.
  - **`CommandPlaceholders.fill`:**
    1. Strip `\r` and `\n` from each value.
    2. Replace `<player>`, `<uuid>` and `<forum_user>` with `String.replace`.
  - **`LinkedJobHandler.handle`:**
    1. Resolve `ForumUser.from(job)` first, so a bad payload fails before anything runs.
    2. Return `CompletableFuture.runAsync(() -> { ... }, mainThread)`, which runs each filled command through `console`, sends `LINK_LINKED` if `onlinePlayers.apply(uuid)` is non-null, and fires `PlayerLinkedEvent` through `events`.
    3. A bad payload returns `CompletableFuture.failedFuture(ex)`.
  - **`UnlinkedJobHandler`:** the same steps, firing only `PlayerUnlinkedEvent`.
- [ ] Run the same command. Expect PASS: 1 + 3 + 5 + 2 tests.
- [ ] Run `./gradlew build`.
- [ ] Commit: "Add link events and job handlers"

---

## Task 11: Commands, replies and plugin wiring

**Files:**
- **Create, in `platform/paper-plugin/src/main/java/com/minecraftcitiesnetwork/craftlink/paper/command/`:**
  - `LinkReplies.java`, `StatusReplies.java`, `LinkCommand.java`, `CraftLinkCommand.java`
- **Modify:**
  - `platform/paper-plugin/src/main/java/com/minecraftcitiesnetwork/craftlink/paper/CraftLinkPlugin.java`
  - `platform/paper-plugin/src/main/resources/paper-plugin.yml`
- **Test, in `platform/paper-plugin/src/test/java/com/minecraftcitiesnetwork/craftlink/paper/command/`:**
  - `LinkRepliesTest.java`, `StatusRepliesTest.java`, `PermissionsDeclaredTest.java`

**Interfaces:**
```java
public LinkReplies(@NotNull MessageContainer messages)
public @NotNull Component reply(@NotNull LinkResult result)
public StatusReplies(@NotNull MessageContainer messages, @NotNull ZoneId zone)
public @NotNull List<Component> lines(@NotNull ConnectionStatus status, @NotNull String forumUrl)
public static final String LINK_PERMISSION = "craftlink.command.link"     // on LinkCommand
public static final String STATUS_PERMISSION = "craftlink.command.status" // on CraftLinkCommand
public static final String RELOAD_PERMISSION = "craftlink.command.reload" // on CraftLinkCommand
```

- [ ] Write the failing tests:

```java
package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.link.LinkResult;
import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class LinkRepliesTest {

    private final MessageContainer messages = TestFiles.shippedMessages();
    private final LinkReplies replies = new LinkReplies(this.messages);

    @Test
    void anIssuedLinkOpensTheUrlWhenClicked() {
        Component reply = this.replies.reply(new LinkResult.Issued("https://forum/craftlink/link/abc/"));

        ClickEvent click = reply.clickEvent();
        Assertions.assertNotNull(click);
        Assertions.assertEquals(ClickEvent.Action.OPEN_URL, click.action());
        Assertions.assertEquals("https://forum/craftlink/link/abc/", ((ClickEvent.Payload.Text) click.payload()).value());
    }

    @Test
    void anAlreadyLinkedReplyNamesTheForumUser() {
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.LINK_ALREADY_LINKED,
                        MessageContainer.value("forum_user", "Steve")),
                this.replies.reply(new LinkResult.AlreadyLinked("Steve")));
    }

    @Test
    void unavailableAndUnreachableHaveTheirOwnMessages() {
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.LINK_UNAVAILABLE),
                this.replies.reply(new LinkResult.Unavailable()));
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.LINK_FORUM_UNREACHABLE),
                this.replies.reply(new LinkResult.Unreachable()));
    }
}
```

  - **Check before running:** that `ClickEvent.payload()` and `ClickEvent.Payload.Text` exist in the Adventure version Paper 26.3 ships. If they don't, use `click.value()` instead.

```java
package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import com.minecraftcitiesnetwork.craftlink.paper.message.MessageKeys;
import com.minecraftcitiesnetwork.craftlink.poll.ConnectionStatus;
import com.minecraftcitiesnetwork.pluginInfrastructure.configurate.MessageContainer;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class StatusRepliesTest {

    private final MessageContainer messages = TestFiles.shippedMessages();
    private final StatusReplies replies = new StatusReplies(this.messages, ZoneOffset.UTC);

    @Test
    void aConnectedServerShowsItsNameAndLastPoll() {
        ConnectionStatus status = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival",
                Instant.parse("2026-12-01T12:00:00Z"), 10, false);

        Assertions.assertEquals(List.of(
                this.messages.messageFor(MessageKeys.STATUS_CONNECTED, MessageContainer.value("url", "https://f"),
                        MessageContainer.value("server", "Survival")),
                this.messages.messageFor(MessageKeys.STATUS_LAST_POLL,
                        MessageContainer.value("time", "2026-12-01 12:00:00"))),
                this.replies.lines(status, "https://f"));
    }

    @Test
    void aServerThatNeverPolledSaysSo() {
        ConnectionStatus status = new ConnectionStatus(ConnectionStatus.State.NOT_CONNECTED, null, null, 10, false);

        Assertions.assertEquals(List.of(
                this.messages.messageFor(MessageKeys.STATUS_NOT_CONNECTED, MessageContainer.value("url", "https://f")),
                this.messages.messageFor(MessageKeys.STATUS_NEVER_POLLED)),
                this.replies.lines(status, "https://f"));
    }

    @Test
    void backingOffAddsTheWaitTime() {
        ConnectionStatus status = new ConnectionStatus(ConnectionStatus.State.CONNECTED, "Survival", null, 40, true);

        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_BACKING_OFF,
                        MessageContainer.value("seconds", "40")),
                this.replies.lines(status, "https://f").get(2));
    }

    @Test
    void aRejectedKeyAndAVersionMismatchHaveTheirOwnFirstLine() {
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_KEY_REJECTED), this.replies.lines(
                new ConnectionStatus(ConnectionStatus.State.KEY_REJECTED, null, null, 10, false), "https://f").get(0));
        Assertions.assertEquals(this.messages.messageFor(MessageKeys.STATUS_VERSION_MISMATCH), this.replies.lines(
                new ConnectionStatus(ConnectionStatus.State.VERSION_MISMATCH, null, null, 10, false), "https://f").get(0));
    }
}
```

```java
package com.minecraftcitiesnetwork.craftlink.paper.command;

import com.minecraftcitiesnetwork.craftlink.paper.TestFiles;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class PermissionsDeclaredTest {

    @Test
    void everyCommandPermissionIsDeclaredWithADefault() {
        String descriptor = new String(TestFiles.bundled("paper-plugin.yml"), StandardCharsets.UTF_8);
        for (String node : List.of(LinkCommand.LINK_PERMISSION, CraftLinkCommand.STATUS_PERMISSION,
                CraftLinkCommand.RELOAD_PERMISSION)) {
            Assertions.assertTrue(descriptor.contains("  " + node + ":"), node + " is not declared");
        }
    }
}
```

- [ ] Run `./gradlew :platform:paper-plugin:test --tests "*RepliesTest" --tests "*PermissionsDeclaredTest"`. Expect it to FAIL: the classes don't exist.
- [ ] Implement:
  - **`LinkReplies.reply`:** an exhaustive switch over `LinkResult`. `Issued` returns `messageFor(LINK_OPEN, value("url", url)).clickEvent(ClickEvent.openUrl(url))`.
  - **`StatusReplies.lines`:**
    1. The first line depends on the state.
    2. Then `last-poll` (formatted `yyyy-MM-dd HH:mm:ss` in `zone`) or `never-polled`.
    3. Then `backing-off` when `backingOff()` is true.
  - **`LinkCommand.create(LinkService service, LinkReplies replies, MessageContainer messages, Executor mainThread)`:**
    - It is the literal `link` with `.requires` on `LINK_PERMISSION`.
    - A non-player sender gets `LINK_PLAYERS_ONLY`.
    - Otherwise it reads the UUID and name on the main thread, then calls `service.requestLink(...).thenAcceptAsync(result -> sender.sendMessage(replies.reply(result)), mainThread)`.
  - **`CraftLinkCommand.create(Poller poller, StatusReplies status, Supplier<String> forumUrl, Function<Executor, CompletableFuture<Boolean>> reload, MessageContainer messages, Executor mainThread)`:**
    - It is the literal `craftlink` with the subcommands `status` (requires `STATUS_PERMISSION`) and `reload` (requires `RELOAD_PERMISSION`).
    - `reload` replies `RELOAD_SUCCESS` or `RELOAD_FAILED` once `reload` and `poller.handshake()` have both completed. Both commands use `@SuppressWarnings("UnstableApiUsage")`.
  - **`paper-plugin.yml` permissions:**

```yaml
permissions:
  craftlink.command.link:
    description: Link your Minecraft account to the forum with /link.
    default: true
  craftlink.command.status:
    description: See the forum connection with /craftlink status.
    default: op
  craftlink.command.reload:
    description: Reload CraftLink's config and messages with /craftlink reload.
    default: op
```

  - **`CraftLinkPlugin` wiring.** This part runs only on a server and is verified by hand in Task 19.
    - **`onEnable`:**
      1. Load `config.yml` into `AtomicReference<CraftLinkSettings>`, logging one WARNING listing missing keys. Load `messages.yml`, merged as in `MessagesMergeTest`. On failure, log SEVERE, disable and return.
      2. Create one `ScheduledExecutorService` with a thread factory that sets the plugin's class loader and names threads `CraftLink`.
      3. Create `HttpClient.newBuilder().version(HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).executor(executor).build()`.
      4. Create `HttpForumApi(http, () -> settings.get().connection())`, then `Backoff(() -> settings.get().pollIntervalSeconds())`.
      5. Create `JobDispatcher(forum, Map.of("linked", new LinkedJobHandler(settings, messages, Bukkit::getPlayer, cmd -> getServer().dispatchCommand(getServer().getConsoleSender(), cmd), getServer().getPluginManager()::callEvent, mainThread), "unlinked", new UnlinkedJobHandler(getServer().getPluginManager()::callEvent, mainThread)))`.
      6. Create `Poller(forum, dispatcher, backoff, Clock.systemDefaultZone(), getLogger())` and `LinkService(forum, () -> poller.status().state())`.
      7. Register both commands through `LifecycleEvents.COMMANDS`.
      8. Start polling with `executor.execute(this::pollLoop)`, where `pollLoop` is `poller.pollOnce().whenComplete((delay, ex) -> { if (!executor.isShutdown()) executor.schedule(this::pollLoop, delay == null ? settings.get().pollIntervalSeconds() : delay, TimeUnit.SECONDS); })`. The first `pollOnce` runs the handshake.
    - **`reload(Executor io)`:** follows the playbook's `configuration` pattern. It reads both files on `io`, swaps the settings reference, and reloads messages in place only if both loaded.
    - **`onDisable`:** `executor.shutdownNow()` and `awaitTermination(10, SECONDS)`, with SEVERE on a timeout.
- [ ] Run the same test command. Expect PASS: 3 + 4 + 1 tests.
- [ ] Run `./gradlew build`. Expect `BUILD SUCCESSFUL`, and the full plugin suite green with 79 tests across the modules (counted from Tasks 2–11). Record the count from the test result files as the baseline.
- [ ] Commit: "Add /link and /craftlink, and wire the plugin"

---

## Task 12: Add-on scaffold and schema

**Files:**
- **Create:**
  - `xenforo/build.py` and `xenforo/dev/check.php`, adapted from `DF/addons/SelfServiceAPI`
  - `xenforo/dev/phrases.json`, `xenforo/dev/templates/{public,admin}/` (empty)
  - in `xenforo/dev/e2e/`: `lib.js`, `install.js`, `uninstall_check.sh`, `rebuild.php` (copied from SelfServiceAPI)
  - `ADDON/addon.json` and `ADDON/Setup.php`
  - in `ADDON/_data/`: `options.xml`, `option_groups.xml`, `permissions.xml`, `permission_interface_groups.xml`, `api_scopes.xml`
- **Test:** `xenforo/dev/e2e/install.js`, `xenforo/dev/e2e/uninstall_check.sh`

**Interfaces:**
- **Tables:** `xf_mcn_craftlink_link`, `xf_mcn_craftlink_link_code`, `xf_mcn_craftlink_job`, exactly as in the spec.
- **Options:** `mcnCraftlinkCodeLifetime` (minutes, default 10) and `mcnCraftlinkAllowUnlink` (default 1).
- **Permission:** `mcnCraftlink` / `link`.
- **Scope:** `craftlink:server`.
- **`lib.js` exports:** `D`, `E`, `sql(q)`, `check(name, actual, expected)`, `done()`, `php(script, ...args)`.

- [ ] Create the add-on and link it into the forum:

```sh
A=$PWD   # REPO
mkdir -p "$A/xenforo/upload/src/addons/MinecraftCitiesNetwork/craftlink"
ln -s "$A/xenforo/upload/src/addons/MinecraftCitiesNetwork/craftlink" "$DF/www/src/addons/MinecraftCitiesNetwork/craftlink"
cd "$DF/www" && php cmd.php xf-addon:create
```

  Answers to the prompts:
  1. `MinecraftCitiesNetwork/craftlink`
  2. `craftlink`
  3. `10070` (version 0.1.0)
  4. `n`
  5. `y`
  6. `y`

  Then check that `addon.json` has `"version_string": "0.1.0"`.
- [ ] Write `lib.js`:

```js
// Shared helpers for this add-on's test scripts. The forum folder is five levels up:
// xenforo-dev/addons/craftlink/xenforo/dev/e2e
const path = require('path');
const { execFileSync } = require('child_process');
const D = process.env.DF || path.resolve(__dirname, '../../../../..');
const E = __dirname;
const sql = q => execFileSync('mariadb', ['--no-defaults', '-uroot', `--socket=${D}/db.sock`, 'xf', '-N', '-e', q]).toString().trim();
const php = (script, ...args) => execFileSync('php', [`${E}/${script}`, ...args.map(String)], { cwd: `${D}/www`, env: { ...process.env, DF: D } }).toString().trim();
let fails = 0;
const check = (n, a, e) => {
  const ok = JSON.stringify(a) === JSON.stringify(e);
  if (!ok) fails++;
  console.log((ok ? 'ok   ' : 'FAIL ') + n + (ok ? '' : `\n  expected ${JSON.stringify(e)}\n  actual   ${JSON.stringify(a)}`));
};
const done = () => { console.log(fails ? `${fails} failed` : 'all passed'); process.exit(fails ? 1 : 0); };
module.exports = { D, E, sql, php, check, done };
```

- [ ] Write the failing test `install.js`:

```js
const { sql, check, done } = require('./lib');

const tables = sql("SELECT table_name FROM information_schema.tables WHERE table_schema='xf' AND table_name LIKE 'xf\\_mcn\\_craftlink\\_%' ORDER BY table_name").split('\n');
check('three tables exist', tables, ['xf_mcn_craftlink_job', 'xf_mcn_craftlink_link', 'xf_mcn_craftlink_link_code']);
const uniques = t => sql(`SELECT DISTINCT index_name FROM information_schema.statistics WHERE table_schema='xf' AND table_name='${t}' AND non_unique=0 ORDER BY index_name`).split('\n');
check('one Minecraft account per forum account and the reverse', uniques('xf_mcn_craftlink_link'), ['minecraft_uuid', 'PRIMARY']);
check('one live code per Minecraft account', uniques('xf_mcn_craftlink_link_code'), ['minecraft_uuid', 'PRIMARY']);
check('code lifetime defaults to 10 minutes', sql("SELECT option_value FROM xf_option WHERE option_id='mcnCraftlinkCodeLifetime'"), '10');
check('members may unlink by default', sql("SELECT option_value FROM xf_option WHERE option_id='mcnCraftlinkAllowUnlink'"), '1');
check('registered users may link', sql("SELECT permission_value FROM xf_permission_entry WHERE user_group_id=2 AND permission_group_id='mcnCraftlink' AND permission_id='link'"), 'allow');
check('the server scope exists', sql("SELECT COUNT(*) FROM xf_api_scope WHERE api_scope_id='craftlink:server'"), '1');
check('the scope has a phrase', sql("SELECT COUNT(*) FROM xf_phrase WHERE title='api_scope.craftlink_server' AND language_id=0"), '1');
done();
```

- [ ] Write `uninstall_check.sh`:

```sh
#!/bin/zsh
# Run after uninstalling: nothing of this add-on may remain.
E=${0:A:h}
D=${DF:-${E:h:h:h:h:h}}
q() { mariadb --no-defaults -uroot --socket=$D/db.sock xf -N -e "$1" }
left=$(q "SELECT CONCAT('table ', table_name) FROM information_schema.tables WHERE table_schema='xf' AND table_name LIKE 'xf\_mcn\_craftlink\_%'
UNION ALL SELECT CONCAT('option ', option_id) FROM xf_option WHERE option_id LIKE 'mcnCraftlink%'
UNION ALL SELECT CONCAT('phrase ', title) FROM xf_phrase WHERE title LIKE 'mcn\_craftlink\_%' OR title LIKE 'api\_scope.craftlink%'
UNION ALL SELECT CONCAT('scope ', api_scope_id) FROM xf_api_scope WHERE api_scope_id LIKE 'craftlink:%'
UNION ALL SELECT CONCAT('permission ', permission_id) FROM xf_permission_entry WHERE permission_group_id='mcnCraftlink'")
if [[ -n $left ]]; then echo "FAIL left behind:\n$left"; exit 1; fi
echo "ok   nothing left behind"
```

- [ ] Run `DF=$DF node xenforo/dev/e2e/install.js`. Expect it to FAIL: no tables, options, permission or scope.
- [ ] Implement:
  - **`Setup.php`:**
    - `installStep1`: create the three tables with the spec's columns and keys:
      - `minecraft_uuid` is `char(36)`, `minecraft_name` is `varchar(17)` (room for a Floodgate prefix) and `payload` is `blob`.
      - The job table has the key `['failed', 'claimed_until']`. Its `target_api_key_id`, `claimed_by`, `claimed_until` and `attempts` columns default to 0.
    - `installStep2`: `$this->applyGlobalPermission('mcnCraftlink', 'link', 'general', 'view')`.
    - `uninstallStep1`: drop the three tables.
    - XenForo removes the add-on's own options, phrases, permissions and scopes itself.
  - **`_data/*.xml`:** write the options (in their own group, `mcnCraftlink`), the permission (in interface group `mcnCraftlink`) and the scope. Add their phrases in `dev/phrases.json`:
    - `option.mcnCraftlinkCodeLifetime`: "Link code lifetime (minutes)"
    - `option.mcnCraftlinkAllowUnlink`: "Members can unlink their Minecraft account"
    - `permission.mcnCraftlink_link`: "Can link a Minecraft account"
    - `api_scope.craftlink_server`: "CraftLink game server"
  - **`build.py`:** start from SelfServiceAPI's and change:
    - `ADDON_DIR` to `upload/src/addons/MinecraftCitiesNetwork/craftlink`
    - the phrase and macro prefix to `mcn_craftlink_`
    - the forum folder to one level further up
    - the zip name to `craftlink-<version>.zip`
    - add a check that fails when `addon.json`'s `version_string` differs from `../plugin/gradle.properties` `version` with `-SNAPSHOT` removed
  - **`dev/check.php`:** start from SelfServiceAPI's and change the namespace used for the `XFCP_` alias and the add-on folder.
- [ ] Build and install:
  1. `python3 xenforo/build.py`
  2. `cd $DF/www && php cmd.php xf-addon:uninstall MinecraftCitiesNetwork/craftlink -n && php cmd.php xf-addon:install MinecraftCitiesNetwork/craftlink -n && php cmd.php xf:run-jobs`
- [ ] Run `install.js` again. Expect PASS on all 8 checks.
- [ ] Run `php cmd.php xf-addon:uninstall MinecraftCitiesNetwork/craftlink -n`, then `zsh xenforo/dev/e2e/uninstall_check.sh`. Expect `ok nothing left behind`. Reinstall, then run `install.js` again and expect PASS.
- [ ] Commit: "Scaffold the add-on with its schema"

---

## Task 13: API: handshake and link codes

**Files:**
- **Create:**
  - `ADDON/Api/Controller/CraftLink.php`
  - `ADDON/Entity/Link.php`, `ADDON/Entity/LinkCode.php`
  - `ADDON/Helper/MinecraftId.php`
  - `ADDON/_data/routes.xml`
  - `xenforo/dev/e2e/seed.php`, `xenforo/dev/e2e/reset.sh`
  - `xenforo/dev/e2e/call.php` (boots XenForo and calls the static method named in `$argv[1]` with the remaining arguments; it echoes nothing itself)
  - `xenforo/dev/e2e/Dev.php` (test-only helpers: `Dev::setOption($name, $value)` through `\XF::repository('XF:Option')->updateOption`; loaded by `call.php`, outside the add-on folder so it never ships)
  - `xenforo/dev/e2e/api_link_codes.js`
- **Test:** `xenforo/dev/e2e/api_link_codes.js`

**Interfaces:**
- **Routes:**
  - API `craftlink` → `MinecraftCitiesNetwork\craftlink:CraftLink`, with actions `actionGetHandshake` and `actionPostLinkCodes`.
- **`MinecraftId`:**
  - `MinecraftId::uuid(string): ?string` returns lower case with hyphens, or null.
  - `MinecraftId::name(string): ?string` accepts 1–16 letters, digits and underscores, with one optional leading Floodgate prefix (`.`, `*` or `-`), so up to 17 characters: `^[.*\-]?[A-Za-z0-9_]{1,16}$`.
- **Entities:** `MinecraftCitiesNetwork\craftlink:Link` and `:LinkCode`.
- **Seed data** (each run of `seed.php` creates them only if missing):
  - users `cl_player` and `cl_other`, with password `devforum-local`
  - guest API keys titled `CraftLink test A` and `CraftLink test B`, each with the scope `craftlink:server`
  - a guest key `CraftLink test no scope`, with no scopes

- [ ] Write `seed.php`:

```php
<?php
// Creates this add-on's test users and API keys, if missing. The forum is five folders up.
$dir = (getenv('DF') ?: dirname(__DIR__, 5)) . '/www';
require $dir . '/src/XF.php';
XF::start($dir);
XF::setupApp('XF\Cli\App');
XF::setVisitor(XF::em()->find('XF:User', 1));

foreach (['cl_player', 'cl_other'] as $name)
{
	if (!XF::em()->findOne('XF:User', ['username' => $name]))
	{
		$user = XF::repository('XF:User')->setupBaseUser();
		$user->username = $name;
		$user->email = $name . '@example.test';
		$user->user_group_id = 2;
		$user->user_state = 'valid';
		$user->Auth->setPassword('devforum-local');
		$user->save();
	}
}

$keys = ['CraftLink test A' => ['craftlink:server'], 'CraftLink test B' => ['craftlink:server'], 'CraftLink test no scope' => []];
foreach ($keys as $title => $scopes)
{
	if (XF::em()->findOne('XF:ApiKey', ['title' => $title]))
	{
		continue;
	}
	$manager = XF::service('XF:ApiKey\Manager', XF::em()->create('XF:ApiKey'));
	$manager->setTitle($title);
	$manager->setKeyType('guest');
	$manager->setScopes(false, $scopes);
	$manager->save();
}
```
- [ ] Write `reset.sh`:

```sh
#!/bin/zsh
# Clears and reseeds only this add-on's test data. The forum is five folders up.
E=${0:A:h}
D=${DF:-${E:h:h:h:h:h}}
mariadb --no-defaults -uroot --socket=$D/db.sock xf -e "
DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_link_code; DELETE FROM xf_mcn_craftlink_job;
DELETE FROM xf_error_log WHERE message LIKE 'CraftLink%';
DELETE FROM xf_flood_check WHERE user_id IN (SELECT user_id FROM xf_user WHERE username IN ('cl_player','cl_other','admin'))"
cd $D/www; DF=$D php $E/seed.php; DF=$D php $E/rebuild.php
```

- [ ] Write the failing test `api_link_codes.js`:

```js
// Checks the handshake and link-code endpoints against the real XenForo API.
const { sql, php, check, done, D, E } = require('./lib');
const { execFileSync } = require('child_process');
const api = 'http://127.0.0.1:8099/index.php?api/craftlink/';
const keyOf = t => sql(`SELECT api_key FROM xf_api_key WHERE title='${t}'`);
const idOf = t => sql(`SELECT api_key_id FROM xf_api_key WHERE title='${t}'`);
const call = async (method, route, key, body) => {
  const headers = key ? { 'XF-Api-Key': key } : {};
  if (body) headers['Content-Type'] = 'application/json';
  const r = await fetch(api + route, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const text = await r.text();
  let json = null;
  try { json = JSON.parse(text); } catch (e) {}
  return { status: r.status, json, code: json && json.errors ? json.errors[0].code : null };
};
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const A = keyOf('CraftLink test A');
  let r;

  r = await call('GET', 'handshake', null);
  check('no key is refused', r.code, 'no_api_key_in_request');
  r = await call('GET', 'handshake', keyOf('CraftLink test no scope'));
  check('a key without the scope is refused', [r.status, r.code], [403, 'missing_scope']);
  r = await call('GET', 'handshake', A);
  check('the handshake names the API version, add-on version and key', [r.status, r.json],
    [200, { api_version: 1, addon_version: '0.1.0', server_name: 'CraftLink test A' }]);

  // A private forum: guests may not view. The game server must still get through.
  sql("UPDATE xf_permission_entry SET permission_value='unset' WHERE user_group_id=1 AND permission_group_id='general' AND permission_id='view'");
  php('rebuild.php');
  r = await call('GET', 'handshake', A);
  check('a private forum still answers the game server', r.status, 200);
  sql("UPDATE xf_permission_entry SET permission_value='allow' WHERE user_group_id=1 AND permission_group_id='general' AND permission_id='view'");
  php('rebuild.php');
  php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::setOption', 'boardActive', '0');
  r = await call('GET', 'handshake', A);
  check('a closed board still answers the game server', r.status, 200);
  php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::setOption', 'boardActive', '1');

  const before = Math.floor(Date.now() / 1000);
  r = await call('POST', 'link-codes', A, { uuid: NOTCH, name: 'Notch' });
  check('a link code is issued', r.status, 200);
  check('the url points at the link page', /\/craftlink\/link\/[0-9a-f]{32}\/$/.test(r.json.url), true);
  check('the code lasts 10 minutes', Math.abs(r.json.expires_at - (before + 600)) <= 5, true);
  check('the code remembers the key that asked', sql(`SELECT api_key_id FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${NOTCH}'`), idOf('CraftLink test A'));
  const firstCode = sql(`SELECT code FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${NOTCH}'`);

  r = await call('POST', 'link-codes', A, { uuid: NOTCH.replace(/-/g, '').toUpperCase(), name: 'Notch' });
  check('an unhyphenated upper-case uuid is accepted', r.status, 200);
  check('a new code replaces the old one', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${NOTCH}'`), '1');
  check('the code changed', sql(`SELECT code FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${NOTCH}'`) !== firstCode, true);

  r = await call('POST', 'link-codes', A, { uuid: 'nope', name: 'Notch' });
  check('an invalid uuid is refused', [r.status, r.code], [400, 'craftlink_invalid_uuid']);
  r = await call('POST', 'link-codes', A, { uuid: NOTCH, name: 'a name with spaces' });
  check('an invalid name is refused', [r.status, r.code], [400, 'craftlink_invalid_name']);
  r = await call('POST', 'link-codes', A, { uuid: '00000000-0000-0000-0009-01f64f2a1b3c', name: '.Steve' });
  check('a Floodgate name with its prefix is accepted', r.status, 200);
  r = await call('POST', 'link-codes', A, { uuid: NOTCH, name: '..Steve' });
  check('only one prefix character is allowed', [r.status, r.code], [400, 'craftlink_invalid_name']);

  sql(`INSERT INTO xf_mcn_craftlink_link (user_id, minecraft_uuid, minecraft_name, link_date) SELECT user_id, '${NOTCH}', 'Notch', UNIX_TIMESTAMP() FROM xf_user WHERE username='cl_player'`);
  r = await call('POST', 'link-codes', A, { uuid: NOTCH, name: 'Notch' });
  check('an already linked account is a conflict naming the forum user', [r.status, r.code, r.json.errors[0].params],
    [409, 'craftlink_already_linked', { forum_username: 'cl_player' }]);
  done();
})().catch(e => { console.error(e); process.exit(2); });
```

- [ ] Run `DF=$DF node xenforo/dev/e2e/api_link_codes.js`. Expect it to FAIL: the route doesn't exist yet, so the handshake checks fail.
- [ ] Implement:
  - **`routes.xml`:** `<route route_type="api" route_prefix="craftlink" controller="MinecraftCitiesNetwork\craftlink:CraftLink"/>`.
  - **`CraftLink::preDispatchController`:** `$this->assertApiScope('craftlink:server');`.
  - **Overrides:** override `assertViewingPermissions($action)` and `assertBoardActive($action)` as empty methods, with a comment. A guest key acts as the guest user, so without this a private forum (guests can't view) or a closed board would cut every game server off. These endpoints show no forum content, and the scope check is their authorisation. `Jobs` (Task 14) does the same.
  - **`actionGetHandshake`:** `apiResult(['api_version' => 1, 'addon_version' => <the installed add-on's version_string, from \XF::em()->find('XF:AddOn', 'MinecraftCitiesNetwork/craftlink')>, 'server_name' => \XF::apiKey()->title])`.
  - **`actionPostLinkCodes`:**
    1. Filter `uuid` and `name` as strings, normalise them with `MinecraftId`, and return a 400 `apiError` with `craftlink_invalid_uuid` or `craftlink_invalid_name` when invalid.
    2. If a `Link` with that UUID exists, return `apiError(phrase, 'craftlink_already_linked', ['forum_username' => $link->User->username], 409)`.
    3. Otherwise, in one transaction, delete any code for the UUID, then insert a `LinkCode`:
       - `code` = `bin2hex(random_bytes(16))`
       - `api_key_id` = `\XF::apiKey()->api_key_id`
       - `expiry_date` = `\XF::$time + 60 * option mcnCraftlinkCodeLifetime`
    4. Return `['url' => $this->buildLink('canonical:craftlink/link', null, ['code' => $code]), 'expires_at' => $expiry]`. The public route arrives in Task 15. Until then, build the URL as `\XF::options()->boardUrl . '/index.php?craftlink/link/' . $code . '/'` and replace it in Task 15.
  - **Entities:**
    - `Link`: primary key `user_id`, with relation `User`.
    - `LinkCode`: primary key `code`.
  - **Phrases and codes:** the error messages are the phrases `mcn_craftlink_invalid_uuid`, `mcn_craftlink_invalid_name` and `mcn_craftlink_already_linked` ("This Minecraft account is already linked to {forum_username}."). The API error codes passed to `apiError` stay as in the contract: `craftlink_invalid_uuid`, `craftlink_invalid_name` and `craftlink_already_linked`.
- [ ] Rebuild: `python3 xenforo/build.py && cd $DF/www && php cmd.php xf-addon:rebuild MinecraftCitiesNetwork/craftlink -n && php cmd.php xf:run-jobs`.
- [ ] Run `api_link_codes.js` again. Expect PASS on all checks.
- [ ] Commit: "Add the handshake and link-code endpoints"

---

## Task 14: API: jobs, with cleanup

**Files:**
- **Create:**
  - `ADDON/Api/Controller/Jobs.php`
  - `ADDON/Repository/JobRepository.php`
  - `ADDON/Cron/CleanUp.php`, `ADDON/_data/cron.xml`
  - `xenforo/dev/e2e/api_jobs.js`
- **Modify:** `ADDON/_data/routes.xml`
- **Test:** `xenforo/dev/e2e/api_jobs.js`

**Interfaces:**
- **Route:** `<route route_type="api" route_prefix="craftlink" sub_name="jobs" format="jobs/:int<job_id>/" controller="MinecraftCitiesNetwork\craftlink:Jobs"/>`. The parameter is `:int`, not `:+int`, so `jobs/claim` matches with `job_id = 0` and action `postclaim`.
- **Actions:** `Jobs::actionPostClaim`, `actionPostComplete` and `actionPostFail`.
- **`JobRepository`:**
```php
public function queue(string $type, string $uuid, string $name, array $payload, int $targetApiKeyId = 0): int
public function claim(int $apiKeyId, int $limit, int $leaseSeconds = 60): array   // job rows now held by the key
public function complete(int $jobId, int $apiKeyId): bool
public function fail(int $jobId, int $apiKeyId, string $reason): bool
```
- **`CleanUp::run()`:** deletes expired codes, and failed jobs older than 30 days.
- **`call.php`** (from Task 13) runs the cron in the test.

- [ ] Write the failing test `api_jobs.js`. It reuses `call`, `keyOf` and `idOf` from Task 13, so move them into `lib.js` as `apiCall`, `keyOf` and `idOf` first.

```js
const { sql, php, check, done, D, E, apiCall: call, keyOf, idOf } = require('./lib');
const { execFileSync } = require('child_process');
const job = (type, target = 0, created = 'UNIX_TIMESTAMP()') => sql(`INSERT INTO xf_mcn_craftlink_job (job_type, minecraft_uuid, minecraft_name, payload, target_api_key_id, create_date) VALUES ('${type}', UUID(), 'p', '{"forum_user_id":1,"forum_username":"admin"}', ${target}, ${created}); SELECT LAST_INSERT_ID();`);
const ids = r => r.json.jobs.map(j => j.id).sort((a, b) => a - b);

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const A = keyOf('CraftLink test A'), B = keyOf('CraftLink test B');
  const aId = idOf('CraftLink test A'), bId = idOf('CraftLink test B');
  const any = +job('linked'), forB = +job('linked', bId), forA = +job('unlinked', aId);
  let r;

  r = await call('POST', 'jobs/claim', A, { limit: 20 });
  check('A gets untargeted jobs and its own, not B\'s', [r.status, ids(r)], [200, [any, forA]]);
  check('the lease is 60 seconds', r.json.lease_seconds, 60);
  check('a job has the contract shape', Object.keys(r.json.jobs[0]).sort(), ['id', 'name', 'payload', 'type', 'uuid']);
  check('the payload is an object', r.json.jobs[0].payload, { forum_user_id: 1, forum_username: 'admin' });
  check('A now holds them', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_job WHERE claimed_by=${aId} AND claimed_until > UNIX_TIMESTAMP() + 50`), '2');

  r = await call('POST', 'jobs/claim', B, { limit: 20 });
  check('B gets only its own job while A holds the rest', ids(r), [forB]);

  r = await call('POST', `jobs/${any}/complete`, A);
  check('completing deletes the job', [r.status, r.json, sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_job WHERE job_id=${any}`)], [200, { success: true }, '0']);
  r = await call('POST', `jobs/${forA}/complete`, B);
  check('a job another key holds cannot be completed', [r.status, r.code], [404, 'craftlink_job_not_held']);

  r = await call('POST', `jobs/${forA}/fail`, A, { reason: 'boom' });
  check('failing releases the job and counts the attempt', [r.status, sql(`SELECT CONCAT(attempts, ',', claimed_until) FROM xf_mcn_craftlink_job WHERE job_id=${forA}`)], [200, '1,0']);
  r = await call('POST', 'jobs/claim', A, { limit: 20 });
  check('a released job can be claimed again', ids(r), [forA]);

  sql(`UPDATE xf_mcn_craftlink_job SET attempts=9 WHERE job_id=${forA}`);
  await call('POST', `jobs/${forA}/fail`, A, { reason: 'boom' });
  check('the tenth failure marks the job failed', sql(`SELECT failed FROM xf_mcn_craftlink_job WHERE job_id=${forA}`), '1');
  check('a failed job is logged', Number(sql("SELECT COUNT(*) FROM xf_error_log WHERE message LIKE 'CraftLink%boom%'")) >= 1, true);
  r = await call('POST', 'jobs/claim', A, { limit: 20 });
  check('a failed job is never claimed', ids(r), []);

  sql(`UPDATE xf_mcn_craftlink_job SET claimed_until=UNIX_TIMESTAMP()-1 WHERE job_id=${forB}`);
  r = await call('POST', `jobs/${forB}/complete`, B);
  check('a server may still complete a job after its lease ran out', [r.status, sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_job WHERE job_id=${forB}`)], [200, '0']);
  const forB2 = +job('linked', bId);
  sql(`UPDATE xf_mcn_craftlink_job SET claimed_by=${aId}, claimed_until=UNIX_TIMESTAMP()-1 WHERE job_id=${forB2}`);
  r = await call('POST', 'jobs/claim', B, { limit: 20 });
  check('an expired lease can be claimed again', ids(r), [forB2]);
  r = await call('POST', `jobs/${forB2}/complete`, A);
  check('the old holder cannot complete a job someone re-claimed', [r.status, r.code], [404, 'craftlink_job_not_held']);

  sql('DELETE FROM xf_mcn_craftlink_job');
  for (let i = 0; i < 60; i++) job('linked');
  r = await call('POST', 'jobs/claim', A, { limit: 999 });
  check('the limit is capped at 50', r.json.jobs.length, 50);
  r = await call('POST', 'jobs/claim', A, {});
  check('no limit claims the remaining 10 (default 20)', r.json.jobs.length, 10);

  sql('DELETE FROM xf_mcn_craftlink_job');
  for (let i = 0; i < 40; i++) job('linked');
  const [ra, rb] = await Promise.all([call('POST', 'jobs/claim', A, { limit: 50 }), call('POST', 'jobs/claim', B, { limit: 50 })]);
  const got = [...ids(ra), ...ids(rb)];
  check('two servers claiming at once share every job exactly once', [got.length, new Set(got).size], [40, 40]);

  sql("INSERT INTO xf_mcn_craftlink_link_code VALUES ('expired000000000000000000000000x', UUID(), 'p', 0, UNIX_TIMESTAMP()-1)");
  sql("INSERT INTO xf_mcn_craftlink_link_code VALUES ('live00000000000000000000000000xx', UUID(), 'p', 0, UNIX_TIMESTAMP()+600)");
  const oldFailed = +job('linked', 0, 'UNIX_TIMESTAMP()-31*86400');
  sql(`UPDATE xf_mcn_craftlink_job SET failed=1 WHERE job_id=${oldFailed}`);
  const newFailed = +job('linked');
  sql(`UPDATE xf_mcn_craftlink_job SET failed=1 WHERE job_id=${newFailed}`);
  php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Cron\\CleanUp::run');
  check('cleanup removes only expired codes', sql('SELECT code FROM xf_mcn_craftlink_link_code'), 'live00000000000000000000000000xx');
  check('cleanup removes only failed jobs older than 30 days', sql(`SELECT job_id FROM xf_mcn_craftlink_job WHERE failed=1 ORDER BY job_id`), String(newFailed));
  done();
})().catch(e => { console.error(e); process.exit(2); });
```

- [ ] Run `DF=$DF node xenforo/dev/e2e/api_jobs.js`. Expect it to FAIL: the `jobs` route doesn't exist.
- [ ] Implement:
  - **`JobRepository::claim`:**
    1. Select candidate ids: `SELECT job_id FROM xf_mcn_craftlink_job WHERE failed = 0 AND claimed_until < ? AND target_api_key_id IN (0, ?) ORDER BY job_id LIMIT ?`.
    2. For each id, run `$db->update('xf_mcn_craftlink_job', ['claimed_by' => $key, 'claimed_until' => $now + $lease], 'job_id = ? AND claimed_until < ?', [$id, $now])`. Keep the job only when it returns 1. This single conditional update is what stops two servers holding one job.
    3. Return the kept rows.
  - **`complete`:** `DELETE ... WHERE job_id = ? AND claimed_by = ?`. It returns whether a row was deleted. The lease isn't checked: a server that finishes after its lease ran out may still complete the job, as long as no other server has claimed it since. Claiming overwrites `claimed_by`, so a job another server re-claimed returns 404.
  - **`fail`:**
    1. Update `attempts = attempts + 1, claimed_until = 0` where `job_id = ? AND claimed_by = ?`.
    2. If `attempts >= 10` afterwards, set `failed = 1` and call `\XF::logError("CraftLink job {id} ({type}) failed 10 times: {reason}")`.
  - **`Jobs` controller:**
    - **Scope:** `assertApiScope('craftlink:server')`.
    - **Claim:** clamp `limit` to 1–50, with 20 when it is absent or 0. Return `jobs` with `id`, `type`, `uuid`, `name` and `payload` (the payload as `json_decode(..., true)`, cast to an object so it encodes as `{}`), plus `lease_seconds: 60`.
    - **Complete and fail:** return 404 `craftlink_job_not_held` when the repository returns false, otherwise `apiSuccess()`.
  - **`CleanUp::run()`:** the two deletes.
  - **`cron.xml`:** the entry `mcnCraftlinkCleanUp`, run hourly at minute 17.
- [ ] Rebuild as in Task 13, then run `api_jobs.js` again. Expect PASS on all checks.
- [ ] Commit: "Add the job queue endpoints and cleanup"

---

## Task 15: The link page

**Files:**
- **Create:**
  - `ADDON/Pub/Controller/Link.php`
  - `ADDON/Service/Linker.php`
  - `xenforo/dev/templates/public/mcn_craftlink_link_confirm.html`
  - `xenforo/dev/e2e/browser.js` (copied unchanged from SelfServiceAPI)
  - `xenforo/dev/e2e/link_page.js`
- **Modify:** `xenforo/dev/e2e/lib.js` (browser helpers)
- **Modify:**
  - `ADDON/_data/routes.xml`
  - `ADDON/Api/Controller/CraftLink.php` (build the link URL through the route)
  - `xenforo/dev/phrases.json`
- **Test:** `xenforo/dev/e2e/link_page.js`

**Interfaces:**
- **Public route:** `<route route_type="public" route_prefix="craftlink" sub_name="link" format="link/:str<code>/" controller="MinecraftCitiesNetwork\craftlink:Link"/>`, giving the actions `index` (the confirm page) and `confirm` (POST).
- **`Linker` service:**
```php
public function link(\XF\Entity\User $user, string $uuid, string $name, int $originApiKeyId): \MinecraftCitiesNetwork\craftlink\Entity\Link
public function unlink(\XF\Entity\User $user): void
```
  - Both queue their job inside the same transaction as the change.
  - `unlink` queues `unlinked` with target 0.
  - `link` queues `linked` with target `$originApiKeyId`, where 0 means any server.
  - Both payloads are `forum_user_id` and `forum_username`.

- [ ] Add the browser helpers to `lib.js`, and add them to its `module.exports`:

```js
const launch = require('./browser');
const pub = 'http://127.0.0.1:8099/index.php?';
const acp = 'http://127.0.0.1:8099/admin.php?';
const userId = name => sql(`SELECT user_id FROM xf_user WHERE username='${name}'`);
const phrase = title => sql(`SELECT phrase_text FROM xf_phrase WHERE language_id=0 AND title='${title}'`);
const errorLogCount = () => Number(sql('SELECT COUNT(*) FROM xf_error_log'));
const text = async page => (await page.textContent('body')).replace(/\s+/g, ' ');
const openPage = async browser => {
  const page = await browser.newPage({ viewport: { width: 1280, height: 900 } });
  page.errors = [];
  page.on('pageerror', e => page.errors.push(e.message));
  return page;
};
const submitLogin = async page => Promise.all([page.waitForNavigation(), page.press('input[name=password]', 'Enter')]);
const login = async (page, user) => {
  await page.goto(pub + 'login/');
  await page.fill('.p-body input[name=login]', user);
  await page.fill('.p-body input[name=password]', 'devforum-local');
  await submitLogin(page);
};
const acpLogin = async page => {
  await page.goto(acp);
  await page.fill('input[name=login]', 'admin');
  await page.fill('input[name=password]', 'devforum-local');
  await submitLogin(page);
};
// Every width the workspace asks for, a full-width view, and dark mode. Look at each file afterwards.
const shots = async (page, name, url, username) => {
  const shot = async tag => page.screenshot({ path: `${D}/shots/${name}_${tag}.png`, fullPage: true });
  for (const width of [1280, 1600, 1920, 2560, 390]) {
    await page.setViewportSize({ width, height: 900 });
    await page.goto(url);
    await shot(width);
  }
  await page.setViewportSize({ width: 2560, height: 900 });
  await page.goto(url);
  // Same effect as turning the forum's width limit off.
  await page.addStyleTag({ content: '[class$="-inner"]{max-width:none !important}' });
  await shot('fullwidth');
  sql(`UPDATE xf_user SET style_variation='alternate' WHERE username='${username}'`);
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto(url);
  await shot('dark');
  sql(`UPDATE xf_user SET style_variation='' WHERE username='${username}'`);
};
```

- [ ] Write the failing test `link_page.js`:

```js
// The link page: log in, confirm, and every way a link can be refused.
const crypto = require('crypto');
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, launch, openPage, pub, userId, phrase, errorLogCount, text, shots } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const JEB = '853c80ef-3c37-49fd-aa49-938b674adae6';
const keyA = () => sql("SELECT api_key_id FROM xf_api_key WHERE title='CraftLink test A'");
const newCode = (uuid, name, expires = 'UNIX_TIMESTAMP()+600') => {
  const code = crypto.randomBytes(16).toString('hex');
  sql(`DELETE FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${uuid}'`);
  sql(`INSERT INTO xf_mcn_craftlink_link_code VALUES ('${code}', '${uuid}', '${name}', ${keyA()}, ${expires})`);
  return code;
};
const linkUrl = code => `${pub}craftlink/link/${code}/`;
const shows = async (page, title) => (await text(page)).includes(phrase(title));
const confirm = page => Promise.all([page.waitForNavigation(), page.click('.p-body button[type=submit]')]);
const setLinkPermission = value => {
  sql(`UPDATE xf_permission_entry SET permission_value='${value}' WHERE user_group_id=2 AND permission_group_id='mcnCraftlink' AND permission_id='link'`);
  php('rebuild.php');
};

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const page = await openPage(browser);
    let code = newCode(NOTCH, 'Notch');

    await page.goto(linkUrl(code));
    check('a logged-out visitor is asked to log in', await page.locator('.p-body input[name=password]').count(), 1);
    await page.fill('.p-body input[name=login]', 'cl_player');
    await page.fill('.p-body input[name=password]', 'devforum-local');
    await Promise.all([page.waitForNavigation(), page.press('.p-body input[name=password]', 'Enter')]);
    check('after logging in the player is back on the link page', page.url().includes(`craftlink/link/${code}/`), true);
    check('the page names the Minecraft account', (await text(page)).includes('Notch'), true);
    await shots(page, 'link_confirm', linkUrl(code), 'cl_player');

    await confirm(page);
    const player = userId('cl_player');
    check('the link is saved', sql('SELECT CONCAT(user_id, \',\', minecraft_uuid, \',\', minecraft_name) FROM xf_mcn_craftlink_link'), `${player},${NOTCH},Notch`);
    check('the code is used up', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link_code WHERE code='${code}'`), '0');
    check('one linked job is queued for the server that made the code',
      sql('SELECT CONCAT(job_type, \',\', target_api_key_id, \',\', minecraft_uuid) FROM xf_mcn_craftlink_job'), `linked,${keyA()},${NOTCH}`);
    check('the job carries the forum account', JSON.parse(sql('SELECT payload FROM xf_mcn_craftlink_job')),
      { forum_user_id: Number(player), forum_username: 'cl_player' });
    check('the player sees that it worked', await shows(page, 'mcn_craftlink_linked_message'), true);

    await page.goto(linkUrl(newCode(JEB, 'jeb_', 'UNIX_TIMESTAMP()-1')));
    check('an expired code is refused', await shows(page, 'mcn_craftlink_code_invalid'), true);
    await page.goto(linkUrl('0'.repeat(32)));
    check('an unknown code is refused', await shows(page, 'mcn_craftlink_code_invalid'), true);
    await page.goto(linkUrl(newCode(JEB, 'jeb_')));
    check('a forum account that is already linked is refused', await shows(page, 'mcn_craftlink_already_linked_you'), true);

    sql('DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_job');
    await page.goto(linkUrl(newCode(JEB, 'jeb_')));
    // Someone else links the same Minecraft account while this page is open.
    sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${userId('cl_other')}, '${JEB}', 'jeb_', UNIX_TIMESTAMP())`);
    await confirm(page);
    check('a Minecraft account linked elsewhere meanwhile is refused', await shows(page, 'mcn_craftlink_already_linked_other'), true);
    check('nothing is queued for a refused link', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_job'), '0');

    setLinkPermission('unset');
    try {
      await page.goto(linkUrl(newCode(NOTCH, 'Notch')));
      check('a member without the link permission is refused', await shows(page, 'do_not_have_permission'), true);
    } finally {
      setLinkPermission('allow');
    }

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
```

- [ ] Run `DF=$DF node xenforo/dev/e2e/link_page.js`. Expect it to FAIL: the public route doesn't exist.
- [ ] Implement:
  - **`Link::preDispatchController`:**
    1. `assertRegistrationRequired()`
    2. `assertPermission`: `\XF::visitor()->hasPermission('mcnCraftlink', 'link')` or `noPermission()`
  - **`actionIndex`:**
    1. Find the code. If it is missing or `expiry_date < \XF::$time`, return `error(phrase mcn_craftlink_code_invalid)`.
    2. If the visitor already has a `Link`, return `error(mcn_craftlink_already_linked_you)`.
    3. If the UUID is already linked, return `error(mcn_craftlink_already_linked_other)`.
    4. Otherwise show `mcn_craftlink_link_confirm`: one sentence and one button, per the workspace's simple-UI rule.
  - **`actionConfirm`:** requires POST and repeats the same checks. Then, in one transaction, call `Linker::link(visitor, code->uuid, code->name, code->api_key_id)` and delete the code. Return `redirect(buildLink('account/minecraft'), phrase mcn_craftlink_linked_message)`.
    - The account page arrives in Task 16. Until then, redirect to `index` and replace the target in Task 16.
  - **Link URL:** in `CraftLink::actionPostLinkCodes`, build the URL with `\XF::app()->router('public')->buildLink('canonical:craftlink/link', null, ['code' => $code])`.
  - **Template:** the page title "Link your Minecraft account". The body is "Link Minecraft account **{name}** to **{username}**?" with a primary button "Link account", posting to `craftlink/link/<code>/confirm`. Use a plain form (`ajax="false"`), so a refusal shows as a full error page, which is what the test waits for.
  - **Phrases:** `mcn_craftlink_code_invalid` ("This link has expired or was already used. Type /link in game for a new one."), `mcn_craftlink_already_linked_you` ("Your forum account is already linked to a Minecraft account."), `mcn_craftlink_already_linked_other` ("That Minecraft account is already linked to another forum account.") and `mcn_craftlink_linked_message` ("Your Minecraft account is linked.").
- [ ] Rebuild, then run `link_page.js`. Expect PASS on all checks. Also run `api_link_codes.js` again and expect PASS, since the URL is now built by the router.
- [ ] Take screenshots of the confirm page at widths 1280, 1600, 1920 and 2560, full width, and 390 (phone). Take another with the user's `style_variation` set to `alternate` (dark). Look at each one before moving on, as the workspace rule requires.
- [ ] Commit: "Add the link confirmation page"

---

## Task 16: Account page and ACP user editor

**Files:**
- **Create:**
  - `ADDON/Pub/Controller/Account.php`
  - `ADDON/XF/Entity/User.php`
  - `ADDON/XF/Admin/Controller/UserController.php`
  - `ADDON/_data/class_extensions.xml`, `ADDON/_data/template_modifications.xml`
  - `xenforo/dev/templates/public/mcn_craftlink_account.html`
  - `xenforo/dev/e2e/account.js`, `xenforo/dev/e2e/acp.js`
- **Modify:**
  - `ADDON/_data/routes.xml`
  - `ADDON/Pub/Controller/Link.php` (the redirect target)
- **Test:** `xenforo/dev/e2e/account.js`, `xenforo/dev/e2e/acp.js`

**Interfaces:**
- **Route:** `<route route_type="public" route_prefix="account" sub_name="minecraft" format="minecraft/" controller="MinecraftCitiesNetwork\craftlink:Account" context="account"/>`, giving the actions `index` and `unlink`.
- **User relation:** `XF\Entity\User` gains the relation `CraftLink` (`TO_ONE`, entity `MinecraftCitiesNetwork\craftlink:Link`, keyed by `user_id`).
- **ACP fields:** `XF\Admin\Controller\UserController::userSaveProcess` reads `mcn_craftlink_uuid` and `mcn_craftlink_name`.

- [ ] Write the failing test `account.js`:

```js
// The account page: shows the link, and lets a member unlink when the option allows it.
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, launch, openPage, login, pub, userId, phrase, errorLogCount, text, shots } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const setAllowUnlink = value => php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::setOption', 'mcnCraftlinkAllowUnlink', value);
const linkPlayer = () => sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${userId('cl_player')}, '${NOTCH}', 'Notch', UNIX_TIMESTAMP())`);
const page_ = `${pub}account/minecraft/`;

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const page = await openPage(browser);
    await login(page, 'cl_player');

    await page.goto(page_);
    check('an unlinked member is told how to link', (await text(page)).includes(phrase('mcn_craftlink_not_linked')), true);
    check('the account menu links to the page', await page.locator('.p-body a[href*="account/minecraft"]').count() > 0, true);

    linkPlayer();
    await page.goto(page_);
    check('a linked member sees their Minecraft name', (await text(page)).includes('Notch'), true);
    check('the Unlink button is shown', await page.locator('.p-body a[href*="account/minecraft/unlink"]').count(), 1);
    await shots(page, 'account', page_, 'cl_player');

    await page.goto(`${page_}unlink`);
    await Promise.all([page.waitForNavigation(), page.click('.p-body button[type=submit]')]);
    check('unlinking removes the link', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_link'), '0');
    check('unlinking queues one unlinked job for any server',
      sql('SELECT CONCAT(job_type, \',\', target_api_key_id, \',\', minecraft_uuid) FROM xf_mcn_craftlink_job'), `unlinked,0,${NOTCH}`);

    linkPlayer();
    setAllowUnlink('0');
    try {
      await page.goto(page_);
      check('no Unlink button when unlinking is off', await page.locator('.p-body a[href*="account/minecraft/unlink"]').count(), 0);
      const token = await page.getAttribute('html', 'data-csrf');
      const r = await page.request.post(`${page_}unlink`, { form: { _xfToken: token } });
      check('a direct unlink request is refused when unlinking is off', r.status(), 403);
      check('the link is kept', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_link'), '1');
    } finally {
      setAllowUnlink('1');
    }

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
```

- [ ] Write the failing test `acp.js`:

```js
// The ACP user editor's Minecraft tab: link, unlink, and validation.
const { execFileSync } = require('child_process');
const { sql, check, done, D, E, launch, openPage, acpLogin, acp, userId, phrase, errorLogCount, text } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const JEB = '853c80ef-3c37-49fd-aa49-938b674adae6';
const jobs = () => sql('SELECT GROUP_CONCAT(CONCAT(job_type, \',\', target_api_key_id) ORDER BY job_id SEPARATOR \' | \') FROM xf_mcn_craftlink_job');

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const errorsBefore = errorLogCount();
  const other = userId('cl_other');
  const browser = await launch();
  try {
    const page = await openPage(browser);
    await acpLogin(page);
    const edit = async () => {
      await page.goto(`${acp}users/${other}/edit`);
      await page.click('a.tabs-tab[aria-controls="mcn-craftlink"]');
    };
    const save = async (uuid, name) => {
      await edit();
      await page.fill('input[name=mcn_craftlink_uuid]', uuid);
      await page.fill('input[name=mcn_craftlink_name]', name);
      await page.click('.formSubmitRow button[type=submit]');
      await page.waitForLoadState('networkidle');
    };

    await edit();
    check('the Minecraft tab exists', await page.locator('input[name=mcn_craftlink_uuid]').count(), 1);

    await save(JEB, 'jeb_');
    check('saving links the account', sql(`SELECT CONCAT(minecraft_uuid, ',', minecraft_name) FROM xf_mcn_craftlink_link WHERE user_id=${other}`), `${JEB},jeb_`);
    check('an admin link queues a linked job for any server', jobs(), 'linked,0');

    await save(JEB, 'jeb_');
    check('saving the same values queues nothing', jobs(), 'linked,0');

    await save('', '');
    check('clearing both fields unlinks', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link WHERE user_id=${other}`), '0');
    check('unlinking queues an unlinked job', jobs(), 'linked,0 | unlinked,0');

    await save('nope', 'jeb_');
    check('an invalid UUID is refused', (await text(page)).includes(phrase('mcn_craftlink_invalid_uuid')), true);
    check('nothing changed after the invalid UUID', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link WHERE user_id=${other}`), '0');

    sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${userId('cl_player')}, '${NOTCH}', 'Notch', UNIX_TIMESTAMP())`);
    await save(NOTCH, 'Notch');
    check('a UUID linked to someone else is refused', (await text(page)).includes(phrase('mcn_craftlink_already_linked_other')), true);
    check('no job was queued for refused saves', jobs(), 'linked,0 | unlinked,0');

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
```

- [ ] Run both. Expect them to FAIL: the route, tab and relation don't exist.
- [ ] Implement:
  - **`Account` controller:**
    - `preDispatchController` calls `assertRegistrationRequired()`.
    - `actionIndex` renders `mcn_craftlink_account`, wrapped with `account_wrapper` and `pageSelected = 'mcn_craftlink_minecraft'`, following SelfServiceAPI's `wrapView`. When not linked it shows `mcn_craftlink_not_linked` ("Not linked. Type /link in game to link your account."). When linked it shows the name and link date on one row, with the Unlink link in that row's empty space when the option is on.
    - `actionUnlink` is a confirm page on GET and calls `Linker::unlink` on POST. It refuses with `noPermission()` when the option is off.
  - **`template_modifications.xml`:**
    - On `account_wrapper`, insert the "Minecraft account" link with `str_replace` before the `account/following` link, as SelfServiceAPI does.
    - Do the same on `account_visitor_menu`.
    - On admin `user_edit`:
      - add a tab at `<!--[XF:tabs:end]-->`, inside `<xf:if is="$user.user_id">`, with `id` and `aria-controls` set to `mcn-craftlink` (the test finds it by that)
      - add its pane at `<!--[XF:tab_panes:end]-->`
      - the pane holds two text rows, `mcn_craftlink_uuid` and `mcn_craftlink_name`, prefilled from `$user.CraftLink`
  - **`UserController::userSaveProcess`:**
    1. Call `$form = parent::userSaveProcess($user)`.
    2. If the user exists, read both fields. In `$form->validate(...)`, check the values with `MinecraftId` (both empty means unlink) and that the UUID isn't linked to another user.
    3. In `$form->complete(...)`, call `Linker::link($user, uuid, name, 0)`, or `unlink`, only when the values differ from the current link.
    4. Return `$form`.
  - **`Link::actionConfirm`:** now redirects to `account/minecraft`.
- [ ] Rebuild, then run `account.js` and `acp.js`. Expect PASS on all checks. Run `link_page.js` again and expect PASS. Look at the screenshots.
- [ ] Commit: "Add the account page and ACP linking"

---

## Task 17: Contract conformance check

**Files:**
- **Create:** `xenforo/dev/e2e/contract.js`
- **Test:** `xenforo/dev/e2e/contract.js`

**Interfaces:** none new.

- [ ] Write the test. It compares the *shape* of every real response with its sample, recursively: the same keys, and the same JSON type per key. Values aren't compared.

```js
// Fails when a real API response drifts from contract/v1. Compares key sets and JSON types, not values.
const fs = require('fs');
const path = require('path');
const { sql, check, done, D, E, apiCall: call, keyOf } = require('./lib');
const { execFileSync } = require('child_process');
const sample = n => JSON.parse(fs.readFileSync(path.resolve(E, '../../../contract/v1', n), 'utf8'));
const shape = v => Array.isArray(v) ? (v.length ? [shape(v[0])] : []) : v && typeof v === 'object'
  ? Object.fromEntries(Object.keys(v).sort().map(k => [k, shape(v[k])])) : typeof v;
const same = (n, real, file) => check(n, shape(real), shape(sample(file)));

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const A = keyOf('CraftLink test A');
  const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
  same('handshake', (await call('GET', 'handshake', A)).json, 'handshake.response.json');
  same('link code', (await call('POST', 'link-codes', A, sample('link-codes.request.json'))).json, 'link-codes.response.json');
  sql(`INSERT INTO xf_mcn_craftlink_link (user_id, minecraft_uuid, minecraft_name, link_date) SELECT user_id, '${NOTCH}', 'Notch', 0 FROM xf_user WHERE username='cl_player'`);
  same('already linked', (await call('POST', 'link-codes', A, sample('link-codes.request.json'))).json, 'link-codes.already-linked.response.json');
  same('empty claim', (await call('POST', 'jobs/claim', A, sample('jobs-claim.request.json'))).json, 'jobs-claim.empty.response.json');
  sql(`INSERT INTO xf_mcn_craftlink_job (job_type, minecraft_uuid, minecraft_name, payload, create_date) VALUES ('linked', '${NOTCH}', 'Notch', '{"forum_user_id":3,"forum_username":"Steve"}', 0)`);
  const claimed = (await call('POST', 'jobs/claim', A, sample('jobs-claim.request.json'))).json;
  same('claim', claimed, 'jobs-claim.response.json');
  const id = claimed.jobs[0].id;
  same('fail', (await call('POST', `jobs/${id}/fail`, A, sample('job-fail.request.json'))).json, 'job-fail.response.json');
  await call('POST', 'jobs/claim', A, sample('jobs-claim.request.json'));
  same('complete', (await call('POST', `jobs/${id}/complete`, A)).json, 'job-complete.response.json');
  same('missing scope', (await call('GET', 'handshake', keyOf('CraftLink test no scope'))).json, 'error.missing-scope.response.json');
  done();
})().catch(e => { console.error(e); process.exit(2); });
```

- [ ] Run `DF=$DF node xenforo/dev/e2e/contract.js`. The endpoints exist by now, so this test can pass straight away. That doesn't break the test-first rule, because it guards future drift. To prove it detects drift:
  1. Temporarily change one key in `contract/v1/handshake.response.json` (`server_name` → `server`).
  2. Run it. Expect FAIL on `handshake`.
  3. Revert the change.
  4. Run it again. Expect PASS on all 8 checks.
  - If a real response differs from a sample, decide with the user which is right before changing either.
- [ ] Commit: "Check the API against the contract"

---

## Task 18: Import from the old add-on

**Files:**
- **Create:**
  - `ADDON/Admin/Controller/Import.php`
  - `ADDON/Job/ImportLinks.php`
  - `ADDON/Service/LinkImporter.php`
  - `xenforo/dev/templates/admin/mcn_craftlink_import.html`
  - `ADDON/_data/admin_navigation.xml`
  - `xenforo/dev/e2e/import.js`
- **Modify:** `ADDON/_data/routes.xml`, `xenforo/dev/phrases.json`
- **Test:** `xenforo/dev/e2e/import.js`

**Interfaces:**
- **Admin route:** `craftlink-import` → `MinecraftCitiesNetwork\craftlink:Import`, with actions `index` and `run`.
- **`LinkImporter`:**
```php
public function importBatch(int $afterUserId, int $limit): array  // ['last_user_id' => int, 'done' => bool]
public function report(): array   // ['imported' => int, 'already' => int, 'problems' => list of ['user_id','username','value','reason']]
```
- **Report storage:** the data registry key `mcnCraftlinkImport`.

- [ ] The import only reads two columns on `xf_user`, so the test recreates them as a fixture instead of installing the old add-on. Installing it would need its third-party `vendor/` folder, and would touch a forum other add-ons share. The fixture matches the old add-on's final schema: `varchar(36)` and `varchar(16)`, both defaulting to `''`.
- [ ] Write the failing test `import.js`:

```js
// The import from the old add-on, against a fixture of its two xf_user columns.
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, launch, openPage, acpLogin, acp, userId, phrase, errorLogCount, text } = require('./lib');
const U = { ok: 'aaaaaaaa-0000-4000-8000-000000000001', flat: 'AAAAAAAA000040008000000000000002',
  dup: 'aaaaaaaa-0000-4000-8000-000000000003', taken: 'aaaaaaaa-0000-4000-8000-000000000004',
  noname: 'aaaaaaaa-0000-4000-8000-000000000005' };
const PEOPLE = [['cl_imp_ok', U.ok, 'Alpha'], ['cl_imp_flat', U.flat, 'Bravo'], ['cl_imp_bad', 'not-a-uuid', 'Charlie'],
  ['cl_imp_dup1', U.dup, 'Delta'], ['cl_imp_dup2', U.dup, 'Delta'], ['cl_imp_taken', U.taken, 'Echo'],
  ['cl_imp_noname', U.noname, ''], ['cl_imp_blank', '', '']];
const hasColumns = () => sql("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='xf' AND table_name='xf_user' AND column_name='ncms_uuid'") === '1';
const addFixture = () => sql("ALTER TABLE xf_user ADD COLUMN ncms_uuid varchar(36) NOT NULL DEFAULT '', ADD COLUMN ncms_username varchar(16) NOT NULL DEFAULT ''");
const dropFixture = () => { if (hasColumns()) sql('ALTER TABLE xf_user DROP COLUMN ncms_uuid, DROP COLUMN ncms_username'); };
const oldData = () => sql("SELECT GROUP_CONCAT(CONCAT(user_id, ':', ncms_uuid, ':', ncms_username) ORDER BY user_id) FROM xf_user WHERE ncms_uuid <> ''");
const links = () => sql("SELECT GROUP_CONCAT(CONCAT(u.username, ':', l.minecraft_uuid, ':', l.minecraft_name) ORDER BY u.username) FROM xf_mcn_craftlink_link l JOIN xf_user u USING (user_id) WHERE u.username LIKE 'cl\\_imp\\_%'");
const report = () => JSON.parse(php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::importReport'));

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  dropFixture();
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const page = await openPage(browser);
    await acpLogin(page);

    await page.goto(`${acp}craftlink-import/`);
    check('with no old data the page says so', (await text(page)).includes(phrase('mcn_craftlink_import_nothing')), true);

    addFixture();
    for (const [name] of PEOPLE) php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::makeUser', name);
    for (const [name, uuid, mcName] of PEOPLE) sql(`UPDATE xf_user SET ncms_uuid='${uuid}', ncms_username='${mcName}' WHERE username='${name}'`);
    sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${userId('cl_player')}, '${U.taken}', 'Echo', UNIX_TIMESTAMP())`);
    const before = oldData();

    const runImport = async () => {
      await page.goto(`${acp}craftlink-import/`);
      await Promise.all([page.waitForNavigation(), page.click('.p-body button[type=submit]')]);
      // The job runner's own URL names this page in _xfRedirect, so match the final page exactly.
      await page.waitForURL(/admin\.php\?craftlink-import\/?$/, { timeout: 60000 });
    };

    await runImport();
    check('valid links are imported, normalised, with a blank name shown as the UUID', links(), [
      `cl_imp_flat:aaaaaaaa-0000-4000-8000-000000000002:Bravo`,
      `cl_imp_noname:${U.noname}:${U.noname}`,
      `cl_imp_ok:${U.ok}:Alpha`].join(','));
    const first = report();
    check('the report counts imports', [first.imported, first.already], [3, 0]);
    check('the report lists each problem with its reason',
      first.problems.map(p => `${p.username}:${p.reason}`).sort(),
      ['cl_imp_bad:invalid', 'cl_imp_dup1:duplicate', 'cl_imp_dup2:duplicate', 'cl_imp_taken:linked_to_other']);
    check('the page shows the problems', (await text(page)).includes('cl_imp_dup2'), true);
    check('imported links run no on-link commands', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_job'), '0');
    check('the old data is untouched', oldData(), before);

    await runImport();
    const second = report();
    check('a second run imports nothing new', [second.imported, second.already, second.problems.length], [0, 3, 4]);
    check('a second run changes no links', links().split(',').length, 3);
    check('the old data is still untouched', oldData(), before);

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    dropFixture();
    sql("DELETE FROM xf_mcn_craftlink_link WHERE user_id IN (SELECT user_id FROM xf_user WHERE username LIKE 'cl\\_imp\\_%')");
    for (const [name] of PEOPLE) php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::deleteUser', name);
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
```

- [ ] Add test helpers to `xenforo/dev/e2e/Dev.php`:
  - `makeUser($name)`: creates the user with `setupBaseUser`, group 2, valid state and password `devforum-local`, if missing.
  - `deleteUser($name)`: deletes the user through the entity, if present.
  - `importReport()`: prints `json_encode(\XF::registry()->get('mcnCraftlinkImport'))`.
- The problem reasons stored in the report are exactly `invalid`, `duplicate` and `linked_to_other`.
- [ ] Run `DF=$DF node xenforo/dev/e2e/import.js`. Expect it to FAIL: the route doesn't exist.
- [ ] Implement:
  - **Old data present:** `\XF::db()->getSchemaManager()->columnExists('xf_user', 'ncms_uuid')`.
  - **Navigation entry:** look for a way to hide an admin navigation entry by condition. Search `XF/addons/XF/_data/code_events.xml` and `XF\Admin\Controller\AbstractController` for an admin navigation hook.
    - If there is one, show the entry only when the column exists.
    - If there isn't, the entry is always shown under the same parent as core's import tools, and the page says `mcn_craftlink_import_nothing` when there is no old data. Record this in the spec's Known limitations and tell the user.
  - **`LinkImporter::importBatch`:**
    1. Read `user_id, username, ncms_uuid, ncms_username` where `ncms_uuid <> ''` and `user_id > ?`, ordered by id, limited to `?`.
    2. Normalise each UUID with `MinecraftId::uuid`.
    3. Find duplicates with one grouped query over the whole column (`GROUP BY LOWER(REPLACE(ncms_uuid,'-','')) HAVING COUNT(*) > 1`), so a duplicate split across batches is still caught.
    4. Insert links with the plain DB adapter (`$db->insert`), so no `Linker` jobs are queued. A blank name is stored as the UUID.
    5. Never write to the old tables or columns.
  - **`ImportLinks` job:** runs batches of 500 within `$maxRunTime`, accumulates the report and saves it to the registry when done.
  - **Page:** shows the last report (counts plus a plain list of problems) and one "Run import" button, plus one line saying not to uninstall the old add-on until every CraftLink import has run.
  - **Run:** enqueues the job with `enqueueUnique` and redirects to `tools/run-job`, following core's FileCheck pattern.
- [ ] Rebuild, then run `import.js`. Expect PASS on all checks.
- [ ] Commit: "Add the import from MineSync"

---

## Task 19: Manual end-to-end check, docs and clean install

**Files:**
- **Modify:** `README.md`, `CLAUDE.md`
- **Test:** manual steps below. This is server-only behaviour, so it is reported as manually verified, not covered.

**Interfaces:** none.

- [ ] Set up:
  1. In `plugin/`, start `./gradlew runServer` once to create `run/`, then stop it.
  2. In the dev forum ACP, create a guest API key titled `Dev server` with only `craftlink:server`.
  3. Set `run/plugins/CraftLink/config.yml` to `forum-url: http://127.0.0.1:8099` and that key.
  4. Add `on-link.commands: ['say <player> linked to <forum_user>']`.
- [ ] Run these on the server and record each result:
  1. **Start the server.** The console shows no errors, and `/craftlink status` shows "Connected … as Dev server".
  2. **`/link` as a player.** Click the link, log in as `cl_player` and confirm. Within 10 seconds the console shows the `say` line and the player gets the `link.linked` message.
  3. **`/link` again.** The reply is "already linked to cl_player".
  4. **Unlink from the account page.** No error appears on the server. A listener test plugin isn't required: check that the job row disappears from the database.
  5. **Stop the forum** (`$DF/stop.sh`). The console shows one warning, and `/craftlink status` shows the backoff. `/link` says the forum can't be reached.
  6. **Start the forum again.** The console shows one "reachable again" line.
  7. **Set a wrong `api-key` and run `/craftlink reload`.** There is one SEVERE line, and `/link` says linking is unavailable.
  8. **Restore the key and reload.** The status is connected again.
- [ ] **Clean install from the zip:**
  1. Run `python3 xenforo/build.py`.
  2. Uninstall the dev add-on and remove its link from `www/src/addons`.
  3. Install `xenforo/dist/craftlink-0.1.0.zip` through **ACP > Add-ons > Install/upgrade from archive**.
  4. Run every `dev/e2e` script.
  5. Uninstall, then run `uninstall_check.sh`. Expect `ok nothing left behind`.
  6. Restore the dev link.
- [ ] Update the docs:
  - **`README.md`:**
    - install for the plugin and the add-on
    - creating the API key (guest, the `craftlink:server` scope only)
    - the config keys
    - the changeover order from the spec, including "don't uninstall the old add-on yet"
    - commands and permissions
    - the plugin-infrastructure licence note
  - **`CLAUDE.md`:**
    - build and test commands for both halves: `./gradlew build`, each `node dev/e2e/*.js`, and `build.py`
    - the module list
    - the five-levels-up rule
    - the import test's column fixture
- [ ] Run `./gradlew build` and every e2e script one last time. Record the counts.
- [ ] Commit: "Document CraftLink and verify a clean install"
