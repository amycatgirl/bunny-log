import fs from "node:fs";
import path from "node:path";

const root = path.resolve(import.meta.dirname, "..");
const dist = path.join(root, "dist");
const fontWeights = ["Regular", "Italic", "Bold", "BoldItalic", "SemiBold", "ExtraBold"];
const fontFamilies = [
  { name: "Iosevka", dir: "iosevka" },
  { name: "IosevkaAile", dir: "iosevka_aile" },
];

const copy = (from, to) => {
  fs.cpSync(path.join(root, from), path.join(dist, to), { recursive: true });
};

fs.rmSync(dist, { recursive: true, force: true });
fs.mkdirSync(dist, { recursive: true });

// compiled ClojureScript bundle and the page itself
copy("src/index.html", "index.html");
copy("src/js", "js");
copy("src/vendor", "vendor");

copy("src/styles", "styles");
copy("src/assets/favicon.svg", "assets/favicon.svg");

for (const { name, dir } of fontFamilies) {
  copy(`src/assets/${dir}/${name}.css`, `assets/${dir}/${name}.css`);

  for (const weight of fontWeights) {
    copy(
      `src/assets/${dir}/WOFF2/${name}-${weight}.woff2`,
      `assets/${dir}/WOFF2/${name}-${weight}.woff2`,
    );
  }
}

// OAuth client metadata for the production origin
copy("oauth-client-metadata.json", "oauth-client-metadata.json");
