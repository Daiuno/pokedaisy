# Host-side helpers the repository's own tooling uses (scripts/, the generators, the docs checks).
# They are not part of the Android build itself: the SDK profile works without this one.
{ ... }:
{
  perSystem =
    { pkgs, ... }:
    let
      toolsPackages = [
        pkgs.git
        pkgs.python3
        pkgs.gnumake
        pkgs.curl
        pkgs.cacert
        pkgs.jq
        pkgs.unzip
        pkgs.zip
        pkgs.which
        pkgs.file
        pkgs.gnutar
        pkgs.gzip
        pkgs.xz

        # `make gen-check`, scripts/check_translations.py and docs/gen_*: the repo's checks are
        # Python. Nothing is installed into the checkout or into ~/.local.
        pkgs.python3Packages.requests
      ];

      toolsCommands = [
        {
          name = "repo-gen-check";
          category = "repo";
          help = "Run the repository's generated-files checks (python3 scripts/gen_*.py --check, make gen-check)";
          command = ''
            cd "''${POKEDAISY_ROOT:-$PWD}" && python3 scripts/check_translations.py \
              && python3 scripts/gen_gamedata.py --check \
              && python3 scripts/gen_nds_ports.py --check \
              && python3 scripts/kits_catalog.py --check \
              && python3 scripts/gen_area_maps.py --check \
              && make gen-check
          '';
        }
      ];

      toolsDev = {
        inherit toolsPackages toolsCommands;
      };
    in
    {
      _module.args = { inherit toolsDev; };

      devshells.tools = {
        devshell.name = "pokedaisy-tools";
        devshell.motd = ''
          PokeDaisy devshell · host tooling (git, python3, make, curl)
          Project root: ''${POKEDAISY_ROOT:-$PWD}
        '';
        env = [ ];
        packages = toolsPackages;
        commands = toolsCommands;
      };
    };
}
