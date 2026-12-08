{
  description = "PokeDaisy: optional Nix devshells (Android SDK/NDK toolchain on NixOS)";

  # Optional and additive: nothing in Gradle (app/build.gradle.kts, gradle.properties), the
  # Makefile, local.properties or .gitlab-ci.yml reads this file, so the documented non-Nix
  # workflow (docs/DEVELOPMENT.md) keeps working untouched. `nix develop` is the only entry point;
  # see docs/NIX_DEVSHELL.md.
  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
    flake-parts.url = "github:hercules-ci/flake-parts";
    devshell.url = "github:numtide/devshell";
  };

  outputs =
    inputs@{ flake-parts, ... }:
    flake-parts.lib.mkFlake { inherit inputs; } {
      # Android's SDK, build-tools, NDK and CMake are Google's prebuilt x86_64 Linux binaries, which
      # nixpkgs' androidenv can only deploy on x86_64-linux. macOS hosts use the SDK from
      # docs/DEVELOPMENT.md (and Xcode for the iOS half); aarch64-linux and Windows are not covered.
      systems = [ "x86_64-linux" ];

      imports = [
        inputs.devshell.flakeModule
        ./nix/devshells/pkgs.nix
        ./nix/devshells/android.nix
        ./nix/devshells/tools.nix
        ./nix/devshells/ci.nix
        ./nix/devshells/default.nix
      ];
    };
}
