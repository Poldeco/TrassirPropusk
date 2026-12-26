"""Запись показа на эмуляторе с учебным сервером. python record.py <папка>: raw.mp4 и events.json."""
import json, re, subprocess, sys, time
OUT, D = sys.argv[1], ["adb", "-s", "emulator-5584"]
APP = "com.poldeco.propusk"; ev = []; T0 = 0
def sh(c): return subprocess.run(D + ["shell", c], capture_output=True).stdout.decode("utf8", "replace")
def mark(kind, **k): ev.append(dict(t=round(time.time() - T0, 2), kind=kind, **k)); print(ev[-1], flush=True)
def dump(): return sh("uiautomator dump /data/local/tmp/u.xml >/dev/null; cat /data/local/tmp/u.xml")
def center(x, label, cls=""):
    for n in re.findall(r"<node [^>]*>", x):
        if (f' text="{label}"' in n or f'content-desc="{label}"' in n) and cls in n:
            a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups()); return (a + c) // 2, (b + d) // 2
def wait(label, cls=""):
    for _ in range(15):
        p = center(dump(), label, cls)
        if p: return p
    sys.exit("не дождался: " + label)
def tap(p): mark("tap", x=p[0], y=p[1]); sh(f"input tap {p[0]} {p[1]}"); time.sleep(.7)
def latin(s):
    for ch in s: sh(f"input text '{ch}'"); time.sleep(.04)
ROWS = [("йцукенгшщзх", 54, 97.2, 1741), ("фывапролджэ", 54, 97.2, 1896), ("ячсмитьбю", 171, 91.8, 2051)]
def russian(s, shift=()):
    """shift: номера букв, перед которыми клавиатура сама не включает заглавные."""
    for i, ch in enumerate(s):
        if i in shift: sh("input tap 65 2051"); time.sleep(.15)
        r = next((r for r in ROWS if ch in r[0]), None)
        sh(f"input tap {int(r[1] + r[2] * r[0].index(ch))} {r[3]}" if r else f"input text '{ch}'"); time.sleep(.12)
def hide(): sh("input keyevent 111"); time.sleep(.6)

sh(f"am force-stop {APP}; pm clear {APP}; settings put global sysui_demo_allowed 1; cmd statusbar collapse; input keyevent 3")
for c in ("enter", "clock -e hhmm 1200", "notifications -e visible false", "battery -e level 100 -e plugged false", "network -e wifi show -e level 4"):
    sh("am broadcast -a com.android.systemui.demo -e command " + c)
time.sleep(1.5)
rec = subprocess.Popen(D + ["shell", "screenrecord --bit-rate 12000000 --time-limit 120 /data/local/tmp/demo.mp4"]); T0 = time.time(); time.sleep(1.5)
mark("step", text="1. Откройте программу")
sh(f"am start -n {APP}/.MainActivity --es server http://10.0.2.2:8799/"); time.sleep(3.2)
mark("step", text="2. Введите логин и пароль TRASSIR")
tap(wait("Логин", "EditText")); latin("demo@example.ru"); tap(wait("Пароль", "EditText")); latin("demo12345"); hide()
tap(wait("Войти"))
wait("Имя для заявок", "EditText"); mark("step", text="3. Введите своё имя (один раз)"); time.sleep(1.5)
tap(center(dump(), "Имя для заявок", "EditText")); russian("иван", {0}); time.sleep(.8); tap(wait("Сохранить"))
p = wait("Заказать пропуск"); time.sleep(1); mark("step", text="4. Нажмите «Заказать пропуск»"); time.sleep(1.2); tap(p)
p = wait("Номер машины", "EditText"); mark("step", text="5. Имя уже подставлено. Введите номер машины"); time.sleep(1.5)
tap(p); russian("а123вс77", {4}); hide()
p = wait("Отправить заявку"); mark("step", text="6. Нажмите «Отправить заявку»"); time.sleep(1); tap(p)
p = wait("Пропуск выдан"); mark("step", text="Готово: пропуск выдан"); time.sleep(2.5); tap(p)
wait("Удалить заявку"); mark("step", text="Здесь видны подробности заявки"); time.sleep(3); mark("end")
sh("pkill -2 screenrecord"); rec.wait(20); time.sleep(1)
subprocess.run(D + ["pull", "/data/local/tmp/demo.mp4", OUT + "/raw.mp4"], capture_output=True)
json.dump(ev, open(OUT + "/events.json", "w", encoding="utf8"), ensure_ascii=False)
