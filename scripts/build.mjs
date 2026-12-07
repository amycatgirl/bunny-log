import fs from "node:fs";
import path from "node:path";

const root = path.resolve(import.meta.dirname, "..");
const dist = path.join(root, "dist");

const copy = (from, to, filter) => {
  fs.cpSync(path.join(root, from), path.join(dist, to), {
    recursive: true,
    ...(filter ? { filter } : {}),
  });
};

fs.rmSync(dist, { recursive: true, force: true });
fs.mkdirSync(dist, { recursive: true });

copy("src/index.html", "index.html");
copy("src/js", "js", (entry) => !entry.includes("cljs-runtime"));
copy("src/vendor", "vendor");

copy("src/styles", "styles");
copy("src/assets/favicon.svg", "assets/favicon.svg");
copy("src/assets/fonts", "assets/fonts");
copy("oauth-client-metadata.json", "oauth-client-metadata.json");
