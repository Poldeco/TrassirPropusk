// Локальный запуск для проверки: node test/serve.js [порт]. Заголовки как на боевом сервере, /__fake — имитатор TRASSIR.
import http from "node:http"; import { pathToFileURL } from "node:url"; import { readFile } from "node:fs/promises"; import { fake } from "./fake.js";
const root = process.argv[3] ? pathToFileURL(process.argv[3] + "/") : new URL("../site/", import.meta.url), T = { html: "text/html; charset=utf-8", js: "text/javascript", css: "text/css", webp: "image/webp", png: "image/png", webmanifest: "application/manifest+json" };
export const CSP = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self' https://*.trassir.com; manifest-src 'self'; worker-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'";
let F = fake(), hang = false; // hang: сеть «зависла», соединение есть, ответа нет
http.createServer(async (q, s) => {
  const u = new URL(q.url, "http://x"); let b = ""; for await (const c of q) b += c;
  if (u.pathname === "/__reset") { F = fake(); Object.assign(F, b ? JSON.parse(b) : {}); return s.end("ok"); }
  if (u.pathname === "/__set") { Object.assign(F, JSON.parse(b)); return s.end("ok"); }
  if (u.pathname === "/__seen") return s.end(JSON.stringify(F.seen));
  if (u.pathname === "/__fake") { const { url, body } = JSON.parse(b), r = F.handle(url, body); return s.end(JSON.stringify(r)); }
  if (u.pathname === "/__hang") { hang = b === "1"; return s.end("ok"); }
  if (hang && u.pathname !== "/propusk/") return;
  if (!u.pathname.startsWith("/propusk/")) { s.statusCode = 404; return s.end(); }
  const f = u.pathname.slice(9) || "index.html";
  try { const d = await readFile(new URL(f, root)); s.writeHead(200, { "Content-Type": T[f.split(".").pop()], "Content-Security-Policy": CSP, "Cache-Control": "no-cache" }); s.end(d); } catch { s.statusCode = 404; s.end(); }
}).listen(Number(process.argv[2]) || 8123);
