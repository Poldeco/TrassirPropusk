import json, os, subprocess, sys, threading, unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
HERE = os.path.dirname(os.path.abspath(__file__)); seen = []; mode = {"login": "ok"}
class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode(); p = self.path.split("?")[0]; seen.append(p); code = 200
        if p == "/home-find": o = {"homes": [{"node": "x", "region": "ru"}]}
        elif p == "/weblogin": o = {"success": 1, "sid": "GUESTSID"} if "login=OWNER" in body and "guest_key=%7B%22d" in body else {"success": 1, "sid": "SECRETSID", "shares_shortcut": {"guest_key": {"d": "1", "r": "2"}, "shares": [{"home_node": "x", "owner": "OWNER"}]}} if mode["login"] == "ok" and "password=SECRETPWD" in body else {"success": 0, "error_code": 1}
        elif p == "/get/": o = {"records_selected": [{"device_id": 1, "device_name": "cam"}, {"device_id": 7, "device_guid": "G7", "device_name": "TEST-KPP"}] if "GUESTSID" in self.path else []}
        elif p == "/want-backend": o = {"XXXYYY": "tok", "server": "g"} if '"d"' in body else {"redirect": "x", "present_this_to_authorize": {"d": "1", "r": "2"}} if "trassir_guid=G7" in self.path else {}
        elif p == "/t/tok/login": o = {"success": 1, "sid": "SRV"} if "password=CLOUDPLAINSID%20GUESTSID" in body else {"success": 0, "error_code": "bad"}
        elif self.headers.get("Cookie") != "sid=SRV": o, code = {"login_required": True}, 403
        elif p.endswith("available-visitor-templates"): o = [{"id": 1, "name": "SECRETNAME", "allowed_ids": {"plate": {}}}]
        elif p.endswith("visitor-requests-list"): o = {"updated_items": [{"name": "SECRETNAME"}]}
        else: o, code = {}, 404
        d = json.dumps(o).encode(); self.send_response(code); self.send_header("Content-Length", str(len(d))); self.end_headers(); self.wfile.write(d)
    do_GET = do_POST = do
srv = ThreadingHTTPServer(("127.0.0.1", 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
def run():
    seen.clear(); env = dict(os.environ, PROBE_ENTRY=f"http://127.0.0.1:{srv.server_port}", PROBE_PWD="SECRETPWD", NO_PROXY="*")
    subprocess.run([sys.executable, "-X", "utf8", os.path.join(HERE, "probe.py")], input="u@x\n", text=True, encoding="utf8", env=env, capture_output=True, timeout=30)
    return open(os.path.join(HERE, "otchet.txt"), encoding="utf8").read()
class T(unittest.TestCase):
    def test_ok(self):
        mode["login"] = "ok"; r = run(); self.assertIn("СКУД ДОСТУПЕН ЧЕРЕЗ ОБЛАКО", r); self.assertNotIn("SECRET", r); self.assertNotIn("u@x", r)
        self.assertFalse([p for p in seen if "add" in p or "remove" in p or "edit" in p])
    def test_bad(self):
        mode["login"] = "bad"; r = run(); self.assertIn("Вход не выполнен", r); self.assertNotIn("/get/", seen)
    def test_host(self):
        import probe
        self.assertRaises(probe.Stop, probe.base, "evil.example"); self.assertRaises(probe.Stop, probe.base, "eviltrassir.com"); self.assertEqual(probe.base("n1.cloud.trassir.com"), "https://n1.cloud.trassir.com")
unittest.main()
