{
  description = "Bunny Log — a static, client-side AT Protocol microblog";

  inputs = {
    nixpkgs.url = "https://channels.nixos.org/nixpkgs-unstable/nixexprs.tar.zst";
  };

  outputs =
    { self, nixpkgs }:
    let
      supportedSystems = [
        "x86_64-linux"
        "aarch64-linux"
      ];
      forAllSystems =
        f:
        nixpkgs.lib.genAttrs supportedSystems (
          system:
          f {
            inherit system;
            pkgs = nixpkgs.legacyPackages.${system};
          }
        );
    in
    {
      packages = forAllSystems (
        { system, pkgs }:
        {
          default = self.packages.${system}.bunnylog;
          bunnylog = pkgs.callPackage ./nix/bunnylog.nix {
            shadowCljsDeps = pkgs.callPackage ./nix/shadow-cljs-deps.nix { };
          };
        }
      );

      devShells = forAllSystems (
        { pkgs, ... }:
        {
          default = pkgs.mkShell {
            buildInputs = with pkgs; [
              nodejs_24
              pnpm
              jdk21
              clojure
              python3
              typescript-language-server
              atproto-goat
              biome
            ];
          };
        }
      );
    };
}
