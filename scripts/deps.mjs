import { build } from "esbuild";

// Bundles the npm dependencies that shadow-cljs cannot parse itself (see
// scripts/atproto-deps.js) into a standalone script that exposes
// `globalThis.BunnyLogDeps`. It is loaded by the page before the ClojureScript
// bundle, and is deliberately kept out of the Closure build.
const result = await build({
  entryPoints: ["scripts/atproto-deps.js"],
  bundle: true,
  format: "iife",
  target: "es2020",
  minify: true,
  outfile: "src/vendor/atproto.js",
  logLevel: "info",
  metafile: true,
  define: {
    // `@atproto/*` only *checks* for a Node.js `process` global (guarded by
    // `typeof`), but shadow-cljs statically detects the reference and would
    // demand the `process` polyfill package. There is no real usage, so we
    // replace it at bundle time.
    process: "undefined",
  },
});

const outputs = Object.entries(result.metafile.outputs)
  .map(([file, info]) => `${file} (${info.bytes} bytes)`)
  .join("\n");
console.log(outputs);
