# The nixpkgs instance every profile uses. It differs from the default one in two ways, both of which
# Google's Android SDK needs (nixpkgs' androidenv):
#   - android_sdk.accept_license = true: the SDK's own licence terms. Accepting them here is what makes
#     `nix develop` work without every user exporting NIXPKGS_ACCEPT_ANDROID_SDK_LICENSE.
#   - allowUnfree = true: nixpkgs marks the SDK packages (androidsdk, build-tools, platforms,
#     platform-tools, ndk-bundle, cmdline-tools) non-free.
# Both apply to this flake's own pkgs only; the host's nixpkgs config is not touched.
{ inputs, ... }:
{
  perSystem =
    { system, ... }:
    {
      _module.args.pkgs = import inputs.nixpkgs {
        inherit system;
        config = {
          android_sdk.accept_license = true;
          allowUnfree = true;
        };
      };
    };
}
