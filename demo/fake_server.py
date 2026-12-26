"""Учебный сервер для показа программы: вымышленные данные, настоящая проходная не участвует.
Запуск: python fake_server.py [порт]. Отладочная сборка: am start ... --es server http://10.0.2.2:8799/"""
import json, sys, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

VISITS = []
TEMPLATE = {"id": 1, "name": "Гости на автомобиле", "allowed_ids": {"plate": {"exp_type": "minutes_after_issue", "exp_details": {"minutes": 1440}}}}


def answer(path, body):
    data = json.loads(body) if body.startswith("{") else {}
    name = path.split("?")[0].rstrip("/").split("/")[-1]
    if name == "home-find": return {"success": 1, "homes": [{"node": "demo"}]}
    if name == "weblogin": return {"success": 1, "sid": "demo"}
    if name == "get": return {"records_selected": [{"device_type": "Trassir", "device_guid": "D", "device_name": "Проходная"}]}
    if name == "want-backend": return {"XXXYYY": "demo", "server": "D"}
    if name == "login": time.sleep(.4); return {"sid": "demo", "success": 1}
    if name == "available-visitor-templates": return [TEMPLATE]
    if name == "visitor-requests-list": return {"updated_items": VISITS, "deleted_item_ids": []}
    if name == "visitor-request-add":
        time.sleep(.8)
        v = data["visitors"][0]
        v.update(guid=f"g{len(VISITS)}{time.time():.0f}", created_ts=int(time.time() * 1e6))
        v["pacs"].update(visitor_request_status="VRS_ISSUED", visitor_creator_name="Квартира 1")
        VISITS.append(v)
        return {"visitors": [v]}
    if name == "visitor-request-remove":
        v = data["visitors"][0]
        VISITS[:] = [x for x in VISITS if x["guid"] != v["guid"]]
        return {"visitors": [v]}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_POST(self):
        r = answer(self.path, self.rfile.read(int(self.headers.get("Content-Length", 0))).decode())
        out = json.dumps(r, ensure_ascii=False).encode()
        self.send_response(200 if r is not None else 404)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(out)))
        self.end_headers()
        self.wfile.write(out)

    do_GET = do_POST

    def log_message(self, *a): pass


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 8799), Handler).serve_forever()
