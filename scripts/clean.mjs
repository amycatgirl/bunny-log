import fs from "node:fs";
import path from "node:path";

const root = path.resolve(import.meta.dirname, "..");

for (const dir of ["dist", "src/js"]) {
  fs.rmSync(path.join(root, dir), { recursive: true, force: true });
}
