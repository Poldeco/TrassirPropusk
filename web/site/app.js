import { TrassirClient, check, search, PLATE_HELP, PLATE_WARNING } from "./trassir.js";
import { photo } from "./photo.js";
import { loadLogin, saveLogin, forgetLogin, pref } from "./store.js";

const VERSION = "версия 1.7.0", CONTACT = "Hacuna_matata_73", RECOVERY = "https://ru.cloud.trassir.com/user-forgot-password";
const S = { screen: "login", guid: "", busy: false, error: "", login: "", password: "", saved: false, templates: [], visits: [], loaded: false, server: "", draft: {}, query: "", name: pref.get("name") };
let client = null, refreshed = 0, splash = true;
const app = document.getElementById("app");

// ---------- разметка: только через узлы и textContent, чужой текст не может стать кодом
function h(tag, props = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) if (k.startsWith("on")) e.addEventListener(k.slice(2), v); else if (k in e && typeof v !== "string") e[k] = v; else if (v !== false) e.setAttribute(k, v);
  e.append(...kids.flat().filter(k => k !== null && k !== undefined && k !== false && k !== "")); return e;
}
const ICONS = { back: "M20 11H7.8l5.6-5.6L12 4l-8 8 8 8 1.4-1.4L7.8 13H20z", refresh: "M17.65 6.35A8 8 0 1 0 19.73 14h-2.08A6 6 0 1 1 12 6c1.66 0 3.14.69 4.22 1.78L13 11h7V4z",
  settings: "M19.14 12.94a7 7 0 0 0 0-1.88l2.03-1.58a.5.5 0 0 0 .12-.61l-1.92-3.32a.5.5 0 0 0-.59-.22l-2.39.96a7 7 0 0 0-1.62-.94l-.36-2.54a.5.5 0 0 0-.48-.41h-3.84a.5.5 0 0 0-.47.41l-.36 2.54a7 7 0 0 0-1.62.94l-2.39-.96a.5.5 0 0 0-.59.22L2.74 8.87a.5.5 0 0 0 .12.61l2.03 1.58a7 7 0 0 0 0 1.88l-2.03 1.58a.5.5 0 0 0-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54a7 7 0 0 0 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32a.5.5 0 0 0-.12-.61zM12 15.6a3.6 3.6 0 1 1 0-7.2 3.6 3.6 0 0 1 0 7.2z",
  exit: "M17 7l-1.41 1.41L18.17 11H8v2h10.17l-2.58 2.58L17 17l5-5zM4 5h8V3H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h8v-2H4z", share: "M16 5l-1.4 1.4L13 4.8V16h-2V4.8L9.4 6.4 8 5l4-4zm4 5v11a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2h3v2H6v11h12V10h-3V8h3a2 2 0 0 1 2 2z" };
function icon(n) { const s = document.createElementNS("http://www.w3.org/2000/svg", "svg"), p = document.createElementNS(s.namespaceURI, "path"); s.setAttribute("viewBox", "0 0 24 24"); s.setAttribute("aria-hidden", "true"); p.setAttribute("d", ICONS[n]); s.append(p); return s; }
const iconButton = (n, label, on, cls = "") => h("button", { type: "button", "aria-label": label, title: label, class: cls, disabled: S.busy && n !== "back", onclick: on }, icon(n));
const header = (title, sub, back, ...actions) => h("header", {}, back && iconButton("back", "Назад", goBack, "back"), h("div", { class: "t" }, h("h1", {}, title), sub && h("small", {}, sub)), actions);
const field = (label, value, on, props = {}, tag = "input") => h("label", { class: "field" }, h("span", {}, label), Object.assign(h(tag, { disabled: S.busy, autocomplete: "off", maxlength: "100", oninput: e => on(e.target.value), ...props }), { value }));
const errorText = () => S.error && h("p", { class: "error", role: "alert" }, S.error);
const big = text => h("button", { class: "big", disabled: S.busy }, S.busy ? "Подождите…" : text);
const page = (head, ...body) => app.replaceChildren(head, S.busy ? h("div", { class: "bar", role: "progressbar", "aria-label": "Загрузка" }) : "", ...body);
const submit = f => e => { e.preventDefault(); document.activeElement?.blur(); f(); };
const date = ms => ms > 0 ? new Date(ms).toLocaleString("ru-RU", { day: "2-digit", month: "2-digit", year: "numeric", hour: "2-digit", minute: "2-digit" }).replace(",", "") : "";
const names = { autocapitalize: "words" };

const SCREENS = {
  login() {
    page(header("Заказ пропусков", VERSION), h("main", {}, installHint(),
      h("p", {}, "Введите логин и пароль, с которыми вы входите в TRASSIR."),
      h("form", { class: "form", onsubmit: submit(signIn) },
        field("Логин", S.login, v => S.login = v, { type: "email", inputmode: "email", name: "username", autocomplete: "username", autocapitalize: "none", autocorrect: "off", spellcheck: "false" }),
        field("Пароль", S.password, v => S.password = v, { type: "password", name: "password", autocomplete: "current-password" }),
        errorText(), big("Войти")),
      h("a", { class: "text link", href: RECOVERY, target: "_blank", rel: "noopener noreferrer" }, "Забыли пароль?"),
      h("p", { class: "hint" }, "Логин и пароль запоминаются только на этом устройстве в зашифрованном виде и отправляются только в TRASSIR."),
      S.saved && h("button", { class: "text", type: "button", disabled: S.busy, onclick: forget }, "Забыть логин и пароль")));
    app.querySelector("form").noValidate = true;
  },
  list() {
    const list = h("div", { class: "list" }), empty = h("p", { class: "hint" });
    const fill = () => {
      const shown = search(S.visits, S.query);
      list.replaceChildren(...shown.map(v => h("button", { class: "card", type: "button", onclick: () => go("card", { guid: v.guid }) },
        h("div", {}, h("b", {}, v.name), h("time", {}, date(v.createdMs))), h("span", {}, v.plates.join(", ")), h("span", { class: v.tone }, v.status))));
      empty.textContent = !S.loaded || shown.length ? "" : !S.templates.length ? "Вам не назначен ни один вид пропуска. Обратитесь к администратору СКУД." : S.query.trim() ? "Ничего не найдено" : "Заявок пока нет";
    };
    fill();
    page(header("Заявки на пропуск", [S.server, VERSION].filter(Boolean).join(" · "), false, iconButton("refresh", "Обновить", refresh), iconButton("settings", "Настройки", () => go("settings")), iconButton("exit", "Выйти", leave)),
      h("main", { class: "wide" }, errorText(), S.visits.length > 0 && field("Поиск", S.query, v => { S.query = v; fill(); }, { type: "search", placeholder: "Имя или номер машины", disabled: false }), empty, list),
      S.templates.length && !S.busy ? h("button", { class: "fab", type: "button", onclick: startNew }, "+  Заказать пропуск") : "");
  },
  new() {
    const d = S.draft, t = S.templates.find(x => x.id === d.templateId);
    const kinds = h("select", { disabled: S.busy, onchange: e => { d.templateId = Number(e.target.value); S.error = ""; render(); } }, !t && h("option", { value: "0" }, "Выберите"), S.templates.map(x => h("option", { value: String(x.id), selected: x === t }, x.name)));
    page(header("Новый пропуск", "", true), h("main", {}, h("form", { class: "form", onsubmit: submit(send) },
      h("label", { class: "field" }, h("span", {}, "Вид пропуска"), kinds),
      field("Имя посетителя", d.name, v => d.name = v, names),
      t?.plate && field(t.plateRequired ? "Номер машины" : "Номер машины (если есть)", d.plate, v => d.plate = v, { placeholder: "А123ВС77", maxlength: "20", autocapitalize: "characters", autocorrect: "off", spellcheck: "false" }),
      t?.plate && h("button", { class: "text left", type: "button", onclick: plateHelp }, "Какие знаки можно вводить?"),
      field("Примечание (необязательно)", d.comment, v => d.comment = v, { maxlength: "300", rows: "2", autocapitalize: "sentences" }, "textarea"),
      errorText(), big("Отправить заявку"))));
  },
  settings() {
    let name = S.name;
    page(header("Настройки", VERSION, true), h("main", {}, h("form", { class: "form", onsubmit: submit(() => { saveName(name); home("Настройки сохранены"); }) },
      field("Имя для заявок", name, v => name = v, names), h("p", { class: "hint" }, "Подставляется в каждую новую заявку. В самой заявке его можно изменить."), big("Сохранить")),
      h("hr"), h("h3", {}, "Вопросы и помощь"), h("button", { class: "outline", type: "button", onclick: plateHelp }, "Как вводить номер машины"), h("a", { class: "outline", href: "https://t.me/" + CONTACT, target: "_blank", rel: "noopener noreferrer" }, "Telegram: @" + CONTACT)));
  },
  card() {
    const v = S.visits.find(x => x.guid === S.guid);
    if (!v) { S.screen = "list"; return SCREENS.list(); }
    const line = (l, t) => t && h("div", { class: "line" }, h("span", {}, l), t);
    page(header("Заявка", "", true), h("main", {}, h("h2", {}, v.name), h("b", { class: v.tone }, v.status), line("Номер машины", v.plates.join(", ")), line("Вид пропуска", S.templates.find(t => t.id === v.templateId)?.name),
      line("Примечание", v.comment), line("Кто заказал", v.author), line("Создана", date(v.createdMs)), errorText(),
      h("button", { class: "outline bad", type: "button", disabled: S.busy, onclick: () => confirmBox("Удалить заявку?", `Посетитель «${v.name}» не сможет пройти по этому пропуску.`, "Удалить", () => remove(v)) }, S.busy ? "Подождите…" : "Удалить заявку")));
  }
};
const render = () => SCREENS[S.screen]();

// ---------- переходы: жест «назад» и кнопка работают через историю браузера
function go(screen, extra = {}) { document.querySelector(".toast")?.remove(); Object.assign(S, { screen, error: "" }, extra); history.pushState({ sub: true }, ""); render(); scrollTo(0, 0); }
function goBack() { if (history.state?.sub) history.back(); else home(); }
function home(message) { S.screen = "list"; S.error = ""; if (history.state?.sub) history.back(); render(); if (message) toast(message); }
addEventListener("popstate", () => { if (S.screen !== "login" && S.screen !== "list") { S.screen = "list"; S.error = ""; render(); } });

// ---------- действия
async function run(work, done) {
  if (S.busy) return;
  S.busy = true; S.error = ""; const at = S.screen; render();
  try { const r = await work(); S.busy = false; await done(r); }
  catch (e) {
    S.busy = false;
    const text = e?.message && (e.name === "Error") ? e.message : "Не удалось разобрать ответ сервера";
    // Пароль сменили: просим новый, а не стучимся со старым
    if (e?.badLogin) { pref.set("out", "1"); client = null; S.screen = "login"; }
    S.error = text; if (S.screen !== at && !e?.badLogin) { toast(text); S.error = ""; }
  }
  render();
}
const loadAll = async c => [await c.templates(), await c.visits()];
function show(c, [t, v]) { Object.assign(S, { templates: t, visits: v, loaded: true, server: c.serverName }); refreshed = Date.now(); }

function signIn() {
  const login = S.login.trim(), password = S.password;
  if (!login || !password) { S.error = "Введите логин и пароль"; return render(); }
  const c = new TrassirClient(login, password);
  return run(() => loadAll(c), async r => { S.saved = await saveLogin(login, password); pref.set("out", ""); client = c; show(c, r); S.screen = "list"; setTimeout(askName); });
}
const refresh = () => client && run(() => loadAll(client), r => show(client, r));
function startNew() { go("new", { draft: { templateId: S.templates.length === 1 ? S.templates[0].id : 0, name: S.name, plate: "", comment: "" } }); }
function send() {
  const t = S.templates.find(x => x.id === S.draft.templateId), e = check(S.draft, t);
  if (e) { S.error = e; return render(); }
  return run(() => client.add(S.draft, t), v => { S.visits = [v, ...S.visits.filter(x => x.guid !== v.guid)]; home("Заявка отправлена"); });
}
const remove = v => run(() => client.remove(v), () => { S.visits = S.visits.filter(x => x.guid !== v.guid); home("Заявка удалена"); });
function leave() {
  confirmBox("Выйти из учётной записи?", "Логин и пароль останутся в полях входа, вводить их заново не придётся. Стереть их можно на экране входа.", "Выйти",
    () => { pref.set("out", "1"); client = null; Object.assign(S, { screen: "login", templates: [], visits: [], loaded: false, server: "", query: "", error: "" }); render(); });
}
async function forget() { await forgetLogin(); Object.assign(S, { login: "", password: "", saved: false, error: "" }); render(); }
function saveName(n) { S.name = n.trim(); pref.set("name", S.name); }

// ---------- окна и подсказки
function box(...kids) { const d = h("dialog", {}, ...kids); d.addEventListener("close", () => d.remove()); document.body.append(d); d.showModal(); return d; }
function confirmBox(title, text, action, run) {
  const d = box(h("form", { onsubmit: e => { e.preventDefault(); d.close(); run(); } }, h("h2", {}, title), h("p", {}, text), h("div", { class: "row" }, h("button", { class: "text", type: "button", onclick: () => d.close() }, "Отмена"), h("button", { class: "text" }, action))));
}
/** Окно, а не отдельный экран: начатая заявка остаётся на месте. */
function plateHelp() {
  const d = box(h("form", { onsubmit: e => { e.preventDefault(); d.close(); } }, h("h2", {}, "Номер машины"), PLATE_HELP.map(([sign, text]) => h("p", {}, h("b", {}, sign), h("br"), text)),
    h("p", { class: "wait" }, PLATE_WARNING), h("div", { class: "row" }, h("button", { class: "text" }, "Понятно"))));
  // Браузер ставит фокус на кнопку внизу и прокручивает к ней, а читать начинают сверху
  d.tabIndex = -1; d.focus({ preventScroll: true }); d.scrollTop = 0;
}
/** Пока имя не задано, просим его при каждом открытии программы. */
function askName() {
  if (S.name || splash || !client || S.screen !== "list" || document.querySelector("dialog")) return;
  let name = ""; const save = h("button", { class: "text", disabled: true }, "Сохранить");
  const d = box(h("form", { onsubmit: e => { e.preventDefault(); if (!name.trim()) return; saveName(name); d.close(); toast("Имя сохранено"); } }, h("h2", {}, "Введите имя"),
    field("Имя для заявок", "", v => { name = v; save.disabled = !v.trim(); }, { ...names, placeholder: "Например, Иван", disabled: false }),
    h("p", { class: "hint" }, "Имя нужно в каждой заявке на пропуск. Введите его один раз, дальше оно будет подставляться само. Изменить имя можно в настройках."),
    h("div", { class: "row" }, h("button", { class: "text", type: "button", onclick: () => d.close() }, "Позже"), save)));
}
function toast(text) { document.querySelector(".toast")?.remove(); const t = h("div", { class: "toast", role: "status" }, text); document.body.append(t); setTimeout(() => t.remove(), 3500); }

/** Программа с иконки и Safari хранят данные отдельно, поэтому просим установить её до входа. */
function installHint() {
  const ios = /iPhone|iPad|iPod/.test(navigator.userAgent) || navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1;
  if (!ios || navigator.standalone || matchMedia("(display-mode: standalone)").matches) return null;
  return h("section", { class: "install" }, h("h3", {}, "Сначала поставьте программу на экран"), h("ol", {}, h("li", {}, "Откройте эту страницу в Safari."), h("li", {}, "Нажмите ", icon("share"), " «Поделиться»."), h("li", {}, "Выберите «На экран „Домой“» и «Добавить».")),
    h("p", { class: "hint" }, "Дальше запускайте программу с иконки и входите уже в ней."));
}

function showSplash() {
  const now = new Date(), n = Number(pref.get("launch")) || 0; pref.set("launch", String((n + 1) % 1000));
  const el = h("button", { class: "splash", type: "button", "aria-label": "Закрыть заставку" }, h("div", { class: "ph" }, h("img", { src: `img/splash_${photo(now.getMonth() + 1, now.getHours() * 60 + now.getMinutes(), n)}.webp`, alt: "" })),
    h("div", { class: "ti" }, h("b", {}, "Заказ пропусков"), h("i"), h("small", {}, VERSION)));
  const close = () => { if (!splash) return; splash = false; el.classList.add("off"); setTimeout(() => el.remove(), 400); askName(); };
  el.addEventListener("click", close); setTimeout(close, 2200); document.body.append(el);
}

/** Возврат в программу: обновляем только заявки и не чаще раза в 30 секунд. */
document.addEventListener("visibilitychange", () => {
  if (document.visibilityState !== "visible" || !client) return;
  askName();
  if (S.screen === "list" && !S.busy && Date.now() - refreshed > 30000) run(() => client.visits(), v => { S.visits = v; refreshed = Date.now(); });
});

history.replaceState(null, "");
showSplash(); render();
const saved = await loadLogin();
if (saved) {
  Object.assign(S, { login: saved.login, password: saved.password, saved: true });
  if (!pref.get("out")) { client = new TrassirClient(saved.login, saved.password); S.screen = "list"; refresh(); } else render();
}
if ("serviceWorker" in navigator) navigator.serviceWorker.register("sw.js").catch(() => {});
