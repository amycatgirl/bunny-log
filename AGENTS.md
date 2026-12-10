# AGENTS.md

Bunny Log is a client-only, single-user AT Protocol microblog: static HTML + ClojureScript, no backend or appview.

## Commands

- `pnpm install` — CI uses Node 24; pnpm 12.9 is pinned in `package.json`.
- `pnpm dev` — bundles atproto deps, then runs `shadow-cljs watch app`; serves <http://127.0.0.1:8000>.
  Use `127.0.0.1`, not `localhost`: the OAuth loopback client redirects there.
- `pnpm build` — `clean` → `deps` → `shadow-cljs release app` → copies static assets into `dist`.
- `pnpm deps` — regenerates `src/vendor/atproto.js` with esbuild.
- `pnpm clean` — deletes `dist/` and `src/js/` (not `src/vendor/`).
- No tests, lint, or typecheck scripts exist. Verification is `pnpm build` plus a browser check.

## Do not edit generated files

- `src/js/**`, `src/vendor/**`, and `dist/**` are gitignored build output.
  - `src/js/` comes from shadow-cljs (`:output-dir "src/js"`, entry `bunnylog.core/init!`).
  - `src/vendor/atproto.js` comes from `scripts/deps.mjs`.
- Real source lives in `src/bunnylog/*.cljs`, `src/index.html`, `src/styles/`, `src/assets/`, and `lexicons/`.

## atproto dependency quirk

- `@atproto/*` cannot go through Closure (uses `export * as ns` and decorators). `scripts/atproto-deps.js` bundles it with esbuild into `globalThis.BunnyLogDeps`; `bunnylog.oauth` reads that global. Never `:require`/import `@atproto` directly from ClojureScript.
- To expose a new atproto API, add it to `scripts/atproto-deps.js`, run `pnpm deps`, then call it via the global. `pnpm dev` only runs `deps` at startup, so re-run `pnpm deps` after editing that file.
- OAuth scopes are duplicated in `src/bunnylog/oauth.cljs` (`oauth-scopes`) and `oauth-client-metadata.json`; keep both in sync. `oauth-client-metadata.dev.json` is unused by the current dev flow (the loopback client ID is synthesized at runtime).

## Architecture

- `src/bunnylog/config.cljs` is the instance config: operator account/contacts, `allowed-dids` login gate, collection NSIDs, preview DID and PDS.
- Reads are public XRPC calls against `config/default-preview-pds`; writes use the OAuth agent against the signed-in user's repo; like counts come from Microcosm Constellation (`microcosm.cljs`).
- Routing is custom, not a library: static `<section class="page">` blocks in `src/index.html` are toggled via `data-currentpage` on `main#root`. `router.cljs` handles `data-action`/`data-argument` anchors and custom `router-navigate` events; navigation hooks use `define-navigation-hook!`. Adding a page requires a section, the matching `main[data-currentpage="..."]` rule in the inline `<style>`, a nav link, and any hook.
- `{kebab-case}` placeholders in HTML are replaced by `ui.cljs` (`placeholder-map`); `.lazy` elements are filled later. A new placeholder needs an entry there.
- Records use TID rkeys from `util/now`. Current collection is `space.bunniesin.log.entry`; `space.bunniesin.micro.log` is migrated at login by `migration.cljs`. Crossposts reuse the entry TID as the Bluesky post rkey and store a strongRef in `blueskyPost`.
- Log `content` is inserted as raw HTML on purpose (`feed/render-content`, no sanitizer).

## VCS and deploy

- This is a Jujutsu repo (`.jj`, colocated with `.git`); use `jj` commands, not raw git.
- Append an `Assisted-By` commit trailer containing the name of the harness that was used, as well as your model name.
  Example:
  ```
  feat: some cool feature i added
  
  Signed-Off-By: Bob <bob@example.com>
  Assisted-By: Codex/GPT-6-Luna
  ```
- `.github/workflows/pages.yml` builds (and tests) the project and deploys `dist` to GitHub Pages when `pages` is pushed. Pull requests build and test only, and never deploy.
