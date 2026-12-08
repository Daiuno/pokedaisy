# A deliberate subset of `android`: the SDK platform, build-tools, platform-tools and the JDK, with
# the NDK and the SDK's CMake left out. That is all a JVM-only job needs (Kotlin/unit tests through
# `./gradlew :app:testDebugUnitTest`), and it downloads roughly a gigabyte less than a full profile.
#
# It cannot build the APK: `:app:assembleDebug` runs the externalNativeBuild step, which needs the
# NDK 28.2.13676358 and CMake 3.22.1. Use `nix develop .#android` (or `.#default`) for that.
{ ... }:
{
  perSystem =
    { pkgs, androidDev, ... }:
    let
      android = pkgs.androidenv.composeAndroidPackages {
        platformVersions = [ "34" ];
        buildToolsVersions = [ "34.0.0" ];
        includeCmake = false;
        includeNDK = false;
        includeEmulator = false;
        includeSystemImages = false;
        includeSources = false;
      };
      sdkRoot = "${android.androidsdk}/libexec/android-sdk";
    in
    {
      devshells.ci = {
        devshell.name = "pokedaisy-ci";

        devshell.motd = ''
          PokeDaisy devshell · ci (SDK 34 + JDK 17, no NDK/CMake: JVM tasks only)
          Project root: ''${POKEDAISY_ROOT:-$PWD}

          $(type -p menu &>/dev/null && menu)
        '';

        # Same environment and hooks as the full profile, so a command that works here works there.
        env = androidDev.androidEnv;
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
              cd "''${POKEDAISY_ROOT:-$PWD}" && ./gradlew -Pandroid.aapt2FromMavenOverride=${sdkRoot}/build-tools/34.0.0/aapt2 \
                -Pandroid.builder.sdkDownload=false "$@"
            '';
          }
        ];
        devshell.startup.load-android-env.text = androidDev.androidStartup;
      };
    };
}
