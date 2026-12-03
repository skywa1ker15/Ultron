"""Tests for ultron_relay.py using a fake upstream. Run: python3 -m unittest relay/test_relay.py"""
import json
import os
import sys
import threading
import unittest
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ultron_relay  # noqa: E402

TOKEN = "t" * 32
KEY = "sk-upstream-secret-key"


class FakeUpstream(BaseHTTPRequestHandler):
    seen = []

    def log_message(self, *a):
        pass

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        FakeUpstream.seen.append((self.path, self.headers.get("Authorization"), body))
        if body.get("model") == "fail":
            out = json.dumps({"error": {"message": "bad key " + KEY}}).encode()
            self.send_response(401)
        else:
            out = json.dumps({"model": body["model"], "choices": [{"message": {"content": "pong"}}]}).encode()
            self.send_response(200)
        self.send_header("Content-Length", str(len(out)))
        self.end_headers()
        self.wfile.write(out)

    def do_GET(self):
        self.send_response(404)
        self.send_header("Content-Length", "0")
        self.end_headers()


def serve(handler):
    s = ThreadingHTTPServer(("127.0.0.1", 0), handler)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    return s


class RelayTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.up = serve(FakeUpstream)
        cfg = ultron_relay.Config({
            "RELAY_TOKEN": TOKEN, "UPSTREAM_BASE_URL": "http://127.0.0.1:%d/v1" % cls.up.server_port,
            "UPSTREAM_API_KEY": KEY, "UPSTREAM_MODEL": "gpt-x", "UPSTREAM_EMBED_MODEL": "emb-x",
        })
        assert not cfg.problems()
        cls.relay = serve(ultron_relay.make_handler(cfg))
        cls.base = "http://127.0.0.1:%d" % cls.relay.server_port

    @classmethod
    def tearDownClass(cls):
        cls.relay.shutdown()
        cls.up.shutdown()

    def call(self, path, body=None, token=TOKEN):
        req = urllib.request.Request(self.base + path, data=json.dumps(body).encode() if body is not None else None,
                                     method="POST" if body is not None else "GET")
        if token:
            req.add_header("Authorization", "Bearer " + token)
        req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req) as r:
                return r.status, json.loads(r.read())
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read() or b"{}")

    def test_rejects_missing_or_wrong_token(self):
        self.assertEqual(401, self.call("/v1/chat/completions", {"model": "default"}, token=None)[0])
        self.assertEqual(401, self.call("/v1/chat/completions", {"model": "default"}, token="nope")[0])

    def test_forwards_with_upstream_key_and_default_model(self):
        status, body = self.call("/v1/chat/completions", {"model": "default", "messages": [{"role": "user", "content": "ping"}]})
        self.assertEqual(200, status)
        self.assertEqual("gpt-x", body["model"])
        path, auth, sent = FakeUpstream.seen[-1]
        self.assertEqual("/v1/chat/completions", path)
        self.assertEqual("Bearer " + KEY, auth)

    def test_embedding_model_default(self):
        self.call("/v1/embeddings", {"model": "default", "input": ["a"]})
        self.assertEqual("emb-x", FakeUpstream.seen[-1][2]["model"])

    def test_upstream_errors_are_redacted(self):
        status, body = self.call("/v1/chat/completions", {"model": "fail"})
        self.assertEqual(401, status)
        self.assertNotIn(KEY, json.dumps(body))

    def test_models_falls_back_to_configured(self):
        status, body = self.call("/v1/models")
        self.assertEqual(200, status)
        self.assertEqual(["gpt-x", "emb-x"], [m["id"] for m in body["data"]])

    def test_health_and_unknown_routes(self):
        self.assertEqual(200, self.call("/health", token=None)[0])
        self.assertEqual(404, self.call("/v1/other", {"x": 1})[0])

    def test_config_validation(self):
        self.assertTrue(ultron_relay.Config({"RELAY_TOKEN": "short"}).problems())


if __name__ == "__main__":
    unittest.main()
