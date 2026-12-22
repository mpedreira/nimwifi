# Security review: CI tag handling, backups, user-installed CAs

Review of 2026-12-22. What was found, what changed, and what was deliberately left alone.

## 1. Command injection through the tag in `field-build.yml` — fixed

**Risk.** The workflow builds the tag it is given: a pushed tag (any name matching `v*`, and git allows `$`, `;`, `` ` ``,
`(`, `&`, `|` and quotes in a tag name) or the `workflow_dispatch` input (free text, newlines included). The old
validation was a shell `case` with `v[0-9]*.[0-9]*.[0-9]*`, where `*` matches anything: `v1.2.3$(cmd)` or
`v1.2.3;cmd` passed. The tag was then written to `$GITHUB_OUTPUT` and pasted with `${{ steps.version.outputs.name }}`
into `run:` scripts, where the shell would execute it. In those steps the job has the signing secrets
(`FIELD_KEYSTORE_*`, `RELEASE_KEYSTORE_*`) in its environment or on disk.

**Change** (`.github/workflows/field-build.yml`):

- The first step, before the checkout, validates the **whole** tag with
  `^v(0|[1-9][0-9]{0,3})\.(0|[1-9][0-9]?)\.(0|[1-9][0-9]?)(-rc\.([1-9][0-9]?))?$`, rejects CR/LF first, then applies
  the ranges Gradle enforces (`X <= 2099`, RC number `1..98`). It never echoes the rejected value (a line starting
  with `::` would be a workflow command) and writes nothing to `$GITHUB_OUTPUT` unless the tag passed.
  What it accepts is what `AppVersions.codeOfTag` and `versionCodeOf` in `app/build.gradle.kts` understand.
  `-throughput.N` (the published 3.0.0 series) is no longer accepted: those tags are not rebuilt.
- Only two validated outputs are written (`tag`, `name`), plus the checked 40-hex commit id.
- No `${{ }}` expression is left inside a `run:` script. Values reach the shell through `env:` and are quoted.
- Values printed by `verify-apk.sh` (they come from the APK) are matched against strict patterns before use, and
  `build-info.json` is built by `jq --arg/--argjson`, not by pasting text into a heredoc.
- The checkout uses `refs/tags/<tag>`, so a branch with the same name is never built.
- The job-level `TAG` env var is gone: it carried the raw value to every step.

Permissions (`contents: read`), pinned action versions, signing, the iPerf3 check, the R8 build and the APK identity
verification are unchanged.

**Tests.** `FieldBuildWorkflowTest` runs the workflow's own validation script (taken from the YAML) against valid tags,
against shell metacharacters, spaces, tabs, CR/LF, `::` workflow commands and out-of-range numbers, and checks that
no output is written and nothing is echoed on rejection. It also fails if any `run:` script contains `${{`, if
`build-info.json` is written without `jq`, or if the raw tag is read anywhere but the validation step.
It was checked against deliberately broken workflows (unanchored pattern, echoed value, expression in a script).

**Not covered.** The workflow itself was not run on GitHub: CI only runs it on a tag or by hand, and the user asked
for no tag and no push. The shell parts were exercised locally; the YAML as a whole should get a run on the next
RC tag.

## 2. Projects in Android backups — fixed

**Risk.** `allowBackup="true"`, and the rules excluded `private-config/` and three preference files but not
`filesDir/projects/` (`ProjectRepository.PROJECTS_DIRECTORY`). Projects hold floor plans, Wi-Fi measurements with
SSID and BSSID, routes, notes and photos, so they were eligible for the cloud backup and for device-to-device transfer.

**Change.** `data_extraction_rules.xml` (`cloud-backup` and `device-transfer`, Android 12+) and `backup_rules.xml`
(Android 11 and older) now exclude `<exclude domain="file" path="projects/" />`. The path was confirmed in code:
`File(context.filesDir, "projects")`; `domain="file"` is `filesDir`. The privacy policy (in-app text, English and
Spanish, and `docs/privacy-policy.md`), `AGENTS.md` and `docs/project-backup.md` say so.

**Consequence for users.** A phone restored from an Android backup or set up by transfer comes back with no projects.
The way to move or keep one is the app's own **Back up project** copy (`docs/project-backup.md`), which the user
makes and stores where they choose.

**Tests.** `BackupRulesTest` reads both rule files and fails if `projects/` (or `private-config/`, or the preference
files) is no longer excluded in `cloud-backup`, `device-transfer` or `full-backup-content`, if an `<include>` appears,
or if the folder names in the code change without the rules.

**Not covered.** Android's real backup and restore were not run on a device. `NimWifiPrefs` holds one boolean (the
first-run notice) and is left alone.

## 3. User-installed CAs — evaluated, left as it is

`res/xml/network_security_config.xml` trusts the system CAs **and** CAs installed by the user or the MDM.

**Why it is there.** The network tests, HTTP scripts and roaming checks run against servers the user configures at
run time (imported `wiprober-config.json`): often internal hosts whose certificate comes from a corporate CA that
IT installed on the phone. Without user CAs, every such test fails with `tls_failed`. The host name is still verified
(`hostname_mismatch`), see `docs/wiprober-config.md` and `TimedHttpClientTlsTest`.

**Risk.** Anyone who can install a CA on the phone (the user, an MDM, or malware with the user's consent) can
intercept TLS of every connection of the app, not only the internal ones. What the app sends over TLS: the
configured tests and scripts (which can carry credentials, by design), the Internet speed test
(`speed.cloudflare.com`, only test traffic) and, if the user turns it on, the update check to GitHub.
The update path has a second barrier: before the installer is offered, the app checks the APK's SHA-256, package,
`versionCode` and signing certificate (`ApkInstaller`, after `UpdateHttp.downloadVerified` checked the published hash), so an intercepted download cannot install a different app;
an intercepted check could at most hide an update.

**Why it was not changed.** The destinations are chosen by the user at run time, so they cannot be listed in a
static `<domain-config>`, and pinning would break exactly the internal hosts this setting exists for. Removing user
CAs would make corporate use impossible.

**Alternative, compatible with internal endpoints (not implemented).** Make the base config system-only and give the
corporate-CA trust to the test client alone:

1. `network_security_config.xml`: `<base-config>` with `<certificates src="system" />` only. This covers the update
   check and anything else the app does by default.
2. In `TimedHttpClient` (in `ScriptRunner.kt`) and the other clients of user-configured tests, build the `SSLContext` from a `TrustManagerFactory` initialised with the
   `AndroidCAStore` keystore (it lists user CAs; that it is not narrowed by the network security config is one of the things the tests below must confirm), only for
   connections the user configured, and keep the host-name verifier.
3. Optionally an app setting "Trust CAs installed on this phone for my tests" (default on, to keep today's behaviour).

Before adopting it, these would have to pass:

- an HTTPS test and a script against a server with a certificate from a CA installed as a **user** certificate, on
  Android 11, 13 and 15 or later (`TimedHttpClientTlsTest` covers the logic with a generated CA, not the Android store);
- the same with a CA installed by an MDM (work profile) and with no user CA installed;
- host-name mismatch and expired certificate still fail;
- the speed test and the update check still work, and no longer accept a user CA;
- `ThroughputRunner`/iPerf3 are unaffected (they do not use TLS).

Until those run on devices, the current behaviour stays. The lint suppression `AcceptsUserCertificates` in that file
is the visible marker of this decision.
