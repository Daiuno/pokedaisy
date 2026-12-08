# Android toolchain profile: the SDK pieces app/build.gradle.kts asks for, and nothing else.
#
#   compileSdk 34                     -> platforms;android-34
#   AGP 8.5.2's default build-tools    -> build-tools;34.0.0
#   externalNativeBuild cmake 3.22.1  -> cmake;3.22.1
#   android.ndkVersion 28.2.13676358   -> ndk;28.2.13676358
#   Gradle 8.10.2 / Java 17 (CI)      -> jdk17
#
# The emulator and system images are deliberately not included: this shell builds APKs, it never
# starts or drives a device. See docs/NIX_DEVSHELL.md.
{ ... }:
{
  perSystem =
    { pkgs, lib, ... }:
    let
      # Pinned to what the project builds with; bump them together with app/build.gradle.kts and
      # gradle/wrapper/gradle-wrapper.properties.
      compileSdk = "34";
      buildToolsVersion = "34.0.0";
      cmakeVersion = "3.22.1";
      ndkVersion = "28.2.13676358";

      android = pkgs.androidenv.composeAndroidPackages {
        platformVersions = [ compileSdk ];
        buildToolsVersions = [ buildToolsVersion ];
        cmakeVersions = [ cmakeVersion ];
        includeCmake = true;
        includeNDK = true;
        ndkVersions = [ ndkVersion ];
        # sdkmanager/avdmanager, not the emulator.
        includeEmulator = false;
        includeSystemImages = false;
        includeSources = false;
      };

      sdkRoot = "${android.androidsdk}/libexec/android-sdk";

      # NixOS quirks, both passed as Gradle project properties because they cannot come from the
      # environment or a committed file (the Gradle build is not ours to change):
      #   - android.aapt2FromMavenOverride: AGP otherwise downloads aapt2 from Google's Maven and runs
      #     an unpatched binary, which fails on NixOS. The SDK's own aapt2 is patched by nixpkgs.
      #   - android.builder.sdkDownload=false: never try to install missing SDK packages into the
      #     read-only /nix/store SDK; fail loudly instead, so a version mismatch is visible.
      gradleNixProps = "-Pandroid.aapt2FromMavenOverride=${sdkRoot}/build-tools/${buildToolsVersion}/aapt2 -Pandroid.builder.sdkDownload=false";

      androidPackages = [
        pkgs.jdk17
        android.androidsdk
      ];

      androidEnv = [
        {
          name = "ANDROID_HOME";
          value = sdkRoot;
        }
        {
          # Deprecated, but still read by older tooling and some Gradle plugins.
          name = "ANDROID_SDK_ROOT";
          value = sdkRoot;
        }
        {
          name = "ANDROID_NDK_HOME";
          value = "${sdkRoot}/ndk/${ndkVersion}";
        }
        {
          name = "ANDROID_NDK_ROOT";
          value = "${sdkRoot}/ndk/${ndkVersion}";
        }
        {
          name = "JAVA_HOME";
          value = "${pkgs.jdk17.home}";
        }
      ];

      # Printed by `android-sdk-info` and by the startup hook: what this shell actually resolved.
      sdkInfo = ''
        echo "ANDROID_HOME  = $ANDROID_HOME"
        echo "JAVA_HOME     = $JAVA_HOME ($(java -version 2>&1 | head -n1))"
        echo "platforms     = $(ls "$ANDROID_HOME/platforms" 2>/dev/null | tr '\n' ' ')"
        echo "build-tools   = $(ls "$ANDROID_HOME/build-tools" 2>/dev/null | tr '\n' ' ')"
        echo "cmake         = $(ls "$ANDROID_HOME/cmake" 2>/dev/null | tr '\n' ' ')"
        echo "ndk           = $(ls "$ANDROID_HOME/ndk" 2>/dev/null | tr '\n' ' ')"
        echo "platform-tools= $(cat "$ANDROID_HOME/platform-tools/source.properties" 2>/dev/null | sed -n 's/^Pkg.Revision=//p')"
      '';

      # The submodules `:app:assembleDebug` needs for a debug APK. The 3DS (azahar, gpsp, armgba) and
      # Wii (dolphin) trees are only for those modules; zlib is a host-only dependency. bananads and
      # melonds-bananads are not compiled for x86_64 (aarch64 only), but app/build.gradle.kts's
      # licences task reads their LICENSE files, so the checkout must contain them.
      requiredSubmodules = [
        "third_party/mgba"
        "third_party/rcheevos"
        "third_party/melonds"
        "third_party/dsperate"
        "third_party/zstd"
        "third_party/bananads"
        "third_party/melonds-bananads"
      ];

      # Read-only: checks the checkout and reports, it never runs `git submodule update` (no network,
      # no surprise downloads at shell startup).
      submoduleCheck = ''
        missing=""
        for module in ${builtins.concatStringsSep " " requiredSubmodules}; do
          if [ -z "$(ls -A "$POKEDAISY_ROOT/$module" 2>/dev/null)" ]; then
            missing="$missing $module"
          fi
        done
        if [ -n "$missing" ]; then
          echo "devshell: empty submodules:$missing" >&2
          echo "devshell: fetch only those with: git -C \"$POKEDAISY_ROOT\" submodule update --init$missing" >&2
        fi
      '';

      # `nix develop` runs from the /nix/store copy of the flake, so the devshell's own PRJ_ROOT
      # can be read-only: the project root is the nearest directory (from $PWD up) that holds
      # settings.gradle.kts, which is the checkout the user ran `nix develop` in.
      rootResolve = ''
        if [ -z "''${POKEDAISY_ROOT:-}" ]; then
          dir="$PWD"
          while [ "$dir" != "/" ]; do
            if [ -f "$dir/settings.gradle.kts" ]; then
              POKEDAISY_ROOT="$dir"
              break
            fi
            dir="$(dirname "$dir")"
          done
          export POKEDAISY_ROOT="''${POKEDAISY_ROOT:-$PWD}"
        fi
      '';

      androidStartup = ''
        if [ -z "''${POKEDAISY_DEVSHELL_INITIALIZED:-}" ]; then
          POKEDAISY_DEVSHELL_INITIALIZED=1

          ${rootResolve}

          ${submoduleCheck}

          # Informational only: `gradle --version` and `sdkmanager` stay explicit.
          echo "devshell: Android SDK 34 / NDK ${ndkVersion} / CMake ${cmakeVersion} / JDK 17 ready"
          echo "devshell: project root $POKEDAISY_ROOT"
        fi
      '';

      androidCommands = [
        {
          name = "android-gradle";
          category = "android";
          help = "Run ./gradlew with the NixOS properties (SDK's aapt2, no SDK auto-download) and your arguments";
          command = ''
            cd "''${POKEDAISY_ROOT:-$PWD}" && ./gradlew ${gradleNixProps} "$@"
          '';
        }
        {
          name = "android-apk-debug";
          category = "android";
          help = "Build the x86_64 (emulator) + arm64-v8a debug APK without the 3DS module: app/build/outputs/apk/debug/app-debug.apk";
          command = ''
            cd "''${POKEDAISY_ROOT:-$PWD}" && ./gradlew ${gradleNixProps} \
              -Ppokedaisy.x86_64=true -Ppokedaisy.n3ds=false :app:assembleDebug "$@"
          '';
        }
        {
          name = "android-apk-debug-arm64";
          category = "android";
          help = "Build the arm64-v8a debug APK without the 3DS module (what a non-Nix run of plain ./gradlew :app:assembleDebug needs extra)";
          command = ''
            cd "''${POKEDAISY_ROOT:-$PWD}" && ./gradlew ${gradleNixProps} \
              -Ppokedaisy.n3ds=false :app:assembleDebug "$@"
          '';
        }
        {
          name = "android-sdk-info";
          category = "android";
          help = "Print the SDK, build-tools, CMake, NDK and JDK this shell resolved";
          command = sdkInfo;
        }
        {
          name = "android-submodule-check";
          category = "android";
          help = "List the submodules a debug APK needs that are still empty (read-only; no downloads)";
          command = ''
            cd "''${POKEDAISY_ROOT:-$PWD}" && ${submoduleCheck} && echo 'android-submodule-check: done'
          '';
        }
      ];

      motd = ''
        PokeDaisy devshell · Android SDK 34, NDK ${ndkVersion}, CMake ${cmakeVersion}, JDK 17
        Project root: ''${POKEDAISY_ROOT:-$PWD}
        Optional shell: nothing here is needed by Gradle, the Makefile or CI (docs/NIX_DEVSHELL.md).

        $(type -p menu &>/dev/null && menu)
      '';

      androidDev = {
        inherit
          androidPackages
          androidEnv
          androidCommands
          androidStartup
          rootResolve
          sdkInfo
          gradleNixProps
          motd
          ;
      };
    in
    {
      _module.args = { inherit androidDev; };

      devshells.android = {
        devshell.name = "pokedaisy-android";
        devshell.motd = motd;
        env = androidEnv;
        packages = androidPackages;
        commands = androidCommands;
        devshell.startup.load-android-env.text = androidStartup;
      };
    };
}
