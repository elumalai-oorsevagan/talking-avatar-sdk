# Phase 9 Report: Packaging and documentation

The SDK can now be consumed as Maven artifacts: four libraries, a one-line umbrella artifact and a BOM.
The public API is guarded by checked-in snapshots, and an R8-minified app built **only** from the published
artifacts renders, speaks and lip-syncs on a Pixel 7. Integration, API, model-authoring and release docs
are written.

Per your answer to the download question ("No downloads"), **Dokka and the Kotlin binary-compatibility
validator weren't added**. The consequences are listed below.

## What is implemented (real, tested)

**Publishing**
- `maven-publish` is configured once in the root `build.gradle.kts` for `avatar-core`, `avatar-ui`,
  `avatar-audio`, `avatar-renderer-filament` and `talkingavatar`. It publishes the `release` variant with a
  **sources jar** (KDoc included), a POM with name, description and minSdk, and Gradle module metadata.
- Coordinates come from `gradle.properties`: `io.github.elumalai-oorsevagan:<module>:0.1.0-SNAPSHOT`.
- **`talkingavatar`** is a new umbrella AAR with no code and `api` dependencies on the four libraries.
- **`talkingavatar-bom`** is a new `java-platform` with version constraints for all five.
- `./gradlew publishAllPublicationsToLocalRepository` writes everything to `build/repo`.

**R8**
- Removed the blanket `-keep class com.google.android.filament.** { *; }` from the renderer's consumer
  rules. Filament and gltfio ship their own rules for their JNI classes, and the SDK uses no reflection
  (renderer and engine are passed as factory instances). The SDK modules now ship **no keep rules**.
- Checked with the consumer app's R8 mapping: SDK internals are obfuscated (for example
  `DefaultAvatarManager` → `s7`), and Filament's JNI-facing class names are kept by Filament's rules.

**Public API gate**
- `gradle/api-snapshot.gradle.kts` adds `apiDump` and `apiCheck` to each published library. `check` (and so
  `build`) runs `apiCheck`.
- Snapshots are checked in at `<module>/api/<module>.api`: core 364 declarations, ui 23, audio 2,
  renderer 2. The script records `public` declarations with annotations, primary-constructor
  properties, enum entries and owner type. It skips internal and private scopes, and hides the
  parameters of non-public constructors.
- Tried on purpose: adding an enum entry in a test edit made `apiCheck` fail with the `+` line.

**Consumer check (`tools/consumer-check`)**
- A standalone Gradle build whose app depends only on
  `platform("io.github.elumalai-oorsevagan:talkingavatar-bom")` + `io.github.elumalai-oorsevagan:talkingavatar` from
  `build/repo`.
- Its release build runs **minify + shrinkResources**.
- On launch the app self-tests: renderer Ready with the Wave/Greeting clips, emotion, the Wave gesture,
  and speech of the bundled WAV + visemes with lip-closure measurement. It logs `CONSUMER_CHECK PASS/FAIL`.
- `verify.sh` publishes, builds, installs, launches and waits for that result.

**Documentation**
- `documentation/SDK_INTEGRATION.md` covers:
  - requirements and Gradle setup (BOM + umbrella, or individual modules)
  - model setup, init, attach, speaking and writing a TTS provider
  - states, emotions and gestures; observing events and errors
  - the full `AvatarConfig` table, R8, size, lifecycle and debug hooks
- `documentation/API_REFERENCE.md`: a hand-written overview of every public area and SPI. It points to
  the `.api` snapshots as the authoritative list.
- `documentation/MODEL_AUTHORING.md` is the GLB + descriptor contract:
  - blendshapes (ARKit names, which ones lip sync needs, the requirement that `mouthPress*` seals the
    lips)
  - joints (rest-frame axes, rotation convention)
  - gesture clip rules: end at rest, procedural joints win, constant translations
  - framing, a model budget, and a checklist
- `documentation/RELEASE.md`: artifacts, commands, what `apiCheck` does and doesn't catch, the consumer
  check, versioning, **release blockers**, and release steps.
- `CHANGELOG.md` (new, at the repository root).
- Updated: `README.md` (status, dependency snippet, commands, doc links), `LLD.md` header, TD-09 status,
  and a note in `PROJECT_STRUCTURE.md` on how the built layout differs from the Phase 1 proposal.

## Verification

| Check | Result |
|---|---|
| `./gradlew build` (assemble, unit tests, lint, apiCheck) | ✅ success. **0 lint errors** in every module. Warnings: dependency, AGP and Gradle version notices in the libraries and the umbrella; the sample's existing i18n, `ViewConstructor` and launcher-icon warnings. |
| JVM unit tests | ✅ **136/136** (core 116, ui 7, audio 9, filament 4); no code changes this phase |
| `apiCheck`, 4 modules | ✅ matches the snapshots |
| `:avatar-ui` device tests, Pixel 7 (Android 16) | ✅ 7/7 |
| `:avatar-renderer-filament` device tests | ✅ 6/6 (re-run after the consumer-rules change; debug builds aren't minified, so this checks behaviour, not R8) |
| `:avatar-audio` device tests | ✅ 13/13 |
| `:sample-app` device tests (MVP acceptance) | ✅ 4/4 |
| `tools/consumer-check/verify.sh`, R8-minified, Pixel 7 | ✅ PASS on two runs: 303 / 313 frames, 8 closures measured, 0 missed, mean +4.4 / +12.0 ms, max 16 / 16 ms |

**Size** (minified consumer APK, universal): **24.3 MB**, of which native libraries are 23.6 MB across
4 ABIs. For arm64, filament-jni is 3.15 MB and gltfio-jni 2.84 MB. `classes.dex` is 410 KB for the whole
app, SDK included. A per-ABI install from an App Bundle adds about 6–7 MB plus the model. That's an
estimate from the per-ABI library sizes; no bundle was measured.

## Placeholders (honest status)

- **Group ID `io.github.elumalai-oorsevagan` and package `io.github.elumalaioorsevagan.talkingavatar` are placeholders** (open question 5).
- The consumer app's package is `com.example.consumer`; it's a test harness, not an example to ship.
- **The model in every check is still the procedural test head.** There's no product model and no
  `avatar-model-default` artifact. `AvatarModelSource.Default` throws "No default avatar is bundled yet".
- **The speech in every check is the synthetic tone clip**, not real TTS.

## Not done / known limitations

- **Not published anywhere public.** Only the local `build/repo`. There's no Maven Central or private
  repository target, no signing and no credentials handling. **No licence is chosen**, so the POMs have no
  `<licenses>`, `url`, `scm` or `developers`. Maven Central requires all of these (`RELEASE.md` lists the
  blockers).
- **No javadoc jar and no HTML API docs.** For Kotlin these need Dokka, which wasn't downloaded. KDoc
  reaches IDEs through the sources jars. `API_REFERENCE.md` is hand-written and can drift from KDoc; the
  `.api` snapshots can't drift.
- **`apiCheck` is source-level, not binary ABI.** It doesn't see inherited members, unannotated overrides,
  type-alias changes, string arguments (such as `AvatarJoint` keys), constant values or inline bodies. Use
  the binary-compatibility validator before 1.0.
- The two API tasks aren't configuration-cache compatible (marked so), so a `build` that runs them discards
  the cache entry. Other builds still use the configuration cache.
- **No CI.** Build, API check, device suites and the consumer check run by hand. The device suites need an
  unlocked device and are audible.
- **Host compatibility wasn't tested.** It was checked only with AGP 9.3.1 / Kotlin 2.2 / compileSdk 36 /
  JDK 17. The AARs declare **`minCompileSdk=36`**, so hosts must compile against SDK 36 (documented in
  `SDK_INTEGRATION.md`). Hosts on older AGP or Kotlin versions may hit Kotlin metadata requirements. Java-only hosts weren't
  tried, although the entry points have `@JvmStatic` / `@JvmOverloads`.
- Size wasn't measured on a split App Bundle, only on a universal APK.
- Still missing from earlier phases: no stream client for the photoreal path, no cloud TTS provider, no
  Compose wrapper, no LeakCanary, no tuning by an animator.

## Update: release preparation (after Phase 9)

These items, listed as blockers above, are now resolved:
- Group `io.github.elumalai-oorsevagan`, package `io.github.elumalaioorsevagan.talkingavatar`, Apache-2.0 licence.
- Full POM metadata, javadoc jars, optional signing.
- The binary-compatibility-validator replaces the source-level snapshot.
- GitHub Actions CI and a release workflow.
- A React Native wrapper.
- Runtime avatar switching and appearance parameters (`setAvatar`, `setAppearance`).

See `RELEASE.md` and `CHANGELOG.md` [0.1.0]. Product avatar assets, a cloud TTS provider and the stream client still aren't included.
