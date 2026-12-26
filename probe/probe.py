"""Проверка доступа к СКУД TRASSIR через облако. Только чтение: заявки не создаются.
Пароль никуда не сохраняется. В otchet.txt попадают только имена полей и типы, без значений."""
import getpass, json, os, sys, urllib.error, urllib.parse, urllib.request

ENTRY = os.environ.get("PROBE_ENTRY", "https://ru.cloud.trassir.com")
TEST = ENTRY.startswith("http://127.0.0.1")
REPORT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "otchet.txt")
lines = []
TIMEOUT = 22
# Системный прокси (VPN-клиент) замедляет запросы в 20 раз, идём напрямую
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


class Stop(Exception):
    pass


def say(s):
    print(s)
    lines.append(s)


def shape(v, d=0):
    """Структура ответа без значений."""
    if d > 6:
        return "..."
    if isinstance(v, dict):
        return {(k if len(k) < 40 else "<ключ>"): shape(x, d + 1) for k, x in list(v.items())[:60]}
    if isinstance(v, list):
        return [f"элементов: {len(v)}"] + ([shape(v[0], d + 1)] if v else [])
    return type(v).__name__


def base(node):
    if TEST:
        return ENTRY
    host = node.split("//")[-1].strip("/")
    name = host.split(":")[0]
    if not name.endswith(".trassir.com"):
        raise Stop(f"Неожиданный адрес узла: {name}. Остановлено, пароль туда не отправлен.")
    return "https://" + host


def call(url, form=None, js=None, cookie=None):
    h = {"Accept": "application/json", "User-Agent": "Mozilla/5.0"}
    data = None
    if form is not None:
        data = urllib.parse.urlencode(form, quote_via=urllib.parse.quote).encode()
    if js is not None:
        data = json.dumps(js).encode()
        h["Content-Type"] = "application/json;charset=utf-8"
    if cookie:
        h["Cookie"] = "sid=" + cookie
    try:
        with OPENER.open(urllib.request.Request(url, data, h), timeout=TIMEOUT) as r:
            code, body = r.status, r.read()
    except urllib.error.HTTPError as e:
        code, body = e.code, e.read()
    except OSError as e:
        return 0, type(e).__name__
    try:
        return code, json.loads(body.decode("utf-8", "replace").split("\n/*")[0])
    except ValueError:
        return code, f"не JSON, {len(body)} байт"


def step(name, res):
    say(f"\n[{name}] код {res[0]}")
    say(json.dumps(shape(res[1]) if not isinstance(res[1], str) else res[1], ensure_ascii=False, indent=1))
    return res[1] if isinstance(res[1], (dict, list)) else {}


def devices(v):
    if isinstance(v, dict):
        if "device_id" in v:
            yield v
        for x in v.values():
            yield from devices(x)
    elif isinstance(v, list):
        for x in v:
            yield from devices(x)


def main():
    print("Вход в облако TRASSIR. При вводе пароля символы не видны, это нормально.\n")
    user = input("Логин: ").strip()
    pwd = os.environ["PROBE_PWD"] if TEST else getpass.getpass("Пароль: ")
    homes = step("поиск узла", call(ENTRY + "/home-find", js={"user": user})).get("homes") or []
    if not homes:
        raise Stop("Узел не найден: проверьте логин.")
    b = base(homes[0]["node"])
    r = step("вход", call(b + "/weblogin", form={"login": user, "password": pwd}))
    if r.get("need_captcha"):
        raise Stop("Облако просит капчу. Войдите один раз на ru.cloud.trassir.com в браузере и повторите.")
    if r.get("two_fa_required") == 1:
        raise Stop("Включена двухфакторная проверка.")
    sid = r.get("sid")
    if not r.get("success") or not sid:
        raise Stop(f"Вход не выполнен: {str(r.get('description'))[:200]} (код {r.get('error_code')})")
    # Свой узел и узлы владельцев, которые поделились сервером
    nodes = [(b, sid)]
    sh = r.get("shares_shortcut") or {}
    for s in sh.get("shares") or []:
        ob = base(s["home_node"])
        o = step("вход на узел владельца", call(ob + "/weblogin", form={
            "recaptcha": "", "client": "Mobile Trassir Client for Android",
            "guest_key": json.dumps(sh.get("guest_key"), separators=(",", ":")),
            "oauth_key": "", "login": s["owner"], "password": ""}))
        if o.get("sid"):
            nodes.append((ob, o["sid"]))
        else:
            say("отказ: " + str(o.get("description"))[:200])
    dev = None
    for nb, ns in reversed(nodes):
        q = "?" + urllib.parse.urlencode({"sid": ns})
        v = step("устройства", call(nb + "/get/" + q, js={
            "category": "devices", "fields": ["device_name", "device_id", "device_guid", "device_type"]}))
        devs = list(devices(v))
        if devs:
            dev = next((d for d in devs if "kpp" in str(d.get("device_name", "")).lower()), devs[0])
            b = nb
            break
    if not dev:
        raise Stop("Вход выполнен, но сервер в списке устройств не найден.")
    q = "?" + urllib.parse.urlencode({"trassir_guid": dev["device_guid"], "sid": ns})
    a = step("доступ к серверу", call(b + "/want-backend" + q))
    if a.get("redirect") and a.get("present_this_to_authorize"):
        b = base(a["redirect"])
        a = step("узел сервера", call(b + "/want-backend", js=a["present_this_to_authorize"]))
    if not a.get("XXXYYY"):
        raise Stop("Облако не выдало доступ к серверу.")
    s = b + "/t/" + a["XXXYYY"]
    a = step("вход на сервер", call(s + "/login", form={"password": "CLOUDPLAINSID " + ns, "username": user}))
    if not a.get("sid"):
        raise Stop("Сервер не принял вход: " + str(a.get("error_code"))[:100])
    t = call(s + "/s/pacs/available-visitor-templates", js={}, cookie=a["sid"])
    step("шаблоны пропусков", t)
    z = call(s + "/s/pacs/visitor-requests-list", js={"timeout_s": 20}, cookie=a["sid"])
    step("список заявок", z)
    ok = t[0] == 200 and isinstance(t[1], list) and z[0] == 200 and isinstance(z[1], dict)
    say("\nИТОГ: " + ("СКУД ДОСТУПЕН ЧЕРЕЗ ОБЛАКО" if ok else "до СКУД дойти не удалось, смотрите коды выше"))


if __name__ == "__main__":
    try:
        main()
    except Stop as e:
        say("\nИТОГ: " + str(e))
    except Exception as e:
        say("\nИТОГ: сбой программы " + type(e).__name__)
    with open(REPORT, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))
    print("\nОтчёт:", REPORT)
