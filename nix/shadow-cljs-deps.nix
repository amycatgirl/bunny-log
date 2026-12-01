{
  lib,
  stdenvNoCC,
  nodejs_24,
  pnpm,
  jdk21,
  cacert,
}:

# shadow-cljs ships only a small resolver jar; the Clojure/ClojureScript
# artifacts it needs are downloaded from Maven Central and Clojars into
# ~/.m2 on first use. Nix builds are sandboxed, so this fixed-output
# derivation fetches them once and the main build reuses the repository.
let
  version = lib.removePrefix "^" (lib.importJSON ../package.json).devDependencies.shadow-cljs;
in
stdenvNoCC.mkDerivation (finalAttrs: {
  pname = "shadow-cljs-deps";
  inherit version;

  dontUnpack = true;
  dontInstall = true;
  dontFixup = true;

  nativeBuildInputs = [
    nodejs_24
    pnpm
    jdk21
    cacert
  ];

  outputHashMode = "recursive";
  outputHashAlgo = "sha256";
  outputHash = "sha256-/0VVHidoQ3Rj+CbYD/gaAwia8Q0elSQS0oLehoQR1wE=";

  impureEnvVars = lib.fetchers.proxyImpureEnvVars;

  buildPhase = ''
    runHook preBuild

    # Only the Maven repository belongs to the output, so keep the pnpm
    # stores and caches in the temporary build directory.
    export HOME="$out"
    # The JVM takes user.home from the passwd entry, not $HOME, so point it
    # at the output explicitly.
    export JAVA_TOOL_OPTIONS="-Duser.home=$out"
    export XDG_DATA_HOME="$TMPDIR/data"
    export XDG_CACHE_HOME="$TMPDIR/cache"
    export XDG_CONFIG_HOME="$TMPDIR/config"
    export XDG_STATE_HOME="$TMPDIR/state"
    export npm_config_cache="$TMPDIR/npm-cache"
    export npm_config_update_notifier=false
    export pnpm_config_update_notifier=false

    mkdir -p "$out" project
    cd project
    cp ${../shadow-cljs.edn} shadow-cljs.edn
    printf '{"name":"shadow-cljs-deps","private":true}\n' > package.json
    mkdir -p src test

    pnpm add --ignore-scripts --reporter append-only "shadow-cljs@${finalAttrs.version}"
    pnpm exec shadow-cljs classpath > /dev/null

    # classpath.edn contains absolute paths inside this derivation's output.
    # The output hash determines that path, so keep a placeholder instead and
    # let the main build substitute the real location.
    mkdir -p "$out/share"
    sed "s|$out/.m2|@M2@|g" .shadow-cljs/classpath.edn > "$out/share/classpath.edn"

    # pnpm's update state and Maven's repository bookkeeping contain
    # timestamps, which would make the fixed-output hash unstable. The
    # classpath cache makes them unnecessary.
    rm -rf "$out/.local" "$out/.config" "$out/.npmrc"
    find "$out/.m2" -name '*.lastUpdated' -delete
    find "$out/.m2" -name 'resolver-status.properties' -delete
    find "$out/.m2" -name '_remote.repositories' -delete

    runHook postBuild
  '';
})
