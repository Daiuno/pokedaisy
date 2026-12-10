# The Nix devshell (optional)

This repository is not a Nix project. `flake.nix` exists so that a **NixOS x86_64 machine can build
the Android app without installing the Android SDK by hand**; every other workflow
(`docs/DEVELOPMENT.md`, `make`, the Gradle wrapper, `.gitlab-ci.yml`) is unaffected, because nothing
in the Gradle build, the Makefile, `local.properties` or CI reads the flake.

Everything the flake does is start a shell with the toolchain the build already asks for:

| What | Version | Where the number comes from |
| --- | --- | --- |
| compile SDK | `platforms;android-34` | `app/build.gradle.kts` (`compileSdk = 34`) |
| build-tools | `34.0.0` | AGP 8.5.2's default for that compile SDK |
| CMake | `3.22.1` | `app/build.gradle.kts` (`externalNativeBuild.cmake.version`) |
| NDK | `28.2.13676358` | `app/build.gradle.kts` (`ndkVersion`) |
| JDK | 17 | `compileOptions` / `jvmTarget`; CI's `JAVA_HOME` |
| Gradle | 8.10.2 | `gradle/wrapper/gradle-wrapper.properties` (the wrapper downloads it as usual) |

Bump those pins in `nix/devshells/android.nix` together with the build file; the shell never
downloads an SDK package behind your back (`android.builder.sdkDownload=false`), so a mismatch fails
the build with the version AGP asked for.

## Quick start

```sh
nix develop .#default          # Android toolchain + host tooling (git, python3, make, curl)
nix develop .#android          # the Android toolchain alone
nix develop .#tools            # host tooling alone
nix develop .#ci               # SDK 34 + JDK 17 without the NDK/CMake: not usable for Gradle today (below)
```

`.#ci` has no NDK, and Gradle configures `:app` (whose `externalNativeBuild` asks for NDK
28.2.13676358) before it runs any task, so **every** `./gradlew` task fails there with
`NDK not configured. Download it with SDK manager.` Use `.#android` for JVM tasks too
(`nix develop .#android --option builders '' -c android-gradle :app:testDebugUnitTest`),
until `:app`'s native build is configured lazily or `.#ci` carries the NDK as well.

Profiles are directories under `nix/devshells/` (`android.nix`, `tools.nix`, `default.nix`,
`ci.nix`), and `pkgs.nix` is the nixpkgs instance they share. On a host that needs it, add
`--option builders ''` to any `nix` command, `nix develop` included.

Inside the shell:

```sh
android-sdk-info          # the SDK, build-tools, CMake, NDK and JDK the shell resolved
android-apk-debug         # x86_64 + arm64-v8a debug APK, 3DS module off
android-apk-debug-arm64   # arm64-v8a only
android-gradle <tasks>    # ./gradlew with the NixOS properties, your arguments passed through
```

or without an interactive shell:

```sh
nix develop .#android -c android-apk-debug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`, exactly as in a non-Nix build.
Nothing here installs, launches or talks to a device: the emulator, the system images and
`adb`-driven runs are outside this shell.

## What the shell sets, and why

`ANDROID_HOME`/`ANDROID_SDK_ROOT`, `ANDROID_NDK_HOME`/`ANDROID_NDK_ROOT` and `JAVA_HOME` point into
the Nix store. Because `ANDROID_HOME` is set, **no `local.properties` is needed** (AGP only reads
`sdk.dir` from that file when the environment says nothing), so the checkout stays clean.

Two NixOS-specific Gradle **project properties** are added by the `android-*` commands (they cannot
come from the environment, and the Gradle files are not this flake's to change):

- `android.aapt2FromMavenOverride=$ANDROID_HOME/build-tools/34.0.0/aapt2`: without it AGP downloads
  its own `aapt2` from Google's Maven and runs a dynamically linked binary that does not start on
  NixOS. The SDK's `aapt2` is patched by nixpkgs and behaves identically.
- `android.builder.sdkDownload=false`: never install a missing SDK package into the read-only
  `/nix/store` SDK. If you bump a version in `app/build.gradle.kts`, bump it here too.

`nix/devshells/pkgs.nix` accepts Google's SDK licence (`android_sdk.accept_license`) and marks the
SDK packages' non-free licence as allowed; both apply to this flake's own nixpkgs instance only.

## Submodules

The shell **checks but does not fetch** submodules: no network work and no surprise checkout at
shell startup. `android-submodule-check` (also run on shell entry) lists the empty ones.

A debug APK needs only these seven:

```sh
git submodule update --init --depth 1 \
  third_party/mgba third_party/rcheevos third_party/melonds third_party/dsperate third_party/zstd \
  third_party/bananads third_party/melonds-bananads
```

- `mgba`, `rcheevos`, `melonds`, `dsperate`, `zstd` are compiled into `libpokedaisy.so` for every ABI.
- `bananads` and `melonds-bananads` are **not compiled** for `x86_64` or `arm64-v8a` below Android's
  ARM64-only BananaDS path, but `app/build.gradle.kts`'s licences task reads their `LICENSE` files,
  so the directories must be populated (a shallow clone is enough).
- `azahar` (plus `gpsp`, `armgba`) is only for the `:n3ds` module, and `dolphin` only for `:wii`
  (`-Ppokedaisy.wii=true`). Build with `-Ppokedaisy.n3ds=false` to skip it, which is what
  `android-apk-debug` does; then `third_party/azahar` can stay empty.
- `zlib` is a host-only dependency (the Linux build), not the Android one.

Because submodule checkouts are just git repositories, several checkouts (or git worktrees) can
share one copy: point `submodule.<path>.url` at an existing
`.git/modules/third_party/<path>` and `git submodule update --init` clones locally instead of from
GitHub.

## Reuse and caches

- The SDK, NDK and CMake live in `/nix/store` and are shared by every checkout and every project
  using this flake: nothing is re-downloaded per repository.
- Gradle keeps its usual `~/.gradle` cache (distribution, Maven artifacts, Kotlin daemon), so the
  first build downloads and later ones do not. Set `GRADLE_USER_HOME` to share it elsewhere.
- `nix develop` evaluates the flake from a `/nix/store` copy, so the shell finds the project through
  `POKEDAISY_ROOT` (the nearest directory with `settings.gradle.kts` from `$PWD` up, exported by the
  startup hook). Run `nix develop` from inside the checkout; `android-*` commands `cd` there.

## Limits

- **x86_64-linux only.** Google's SDK, NDK, build-tools and CMake are prebuilt x86_64 Linux
  binaries, so nixpkgs' `androidenv` cannot deploy them on `aarch64-linux`; the flake therefore
  declares only that one system. macOS (Android Studio / `sdkmanager`, per `docs/DEVELOPMENT.md`)
  and Windows are out of scope, and the iOS targets still need a Mac.
- **No emulator.** The shell has no emulator, no AVD and no system images. Building an APK for an
  emulator (`-Ppokedaisy.x86_64=true`, what `android-apk-debug` passes) is supported; starting the
  emulator is not part of this flake.
- **No device work.** `adb` comes with `platform-tools` (the SDK needs it), but no command here
  installs, launches or tests anything.
- **No releases.** Release signing still needs the untracked `keystore.properties` and `google-services.json`,
  exactly as in `docs/RELEASING.md`. The `ci` profile (SDK 34 + JDK 17, no NDK/CMake) cannot run a Gradle task at
  all: configuring `:app` needs the NDK, so even `:app:testDebugUnitTest` / `:shared:testDebugUnitTest` stop with
  `NDK not configured` (checked 2026-12-10). Build and test from `.#android`.
- The Paparazzi screenshot tests and the `ui-preview` desktop module were not exercised from this
  shell.

## Checking the flake

```sh
nix flake check --no-build --option builders ''       # evaluates every profile
nix develop .#android --option builders '' -c android-sdk-info
```

## Troubleshooting

- `CMake '3.22.1' was not found in SDK` / a request to install a package: the flake's pin and
  `app/build.gradle.kts` disagree. `android.builder.sdkDownload=false` turns the auto-install into
  this error on purpose.
- `DSperate submodule missing at …` / `melonDS submodule missing at …`: an empty submodule; see
  above.
- AAPT2 daemon errors (`Daemon startup failed`): the build was run with plain `./gradlew` instead of
  `android-gradle`/`android-apk-debug`, so the `android.aapt2FromMavenOverride` property was missing.
- A stale `local.properties` with `sdk.dir=` wins over `ANDROID_HOME`. Delete it (or leave it out of
  the checkout) when using this shell.
- direnv users: `direnv allow` once, then `.envrc` (`use flake .#default`) loads the shell on `cd`.
