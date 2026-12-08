# A deliberate subset of `android`: the SDK platform, build-tools, platform-tools and the JDK, with
# the NDK and the SDK's CMake left out. That is all a JVM-only job needs (Kotlin/unit tests through
# `./gradlew :app:testDebugUnitTest`), and it is roughly a gigabyte less than a full profile.
#
# It cannot build the APK: `:app:assembleDebug` runs the externalNativeBuild step, which needs the
# NDK 28.2.13676358 and CMake 3.22.1. Use `nix develop .#android` (or `.#default`) for that.
{ ... }:
{
  perSystem =
    { pkgs, androidDev, ... }:
    let
      buildToolsVersion = "34.0.0";

      android = pkgs.androidenv.composeAndroidPackages {
        platformVersions = [ "34" ];
        buildToolsVersions = [ buildToolsVersion ];
        includeCmake = false;
        includeNDK = false;
        includeEmulator = false;
        includeSystemImages = false;
        includeSources = false;
      };

      # Its own paths: the full profile's SDK may not even exist in a store that only ever built this
      # profile, and claiming an NDK here would be wrong.
      sdkRoot = "${android.androidsdk}/libexec/android-sdk";

      env = [
        {
          name = "ANDROID_HOME";
          value = sdkRoot;
        }
        {
          name = "ANDROID_SDK_ROOT";
          value = sdkRoot;
        }
        {
          name = "JAVA_HOME";
          value = "${pkgs.jdk17.home}";
        }
      ];

      startup = ''
        if [ -z "''${POKEDAISY_DEVSHELL_INITIALIZED:-}" ]; then
          POKEDAISY_DEVSHELL_INITIALIZED=1

          ${androidDev.rootResolve}

          echo "devshell: Android SDK 34 + JDK 17 (JVM tasks only: no NDK, no CMake)"
          echo "devshell: project root $POKEDAISY_ROOT"
        fi
      '';
    in
    {
      devshells.ci = {
        devshell.name = "pokedaisy-ci";

        devshell.motd = ''
          PokeDaisy devshell · ci (SDK 34 + JDK 17, no NDK/CMake: JVM tasks only)
          Project root: ''${POKEDAISY_ROOT:-$PWD}

          $(type -p menu &>/dev/null && menu)
        '';

        inherit env;
        packages = [
          pkgs.jdk17
          android.androidsdk
        ];
        commands = [
          {
            name = "android-gradle";
            category = "android";
            help = "Run ./gradlew with the NixOS properties (SDK's aapt2, no SDK auto-download) and your arguments";
            command = ''
              cd "''${POKEDAISY_ROOT:-$PWD}" && ./gradlew -Pandroid.aapt2FromMavenOverride=${sdkRoot}/build-tools/${buildToolsVersion}/aapt2 \
                -Pandroid.builder.sdkDownload=false "$@"
            '';
          }
          {
            name = "android-sdk-info";
            category = "android";
            help = "Print the SDK, build-tools and JDK this shell resolved (no NDK or CMake here)";
            command = ''
              echo "ANDROID_HOME  = $ANDROID_HOME"
              echo "JAVA_HOME     = $JAVA_HOME ($(java -version 2>&1 | head -n1))"
              echo "platforms     = $(ls "$ANDROID_HOME/platforms" 2>/dev/null | tr '\n' ' ')"
              echo "build-tools   = $(ls "$ANDROID_HOME/build-tools" 2>/dev/null | tr '\n' ' ')"
              echo "ndk           = none (ci profile: JVM tasks only)"
            '';
          }
        ];
        devshell.startup.load-android-env.text = startup;
      };
    };
}
