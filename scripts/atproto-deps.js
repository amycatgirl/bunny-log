// Entry point for the JS dependencies that shadow-cljs cannot consume directly.
//
// The Closure Compiler used by shadow-cljs's release builds does not understand
// `export * as ns from "..."` (see google/closure-compiler#4177), which the
// `@atproto/*` packages use extensively. It also breaks the decorators used by
// `@atproto/jwk`. esbuild therefore turns these packages into a standalone IIFE
// that is loaded by `index.html` before the ClojureScript bundle and exposes a
// single global for it.
import { Agent } from "@atproto/api";
import { BrowserOAuthClient } from "@atproto/oauth-client-browser";

globalThis.BunnyLogDeps = {
  createAgent: (session) => new Agent(session),
  loadOAuthClient: (options) => BrowserOAuthClient.load(options),
};
