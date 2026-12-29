// СКУД TRASSIR через веб-доступ облака. Порядок запросов описан в docs/protocol.md.
// Запросы идут из браузера прямо в облако TRASSIR, минуя сервер, с которого открыта страница.
export const ENTRY = "https://ru.cloud.trassir.com/";
const TRIES = 3, TEMPLATES = "available-visitor-templates";

/** badLogin: повторять вход без нового пароля нельзя, иначе облако заблокирует учётную запись. */
export class TrassirError extends Error { constructor(m, badLogin = false) { super(m); this.badLogin = badLogin; } }
/** Нет ответа: обрыв связи, истёкшее время или ответ, который браузер не показал странице. */
export class NoReply extends Error {}

const STATUS = { VRS_CREATED: ["Создана", "wait"], VRS_APPROVED: ["Одобрена, ждёт выдачи", "wait"], VRS_REJECTED: ["Отклонена", "bad"],
  VRS_ISSUED: ["Пропуск выдан", "good"], VRS_ARCHIVED: ["В архиве", ""], VRS_ACTIVATION_ERROR: ["Ошибка активации", "bad"] };
const isObj = o => o !== null && typeof o === "object" && !Array.isArray(o);
const sleep = ms => new Promise(r => setTimeout(r, ms));

/** Сервер может отдавать время в секундах, миллисекундах или микросекундах. */
export const toMillis = ts => ts > 1e14 ? Math.floor(ts / 1000) : ts > 1e11 ? ts : ts * 1000;
export const cleanPlate = s => s.replace(/[\s-]/g, "").toUpperCase();
const latin = s => [...s].map(c => { const i = "АВЕКМНОРСТХУ".indexOf(c); return i < 0 ? c : "ABEKMHOPCTXY"[i]; }).join("");

export function parseTemplates(a) {
  return a.filter(isObj).map(t => { const ids = t.allowed_ids || {}; return { id: t.id, name: t.name || "", plate: "plate" in ids, plateRequired: "plate" in ids && !("card" in ids) }; });
}

/** raw хранится целиком: сервер ждёт заявку при удалении в том же виде, в каком прислал. */
export function parseVisit(o) {
  const p = o.pacs || {}, [title, tone] = STATUS[p.visitor_request_status] || ["Статус неизвестен", ""];
  return { guid: o.guid, name: o.name || "", comment: o.comment || "", plates: (p.visitor_ids || []).filter(i => i.type === "plate").map(i => String(i.value).toUpperCase()),
    status: title, tone, templateId: p.visitor_template_id, author: p.visitor_creator_name || "", createdMs: toMillis(o.created_ts || 0), raw: o };
}

/** Помощь по номеру машины. Тот же текст в android Models.kt. */
export const PLATE_HELP = [
  ["Буквы", "Русские А В Е К М Н О Р С Т У Х или любые латинские. Заглавные или строчные, неважно."],
  ["Цифры", "От 0 до 9. Код региона вводите вместе с номером: А123ВС77."],
  ["?  Один неизвестный знак", "А123ВС?? подойдёт для А123ВС77 и А123ВС99, но не для А123ВС777."],
  ["*  Один или несколько неизвестных знаков", "А123ВС* подойдёт и для А123ВС77, и для А123ВС777."],
  ["Пробелы и дефисы", "Можно ставить, программа уберёт их сама."],
  ["Нельзя", "Другие русские буквы (Б, Г, Ж, Я и прочие), точки, запятые, косая черта и остальные знаки."],
];
export const PLATE_WARNING = "Чем больше неизвестных знаков, тем больше машин подойдёт под пропуск. Если номер известен, вводите его полностью.";

/** Текст ошибки или null, если заявку можно отправлять. Маски * и ? разрешены, как в самом TRASSIR. */
export function check(d, t) {
  const plate = cleanPlate(d.plate);
  if (!t) return "Выберите вид пропуска";
  if (!d.name.trim()) return "Укажите имя посетителя";
  if (t.plateRequired && !plate) return "Укажите номер машины";
  if (t.plate && plate && !/^[A-Z0-9АВЕКМНОРСТХУ*?]+$/.test(plate)) return "Проверьте номер машины: допустимы цифры и буквы А В Е К М Н О Р С Т У Х или латинские, а также * и ?";
  if (d.comment.length > 300) return "Примечание длиннее 300 знаков";
  return null;
}

export function draftJson(d, t) {
  const plate = cleanPlate(d.plate);
  return { name: d.name.trim(), comment: d.comment.trim(), pacs: { visitor_template_id: t.id, visitor_request_status: "VRS_UNKNOWN",
    visitor_ids: t.plate && plate ? [{ type: "plate", value: plate }] : [] } };
}

export function search(list, q) {
  const s = q.trim().toLowerCase(), plate = latin(cleanPlate(q));
  return !s ? list : list.filter(v => v.name.toLowerCase().includes(s) || v.comment.toLowerCase().includes(s) || plate && v.plates.some(p => latin(p).includes(plate)));
}

export class TrassirClient {
  #login; #password; #fetch; #pause; #session = null; #known = new Set();
  serverName = "";
  constructor(login, password, { fetch = (...a) => globalThis.fetch(...a), pause = 1000 } = {}) { this.#login = login; this.#password = password; this.#fetch = fetch; this.#pause = pause; }

  async templates() { const a = await this.#read(TEMPLATES, {}); if (!Array.isArray(a)) throw unexpected(); return parseTemplates(a); }

  async visits() {
    const o = await this.#read("visitor-requests-list", { timeout_s: 20 });
    if (!isObj(o) || !Array.isArray(o.updated_items)) throw unexpected();
    const l = o.updated_items.map(parseVisit).sort((a, b) => b.createdMs - a.createdMs);
    this.#known = new Set(l.map(v => v.guid));
    return l;
  }

  async add(d, t) {
    const json = draftJson(d, t), started = Date.now(), before = this.#known, want = parseVisit(json);
    for (let n = 1; ; n++) {
      const r = await this.#write("visitor-request-add", json);
      if (r.visitor) { const v = parseVisit(r.visitor); this.#known = new Set([...this.#known, v.guid]); return v; }
      // Ответ непонятен: смотрим, появилась ли заявка на самом деле. 10 минут запаса на разницу часов.
      const list = await this.#after(n);
      if (!list) throw new TrassirError(`Связь прервалась, неизвестно, создана ли заявка. Обновите список и проверьте. Причина: ${r.reason}.`);
      const found = list.find(v => !before.has(v.guid) && v.name === want.name && v.comment === want.comment && v.plates.join() === want.plates.join() &&
        v.templateId === want.templateId && v.createdMs > started - 600000);
      if (found) return found;
      // Повтор только при коде 500: сервер сам сообщил об отказе, и в списке заявки нет. При обрыве связи запрос мог ещё выполняться.
      if (!r.refused || n === TRIES) throw new TrassirError(`Заявка не создана: в списке её нет. Причина: ${r.reason}.`);
    }
  }

  async remove(v) {
    for (let n = 1; ; n++) {
      const r = await this.#write("visitor-request-remove", v.raw);
      if (r.visitor) return;
      const list = await this.#after(n);
      if (!list) throw new TrassirError(`Связь прервалась, неизвестно, удалена ли заявка. Обновите список и проверьте. Причина: ${r.reason}.`);
      if (!list.some(x => x.guid === v.guid)) return;
      if (!r.refused || n === TRIES) throw new TrassirError(`Заявка не удалена. Причина: ${r.reason}.`);
    }
  }

  async #after(n) { await sleep(this.#pause * n); try { return await this.visits(); } catch { return null; } }

  async #write(method, visitor) {
    const s = await this.#live();
    let r;
    try {
      r = await this.#pacs(s, method, { visitors: [visitor], language: "ru" });
      // Повтор при отвергнутой сессии безопасен: сервер точно ничего не выполнял
      if (expired(r)) r = await this.#pacs(await this.#connect(), method, { visitors: [visitor], language: "ru" });
    } catch (e) { if (e instanceof NoReply) return { reason: "нет ответа от сервера" }; throw e; }
    if (r.code !== 200) return { reason: `сервер ответил кодом ${r.code}`, refused: r.code === 500 };
    if (!isObj(r.json)) return { reason: "ответ сервера не распознан" };
    if (r.json.error_message) throw new TrassirError(String(r.json.error_message));
    if (r.json.error_code === 11) throw new TrassirError("Сервер СКУД работает в демонстрационном режиме и больше не принимает заявки");
    if (r.json.error_code) return { reason: `сервер сообщил «${r.json.error_code}»` };
    const v = r.json.visitors?.[0];
    return v?.guid ? { visitor: v } : { reason: "сервер вернул пустой ответ" };
  }

  /** Соединение через облако после ~25 с тишины устаревает. Перед записью проверяем его чтением, чтобы под отказ не попала сама заявка. */
  async #live() {
    if (!this.#session) return this.#connect();
    try { const r = await this.#pacs(this.#session, TEMPLATES, {}); if (r.code === 200 && !expired(r)) return this.#session; } catch (e) { if (!(e instanceof NoReply)) throw e; }
    return this.#connect();
  }

  async #read(method, body) {
    if (this.#session) {
      try { const r = await this.#pacs(this.#session, method, body); if (r.code === 200 && !expired(r)) return r.json; } catch (e) { if (!(e instanceof NoReply)) throw e; }
    }
    const s = await this.#connect();
    if (method === TEMPLATES) return s.templates; // уже получены при входе
    let r = await this.#pacs(s, method, body);
    if (r.code === 500) { await sleep(this.#pause); r = await this.#pacs(await this.#connect(), method, body); }
    if (expired(r)) throw new TrassirError("У этой учётной записи нет доступа к заявкам на пропуск");
    if (r.code !== 200) throw new TrassirError(`Сервер СКУД не ответил (код ${r.code}). Попробуйте позже.`);
    return r.json;
  }

  // sid передаём в адресе: cookie чужого сайта страница поставить не может, а сервер принимает оба способа
  #pacs(s, method, body) { return this.#call(`${s.root}s/pacs/${method}?sid=${encodeURIComponent(s.sid)}`, JSON.stringify(body)); }

  /** Вход: свой узел облака, узлы владельцев расшаренных серверов, затем сам сервер. */
  async #connect() {
    this.#session = null;
    const home = obj(await this.#call(ENTRY + "home-find", JSON.stringify({ user: this.#login }))).homes?.[0];
    if (!home) throw new TrassirError("Учётная запись не найдена. Проверьте логин.", true);
    const own = node(home.node), me = obj(await this.#call(own + "weblogin", form({ login: this.#login, password: this.#password })));
    if (me.need_captcha) throw new TrassirError("Облако TRASSIR просит подтвердить вход. Войдите один раз на ru.cloud.trassir.com в браузере и повторите.", true);
    if (me.two_fa_required === 1) throw new TrassirError("В учётной записи включён вход с кодом подтверждения. Программа его не поддерживает.", true);
    if (me.success !== 1 || !me.sid) throw new TrassirError("Неверный логин или пароль", true);

    const nodes = [], sh = me.shares_shortcut;
    for (const s of sh?.shares || []) {
      const url = node(s.home_node), r = obj(await this.#call(url + "weblogin", form({ recaptcha: "", client: "Mobile Trassir Client for Android",
        guest_key: JSON.stringify(sh.guest_key || {}), oauth_key: "", login: s.owner, password: "" })));
      if (r.sid) nodes.push([url, r.sid]);
    }
    nodes.push([own, me.sid]);

    let found = false;
    for (const [url, sid] of nodes) {
      const q = { category: "devices", fields: ["device_name", "device_id", "device_guid", "device_type"] };
      const devices = obj(await this.#call(`${url}get/?sid=${encodeURIComponent(sid)}`, JSON.stringify(q))).records_selected || [];
      for (const d of devices.filter(d => d.device_type === "Trassir")) {
        found = true;
        // Серверов может быть несколько, нужен тот, где этой записи доступны заявки
        try {
          const s = await this.#open(url, sid, d.device_guid);
          if (!s) continue;
          const r = await this.#twice(() => this.#pacs(s, TEMPLATES, {}));
          if (r.code !== 200 || !Array.isArray(r.json)) continue;
          s.templates = r.json; this.serverName = d.device_name || ""; this.#session = s;
          return s;
        } catch (e) { if (!(e instanceof NoReply)) throw e; }
      }
    }
    throw new TrassirError(found ? "Сервер СКУД сейчас недоступен или у вас нет прав на заявки" : "В учётной записи нет ни одного сервера TRASSIR");
  }

  async #open(url, sid, guid) {
    let at = url, a = (await this.#call(`${url}want-backend?trassir_guid=${encodeURIComponent(guid)}&sid=${encodeURIComponent(sid)}`)).json;
    if (isObj(a) && a.redirect && a.present_this_to_authorize) { at = node(a.redirect); a = (await this.#call(at + "want-backend", JSON.stringify(a.present_this_to_authorize))).json; }
    if (!isObj(a) || !a.XXXYYY) return null;
    // Ключ вставляем как есть: знаки $ + = в перекодированном виде сервер отвергает с кодом 403
    if (!/^[\w$+=.~!*,:;@-]+$/.test(a.XXXYYY) || /^\.+$/.test(a.XXXYYY)) throw unexpected();
    const root = `${at}t/${a.XXXYYY}/`;
    const r = await this.#twice(() => this.#call(root + "login", form({ password: "CLOUDPLAINSID " + sid, username: this.#login })));
    return r.json?.sid ? { root, sid: r.json.sid } : null;
  }

  async #twice(f) { const r = await f(); if (r.code !== 500) return r; await sleep(this.#pause); return f(); }

  // Тип text/plain или form: на другие облако не отвечает на предварительный запрос браузера (OPTIONS)
  async #call(url, body) {
    const stop = new AbortController(), timer = setTimeout(() => stop.abort(), 30000);
    try {
      const r = await this.#fetch(url, { method: body === undefined ? "GET" : "POST", signal: stop.signal, credentials: "omit", referrerPolicy: "no-referrer", cache: "no-store",
        ...(body === undefined ? {} : { body: String(body), headers: { "Content-Type": body instanceof String ? "application/x-www-form-urlencoded" : "text/plain" } }) });
      const text = await r.text();
      let json = ""; try { json = JSON.parse(text); } catch { /* страница ошибки вместо данных */ }
      return { code: r.status, json };
    } catch { throw new NoReply("Нет связи с облаком TRASSIR. Проверьте интернет."); } finally { clearTimeout(timer); }
  }
}

/** Об истёкшей сессии сервер сообщает с кодом 200: {"error_code":"no session","success":0}. */
const expired = r => r.code === 403 || r.code === 200 && isObj(r.json) && (r.json.error_code === "no session" || r.json.login_required === true);
const unexpected = () => new TrassirError("Сервер ответил в неизвестном виде. Возможно, TRASSIR обновили, программе нужна доработка.");
const obj = r => { if (!isObj(r.json)) throw new TrassirError(`Облако TRASSIR не ответило (код ${r.code}). Попробуйте позже.`); return r.json; };

/** Пробел обязательно %20: «+» сервер TRASSIR не понимает. String-объект отличает форму от простого текста. */
const form = o => new String(Object.entries(o).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join("&"));

/** Пароль и сессии уходят только на узлы TRASSIR и только по HTTPS. */
export function node(host) {
  const u = new URL(`https://${String(host).replace(/^.*:\/\//, "").replace(/\/+$/, "")}/`);
  if (!u.hostname.endsWith(".trassir.com") || u.username || u.pathname !== "/") throw new TrassirError("Облако указало неизвестный адрес, вход остановлен");
  return u.href;
}
