{
  lib,
  stdenv,
  fetchPnpmDeps,
  pnpm,
  pnpmConfigHook,
  nodejs_24,
  jdk21,
  shadowCljsDeps,
}:

let
  pname = "bunnylog";
  version = "1.0.0";

  # Everything the build reads. The TTF copies of the bundled fonts are left
  # out on purpose: only the WOFF2 files and their CSS are served.
  src = lib.fileset.toSource {
    root = ../.;
    fileset = lib.fileset.unions [
      ../package.json
      ../pnpm-lock.yaml
      ../pnpm-workspace.yaml
      ../shadow-cljs.edn
      ../oauth-client-metadata.json
      ../scripts
      ../test
      ../src/index.html
      ../src/bunnylog
      ../src/styles
      ../src/assets/favicon.svg
      ../src/assets/iosevka/Iosevka.css
      ../src/assets/iosevka/WOFF2
      ../src/assets/iosevka_aile/IosevkaAile.css
      ../src/assets/iosevka_aile/WOFF2
    ];
  };

  pnpmDeps = fetchPnpmDeps {
    inherit pname version src;
    fetcherVersion = 4;
    hash = "sha256-j6KLjJpwB5TZvF7OuH8awlgKcW4Brioo5vkIfLIDCfw=";
  };
in
stdenv.mkDerivation {
  inherit pname version src pnpmDeps;

  nativeBuildInputs = [
    nodejs_24
    pnpm
    pnpmConfigHook
    jdk21
  ];

  buildPhase = ''
    runHook preBuild

    # shadow-cljs resolves its JVM dependencies into ~/.m2 before compiling.
    # The sandbox has no network, so reuse the pre-fetched Maven repository
    # and classpath cache from shadow-cljs-deps.nix.
    export HOME="$TMPDIR/home"
    export JAVA_TOOL_OPTIONS="-Duser.home=$HOME"
    mkdir -p "$HOME/.m2" .shadow-cljs
    cp -r ${shadowCljsDeps}/.m2/. "$HOME/.m2/"
    sed "s|@M2@|$HOME/.m2|g" ${shadowCljsDeps}/share/classpath.edn > .shadow-cljs/classpath.edn

    pnpm run build

    runHook postBuild
  '';

  installPhase = ''
    runHook preInstall

    mkdir -p "$out"
    cp -r dist/. "$out/"

    runHook postInstall
  '';

  meta = {
    description = "Static, client-side AT Protocol microblog";
    homepage = "https://log.bunniesin.space";
    license = lib.licenses.mit;
    platforms = lib.platforms.linux;
  };
}
