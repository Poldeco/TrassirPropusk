"""Повторные запуски: python test/relaunch.py <webkit|chromium> <порт>. Сеть зависает после первого запуска, программа обязана открыться."""
import sys, time, urllib.request
from playwright.sync_api import sync_playwright
B = f"http://localhost:{sys.argv[2]}"
def hang(on): urllib.request.urlopen(B + "/__hang", data=b"1" if on else b"0").read()
fail = 0
with sync_playwright() as p:
    b = getattr(p, sys.argv[1]).launch(); c = b.new_context(); g = c.new_page(); hang(False)
    g.goto(B + "/propusk/"); g.get_by_label("Логин").wait_for(timeout=5000)
    print("service worker:", g.evaluate("'serviceWorker' in navigator ? Promise.race([navigator.serviceWorker.ready.then(()=>'работает'), new Promise(r=>setTimeout(r,4000,'не запустился'))]) : 'нет'")); g.close()
    for on in (False, True, True, True):
        hang(on); g = c.new_page(); t = time.time()
        try: g.goto(B + "/propusk/", wait_until="commit", timeout=5000); g.get_by_label("Логин").wait_for(timeout=5000); print("ok   сеть", "зависла" if on else "есть   ", round(time.time() - t, 2), "с")
        except Exception as e: fail += 1; print("FAIL сеть", "зависла" if on else "есть", "— пустой экран")
        g.close()
    hang(False); b.close()
sys.exit(fail > 0)
