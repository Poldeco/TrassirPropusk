// Логин и пароль хранятся только на этом устройстве, зашифрованные ключом, который браузер не отдаёт наружу.
const open = () => new Promise((ok, no) => {
  const r = indexedDB.open("propusk", 1);
  r.onupgradeneeded = () => r.result.createObjectStore("kv"); r.onsuccess = () => ok(r.result); r.onerror = () => no(r.error);
});
async function kv(mode, f) {
  const db = await open();
  try { return await new Promise((ok, no) => { const t = db.transaction("kv", mode), r = f(t.objectStore("kv")); t.oncomplete = () => ok(r?.result); t.onerror = t.onabort = () => no(t.error); }); } finally { db.close(); }
}
export async function loadLogin() {
  try {
    const [key, box] = [await kv("readonly", s => s.get("key")), await kv("readonly", s => s.get("login"))];
    return key && box ? JSON.parse(new TextDecoder().decode(await crypto.subtle.decrypt({ name: "AES-GCM", iv: box.iv }, key, box.data))) : null;
  } catch { return null; }
}
/** false: устройство не даёт хранить данные (например, частный просмотр). */
export async function saveLogin(login, password) {
  try {
    const key = await crypto.subtle.generateKey({ name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]), iv = crypto.getRandomValues(new Uint8Array(12));
    const data = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, new TextEncoder().encode(JSON.stringify({ login, password })));
    await kv("readwrite", s => { s.put(key, "key"); s.put({ iv, data }, "login"); });
    navigator.storage?.persist?.().catch(() => {});
    return true;
  } catch { return false; }
}
export const forgetLogin = () => kv("readwrite", s => s.clear()).catch(() => {});

export const pref = {
  get(k) { try { return localStorage.getItem("propusk." + k) || ""; } catch { return ""; } },
  set(k, v) { try { localStorage.setItem("propusk." + k, v); } catch { /* хранить негде */ } }
};
