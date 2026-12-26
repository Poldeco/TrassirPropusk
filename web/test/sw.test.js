import test from "node:test"; import assert from "node:assert"; import { existsSync, readFileSync } from "node:fs"; import { stamp, current } from "../deploy/stamp.js";
const site = new URL("../site/", import.meta.url), sw = readFileSync(new URL("sw.js", site), "utf8");
test("метка версии свежая (иначе node deploy/stamp.js)", () => assert.equal(current(), stamp()));
test("все файлы запаса существуют и все модули в нём есть", () => {
  const files = JSON.parse(sw.match(/FILES = (\[[\s\S]*?\])/)[1]);
  for (const f of files) if (f !== "./") assert.ok(existsSync(new URL(f, site)), f);
  for (const m of readFileSync(new URL("app.js", site), "utf8").matchAll(/from "\.\/(.+?)"/g)) assert.ok(files.includes(m[1]), m[1]);
});
