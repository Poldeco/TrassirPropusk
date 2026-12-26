// Ставит в sw.js метку по содержимому всех файлов программы: без новой метки телефоны не увидят обновление. Запускать перед выкладкой.
import { createHash } from "node:crypto"; import { readFileSync, readdirSync, writeFileSync } from "node:fs"; import { fileURLToPath } from "node:url";
const site = new URL("../site/", import.meta.url), text = f => readFileSync(new URL(f, site));
export function stamp() {
  const h = createHash("sha256");
  for (const f of readdirSync(site, { recursive: true }).map(f => f.replaceAll("\\", "/")).filter(f => /\.\w+$/.test(f)).sort()) h.update(f).update(f === "sw.js" ? String(text(f)).replace(/propusk-\w+/, "") : text(f));
  return "propusk-" + h.digest("hex").slice(0, 10);
}
export const current = () => String(text("sw.js")).match(/propusk-\w+/)[0];
if (process.argv[1] === fileURLToPath(import.meta.url)) { writeFileSync(new URL("sw.js", site), String(text("sw.js")).replace(/propusk-\w+/, stamp())); console.log(current()); }
