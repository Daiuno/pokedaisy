# The everyday profile: the Android toolchain plus the host-side helpers from tools.nix.
# `nix develop` (no argument) lands here.
{ ... }:
{
  perSystem =
    { androidDev, toolsDev, ... }:
    {
      devshells.default = {
        devshell.name = "pokedaisy";

        devshell.motd = ''
          PokeDaisy devshell · default (Android SDK 34 + host tooling)
          Project root: ''${POKEDAISY_ROOT:-$PWD}
          Optional shell: Gradle, the Makefile and CI never read it (docs/NIX_DEVSHELL.md).
          Android only: `nix develop .#android` · host tooling only: `nix develop .#tools`

          $(type -p menu &>/dev/null && menu)
        '';

        env = androidDev.androidEnv;
        packages = androidDev.androidPackages ++ toolsDev.toolsPackages;
        commands = androidDev.androidCommands ++ toolsDev.toolsCommands;

        # The Android hooks (project root, submodule check, readiness line) are the ones that matter
        # for every profile that can build the app.
        devshell.startup.load-android-env.text = androidDev.androidStartup;
      };
    };
}
