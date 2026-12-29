"""Экраны в настоящем браузере: python test/ui.py <папка снимков> <webkit|chromium> [размер]. Нужен запущенный test/serve.js."""
import json, sys, urllib.request
from playwright.sync_api import sync_playwright
OUT, ENG = sys.argv[1], sys.argv[2]
B = "http://localhost:8123"
def api(p, d=None): return urllib.request.urlopen(urllib.request.Request(B + p, data=json.dumps(d or {}).encode())).read().decode()
def route(r):
    x = json.loads(api("/__fake", {"url": r.request.url, "body": r.request.post_data or ""}))
    if not x: return r.abort()
    r.fulfill(status=x["status"], body=x["body"], headers={"Access-Control-Allow-Origin": "*", "Content-Type": "text/plain"})
bad = []
def ok(name, c):
    print(("ok   " if c else "FAIL ") + name)
    if not c: bad.append(name)
with sync_playwright() as p:
    br = getattr(p, ENG).launch()
    iph = {k: v for k, v in p.devices["iPhone 13"].items() if k != "default_browser_type"}
    api("/__reset")
    ctx = br.new_context(**iph, locale="ru-RU", service_workers="block"); ctx.set_default_timeout(6000); ctx.route("https://*.trassir.com/**", route)
    errs = []
    def page():
        g = ctx.new_page(); g.on("pageerror", lambda e: errs.append("page: " + str(e))); g.on("console", lambda m: errs.append(m.text) if m.type == "error" else None); return g
    g = page(); g.goto(B + "/propusk/"); shot = lambda n: g.screenshot(path=f"{OUT}/{ENG}_{n}.png")
    g.wait_for_timeout(500); shot("00_splash"); g.wait_for_selector(".splash", state="detached")
    ok("подсказка установки", g.locator(".install").count() == 1); shot("01_login")
    ok("восстановление пароля", g.get_by_role("link", name="Забыли пароль?").get_attribute("href") == "https://ru.cloud.trassir.com/user-forgot-password")
    g.get_by_role("button", name="Войти").click(); ok("пустой вход", g.locator(".error").inner_text() == "Введите логин и пароль")
    g.get_by_label("Логин").fill("u@x"); g.get_by_label("Пароль").fill("wrong"); g.get_by_role("button", name="Войти").click()
    g.get_by_text("Неверный логин или пароль").wait_for(); shot("02_wrong")
    g.get_by_label("Пароль").fill("p +1"); g.get_by_role("button", name="Войти").click()
    g.get_by_role("dialog").wait_for(); shot("03_name"); g.get_by_label("Имя для заявок").fill("Павел"); g.get_by_role("button", name="Сохранить").click()
    g.get_by_text("Заявок пока нет").wait_for(); shot("04_empty")
    g.get_by_role("button", name="Заказать пропуск").click()
    ok("имя подставлено", g.get_by_label("Имя посетителя").input_value() == "Павел")
    g.get_by_role("button", name="Отправить заявку").click(); g.get_by_text("Укажите номер машины", exact=True).wait_for()
    g.get_by_label("Номер машины").fill("а123вс*"); g.get_by_label("Примечание").fill("<b>тест</b>"); shot("05_new")
    g.get_by_role("button", name="Какие знаки можно вводить?").click(); g.get_by_role("dialog").get_by_text("Один неизвестный знак").wait_for(); shot("05_help"); ok("помощь открыта с начала", g.evaluate("document.querySelector('dialog').scrollTop") == 0); g.get_by_role("button", name="Понятно").click(); g.wait_for_selector("dialog", state="detached")
    ok("помощь не стирает заявку", g.get_by_label("Номер машины").input_value() == "а123вс*" and g.get_by_label("Примечание").input_value() == "<b>тест</b>")
    g.get_by_role("button", name="Отправить заявку").click(); g.get_by_text("Заявка отправлена").wait_for()
    g.get_by_text("А123ВС*").wait_for(); g.wait_for_timeout(300); shot("06_list")
    g.get_by_label("Поиск").fill("нет такого"); g.get_by_text("Ничего не найдено").wait_for(); g.get_by_label("Поиск").fill("a123"); ok("поиск латиницей", g.locator(".card").count() == 1); g.get_by_label("Поиск").fill("")
    g.locator(".card").click(); g.get_by_text("<b>тест</b>").wait_for(); ok("метка примечания текстом", True); shot("07_card")
    g.go_back(); g.locator(".card").wait_for(); ok("жест назад", True)
    g.get_by_role("button", name="Настройки").click(); shot("08_settings"); ok("контакт", g.locator("a.outline").get_attribute("href") == "https://t.me/Hacuna_matata_73")
    g.get_by_role("button", name="Как вводить номер машины").click(); ok("помощь из настроек", g.get_by_role("dialog").count() == 1); g.get_by_role("button", name="Понятно").click()
    g.get_by_role("button", name="Назад").click(); g.locator(".card").wait_for()
    # новое открытие: сохранённый вход
    g.close(); n = len(json.loads(api("/__seen"))); g = page(); g.goto(B + "/propusk/"); g.locator(".card").wait_for(); ok("вход запомнен", len(json.loads(api("/__seen"))) > n)
    ok("пароль не лежит открыто", "p +1" not in g.evaluate("JSON.stringify(localStorage)")); g.wait_for_selector(".splash", state="detached"); ok("имя больше не спрашивает", g.locator("dialog").count() == 0)
    # обрыв и отказ при записи
    api("/__set", {"add": "error"}); g.get_by_role("button", name="Заказать пропуск").click(); g.get_by_label("Номер машины").fill("В777ВВ77"); g.get_by_role("button", name="Отправить заявку").click(); g.get_by_text("Номер уже занят").wait_for(); ok("ошибка на экране, поля целы", g.get_by_label("Номер машины").input_value() == "В777ВВ77"); shot("09_error")
    api("/__set", {"add": "stored500"}); g.get_by_role("button", name="Отправить заявку").click(); g.get_by_text("Заявка отправлена").wait_for(); ok("код 500, но заявка создана — одна", sum("В777ВВ77" in s["body"] for s in json.loads(api("/__seen"))) == 2 and g.locator(".card").count() == 2)
    g.locator(".card").first.click(); g.get_by_role("button", name="Удалить заявку").click(); shot("10_confirm"); g.get_by_role("button", name="Удалить", exact=True).click(); g.get_by_text("Заявка удалена").wait_for(); ok("удаление", g.locator(".card").count() == 1)
    # выход и «Забыть»
    g.get_by_role("button", name="Выйти").click(); g.get_by_role("dialog").get_by_role("button", name="Выйти").click(); ok("после выхода поля заполнены", g.get_by_label("Пароль").input_value() == "p +1")
    g.reload(); g.wait_for_selector(".splash", state="detached"); ok("после выхода сам не входит", g.get_by_label("Логин").input_value() == "u@x"); g.get_by_role("button", name="Забыть логин и пароль").click(); g.wait_for_timeout(300)
    g.reload(); g.wait_for_selector(".splash", state="detached"); ok("логин и пароль стёрты", g.get_by_label("Логин").input_value() == "" and g.get_by_label("Пароль").input_value() == "")
    ctx.close()
    # размеры
    for name, w, hh in [("se", 320, 568), ("land", 844, 390), ("ipad", 820, 1180)]:
        api("/__reset"); c = br.new_context(**{**iph, "viewport": {"width": w, "height": hh}}, locale="ru-RU", service_workers="block"); c.set_default_timeout(6000); c.route("https://*.trassir.com/**", route); g = c.new_page()
        g.goto(B + "/propusk/"); g.wait_for_timeout(400); shot(name + "_0"); g.wait_for_selector(".splash", state="detached"); wide = lambda: g.evaluate("document.documentElement.scrollWidth-innerWidth") <= 0; a = wide(); shot(name + "_1")
        g.get_by_label("Логин").fill("u@x"); g.get_by_label("Пароль").fill("p +1"); g.get_by_role("button", name="Войти").click(); g.get_by_role("button", name="Позже").click(); a = a and wide(); g.get_by_role("button", name="Заказать пропуск").click(); shot(name + "_2"); ok("ширина " + name, a and wide()); c.close()
    ok("нет ошибок в консоли: " + "; ".join(errs), not errs); br.close()
print("ИТОГ:", "всё в порядке" if not bad else bad)
