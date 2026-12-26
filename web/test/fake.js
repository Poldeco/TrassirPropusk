// Имитатор облака и сервера: форматы ответов сняты с настоящего. Работает и в тестах, и под браузером.
const KEY = "aB1$cd2$e3+f4=="; // знаки как в настоящем ключе; сервер принимает их только без перекодировки
export function fake() {
  const F = { seen: [], visits: new Map(), logins: 0, valid: "", add: "", expiry: 200, broken: {} };
  const R = (json, status = 200) => ({ status, body: typeof json === "string" ? json : JSON.stringify(json) });
  const store = body => { const v = JSON.parse(body).visitors[0]; v.guid = "g" + (F.visits.size + 1); v.created_ts = Date.now() * 1000; v.pacs.visitor_request_status = "VRS_ISSUED"; v.pacs.visitor_creator_name = "Квартира 1"; F.visits.set(v.guid, v); return v; };
  F.handle = (url, body = "") => {
    const u = new URL(url), name = u.pathname.replace(/\/$/, "").split("/").pop(); body = String(body ?? "");
    F.seen.push({ name, url, body });
    if (F.broken[name] > 0) { F.broken[name]--; return R("<h1>500 Internal Server Error</h1>", 500); }
    if (u.pathname.startsWith("/t/") && !u.pathname.startsWith(`/t/${KEY}/`)) return R("<html>403</html>", 403);
    switch (name) {
      case "home-find": return R(body.includes("u@x") ? { success: 1, homes: [{ node: "n1.cloud.trassir.com" }] } : { success: 0 });
      case "weblogin":
        if (body.includes("login=owner") && body.includes("guest_key=%7B")) return R({ success: 1, sid: "G" });
        return R(body.includes("password=p%20%2B1") ? { success: 1, sid: "O", shares_shortcut: { guest_key: { d: "1", r: "2" }, shares: [{ home_node: "n2.cloud.trassir.com", owner: "owner" }] } } : { success: 0, need_captcha: false });
      case "get": return R({ records_selected: [{ device_type: "Camera", device_guid: "C" }, { device_type: "Trassir", device_guid: "D", device_name: "Проходная" }] });
      case "want-backend": return R(body ? { XXXYYY: KEY, server: "D" } : { redirect: "https://n3.cloud.trassir.com", present_this_to_authorize: { d: "1", r: "2" } });
      case "login": if (!body.includes("password=CLOUDPLAINSID%20G&username=u%40x")) return R({ success: 0 }); F.valid = "S" + ++F.logins; return R({ sid: F.valid, success: 1 });
    }
    if (u.searchParams.get("sid") !== F.valid) return F.expiry === 403 ? R("<html>403</html>", 403) : R({ error_code: "no session", success: 0 });
    switch (name) {
      case "available-visitor-templates": return R([{ id: 5, name: "Гости на автомобиле", allowed_ids: { plate: { exp_details: { minutes: 1440 } } } }]);
      case "visitor-requests-list": return R({ updated_items: [...F.visits.values()] });
      case "visitor-request-add":
        if (F.add === "error") return R({ error_code: 2, error_message: "Номер уже занят" });
        if (F.add === "drop") return null;
        if (F.add === "empty") return R({ visitors: [] });
        if (F.add === "502") return R("", 502);
        if (F.add === "stored500") { store(body); return R("", 500); }
        return R({ visitors: [store(body)] });
      case "visitor-request-remove": { const v = JSON.parse(body).visitors[0]; F.visits.delete(v.guid); return R({ visitors: [v] }); }
    }
    return R("", 404);
  };
  F.fetch = async (url, o = {}) => { const r = F.handle(url, o.body); if (!r) throw new TypeError("Load failed"); return { status: r.status, text: async () => r.body }; };
  F.count = n => F.seen.filter(s => s.name === n).length;
  return F;
}
