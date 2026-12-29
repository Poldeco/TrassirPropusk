import { readFileSync } from "node:fs";
import test from "node:test";
import assert from "node:assert/strict";
import { PLATE_HELP, TrassirClient, check, cleanPlate, node, parseVisit, search, toMillis } from "../site/trassir.js";
import { photo } from "../site/photo.js";
import { fake } from "./fake.js";

const draft = { templateId: 5, name: " Пётр ", plate: "а123 вс-77", comment: "документы" };
const make = (p = "p +1", l = "u@x") => { const F = fake(); return [F, new TrassirClient(l, p, { fetch: F.fetch, pause: 0 })]; };
const ready = async () => { const [F, c] = make(); const [t] = await c.templates(); return [F, c, t]; };
const fails = async p => { try { await p; } catch (e) { return e; } assert.fail("ошибки не было"); };

test("полный цикл", async () => {
  const [F, c, t] = await ready();
  assert.deepEqual(t, { id: 5, name: "Гости на автомобиле", plate: true, plateRequired: true }); assert.equal(c.serverName, "Проходная");
  const v = await c.add(draft, t);
  assert.equal(v.name, "Пётр"); assert.deepEqual(v.plates, ["А123ВС77"]); assert.equal(v.status, "Пропуск выдан");
  assert.equal((await c.visits())[0].guid, v.guid); await c.remove(v); assert.equal((await c.visits()).length, 0); assert.equal(F.logins, 1);
  assert.ok(!F.seen.some(s => s.url.includes("access-point")));
});
test("неверный пароль: одна попытка", async () => { const [F, c] = make("x"); assert.ok((await fails(c.templates())).badLogin); assert.equal(F.count("weblogin"), 1); });
test("неизвестный логин", async () => { const [F, c] = make("p +1", "zz"); assert.ok((await fails(c.templates())).badLogin); assert.equal(F.count("weblogin"), 0); });
test("при открытии нет лишних запросов", async () => {
  const [F, c] = await ready(); await c.visits();
  assert.deepEqual(F.seen.filter(s => s.url.includes("/t/")).map(s => s.name), ["login", "available-visitor-templates", "visitor-requests-list"]);
});
for (const code of [200, 403]) test("истёкшая сессия обновляется, код " + code, async () => {
  const [F, c, t] = await ready(); F.expiry = code;
  F.valid = "other"; assert.equal((await c.visits()).length, 0);
  F.valid = "other"; const v = await c.add(draft, t); assert.equal(F.visits.size, 1); assert.equal(F.count("visitor-request-add"), 1);
  F.valid = "other"; await c.remove(v); assert.equal(F.visits.size, 0); assert.equal(F.logins, 4);
});
test("устаревшее соединение обновляется до записи", async () => {
  const [F, c, t] = await ready(); F.broken["available-visitor-templates"] = 1; await c.add(draft, t);
  assert.equal(F.count("visitor-request-add"), 1); assert.equal(F.logins, 2);
});
for (const [mode, why] of [["drop", "нет ответа"], ["502", "502"], ["empty", "пустой"]]) test("без повтора при неясном ответе: " + mode, async () => {
  const [F, c, t] = await ready(); F.add = mode; const e = await fails(c.add(draft, t));
  assert.match(e.message, /не создана/); assert.ok(e.message.includes(why)); assert.equal(F.count("visitor-request-add"), 1);
});
test("временный код 500 повторяется", async () => { const [F, c, t] = await ready(); F.broken["visitor-request-add"] = 2; await c.add(draft, t); assert.equal(F.visits.size, 1); assert.equal(F.count("visitor-request-add"), 3); });
test("постоянный код 500: три попытки", async () => { const [F, c, t] = await ready(); F.broken["visitor-request-add"] = 99; assert.match((await fails(c.add(draft, t))).message, /500/); assert.equal(F.count("visitor-request-add"), 3); });
test("создана несмотря на 500: без повтора", async () => { const [F, c, t] = await ready(); F.add = "stored500"; assert.equal((await c.add(draft, t)).guid, "g1"); assert.equal(F.count("visitor-request-add"), 1); });
test("прежняя такая же заявка не принимается за новую", async () => { const [F, c, t] = await ready(); await c.add(draft, t); F.add = "502"; assert.match((await fails(c.add(draft, t))).message, /не создана/); });
test("удаление повторяется после 500", async () => { const [F, c, t] = await ready(); const v = await c.add(draft, t); F.broken["visitor-request-remove"] = 1; await c.remove(v); assert.equal(F.visits.size, 0); });
test("ошибка сервера показана", async () => { const [F, c, t] = await ready(); F.add = "error"; assert.equal((await fails(c.add(draft, t))).message, "Номер уже занят"); });
test("чужой адрес отвергнут", () => {
  assert.equal(node("a.trassir.com"), "https://a.trassir.com/"); assert.equal(node("https://a.trassir.com/"), "https://a.trassir.com/");
  for (const h of ["evil.com", "trassir.com.evil.com", "eviltrassir.com", "evil.com/a.trassir.com", "a.trassir.com@evil.com", "a.trassir.com/x"]) assert.throws(() => node(h), undefined, h);
});
test("помощь по номеру не расходится с проверкой", () => {
  const ok = plate => check({ name: "Иван", plate, comment: "" }, { id: 1, plate: true, plateRequired: true }) === null, all = PLATE_HELP.flatMap(x => x[1].match(/А123ВС[0-9*?]+/g) || []);
  for (const p of ["А123ВС77", "А123ВС??", "А123ВС*"]) assert.ok(all.includes(p), p);
  for (const p of [...all, ..."АВЕКМНОРСТУХABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789", "а123вс77", "А 123 ВС-77"]) assert.ok(ok(p), p);
  for (const p of ["Б1", "Г1", "Ж1", "Я1", "А.1", "А,1", "А/1", "А_1", "А#1"]) assert.ok(!ok(p), p);
  const kt = readFileSync(new URL("../../android/app/src/main/java/com/poldeco/propusk/Models.kt", import.meta.url), "utf8");
  for (const [a, b] of PLATE_HELP) assert.ok(kt.includes(`"${a}" to "${b}"`), "тексты Android и веб совпадают: " + a);
});
test("правила формы и маски", () => {
  const t = { id: 1, plate: true, plateRequired: true }, d = { name: "Иван", plate: "", comment: "" };
  assert.equal(check(d, t), "Укажите номер машины"); assert.equal(check({ ...d, plate: "а1*?" }, t), null); assert.equal(check({ ...d, plate: "а1*?", name: " " }, t), "Укажите имя посетителя");
  assert.match(check({ ...d, plate: "Щ1" }, t), /Проверьте/); assert.equal(check(d, null), "Выберите вид пропуска"); assert.equal(check(d, { ...t, plateRequired: false }), null); assert.equal(cleanPlate("а 1-в"), "А1В");
});
test("время и поиск", () => {
  assert.equal(toMillis(1798232276118383), 1798232276118); assert.equal(toMillis(1798232276), 1798232276000);
  const v = parseVisit({ guid: "1", name: "Иван", pacs: { visitor_ids: [{ type: "plate", value: "А123ВС77" }] } });
  for (const q of ["", "ива", "a123b", "а123в"]) assert.equal(search([v], q).length, 1, q); assert.equal(search([v], "zzz").length, 0);
});
test("фото заставки по сезону и свету", () => {
  for (const m of [12, 1, 2]) assert.equal(photo(m, 720, 0), "winter");
  for (let m = 3; m <= 11; m++) { assert.equal(photo(m, 0, 0), "night"); assert.equal(photo(m, 720, 0), "day1"); assert.equal(photo(m, 720, 1), "day2"); }
  assert.equal(photo(6, 1200, 0), "day1"); assert.equal(photo(11, 1020, 0), "night");
});
