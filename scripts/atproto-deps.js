// Entry point for the JS dependencies that shadow-cljs cannot consume directly.
//
// The Closure Compiler used by shadow-cljs's release builds does not understand
// `export * as ns from "..."` (see google/closure-compiler#4177), which the
// `@atproto/*` packages use extensively. It also breaks the decorators used by
// `@atproto/jwk`. esbuild therefore turns these packages into a standalone IIFE
// that is loaded by `index.html` before the ClojureScript bundle and exposes a
// single global for it.
import { Client, l } from "@atproto/lex";
import { BrowserOAuthClient } from "@atproto/oauth-client-browser";

// The Client only bundles lexicon schemas for the repo/sync methods it wraps.
// These loose schemas cover the two calls it does not: com.atproto.server
// .getSession, and com.atproto.repo.applyWrites with arbitrary write types
// (migration.cljs batches writes against the custom log lexicon). Unknown keys
// are tolerated, so only the fields the app reads are declared.
const getSession = l.query(
  "com.atproto.server.getSession",
  l.params({}),
  l.jsonPayload({ did: l.string(), handle: l.string() }),
);

const applyWrites = l.procedure(
  "com.atproto.repo.applyWrites",
  l.params({}),
  l.jsonPayload({
    repo: l.string(),
    validate: l.optional(l.boolean()),
    writes: l.array(l.unknown()),
  }),
  l.jsonPayload({ results: l.array(l.unknown()) }),
);

globalThis.BunnyLogDeps = {
  newClient: (session) => new Client(session),
  getSession: (client) => client.xrpc(getSession),
  applyWrites: (client, body) => client.xrpc(applyWrites, { body }),
  // Returns the uploaded blob reference as an opaque JS object; it must never
  // be round-tripped through js->clj or it cannot be CBOR-encoded later.
  uploadBlob: (client, body, encoding) =>
    client.uploadBlob(body, { encoding }).then((response) => response.body.blob),
  loadOAuthClient: (options) => BrowserOAuthClient.load(options),
};
