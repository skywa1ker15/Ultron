#!/usr/bin/env python3
"""
Ultron Relay — a tiny OpenAI-compatible proxy that keeps your AI provider key on
your own machine/server instead of on the phone.

The Ultron Capture app ("Ultron Relay" provider) authenticates to this relay with a
separate RELAY_TOKEN. The relay forwards /v1/chat/completions, /v1/embeddings and
/v1/models to any OpenAI-compatible upstream, adding the real provider key.

Upstreams that speak the OpenAI format include OpenAI, Google Gemini
(https://generativelanguage.googleapis.com/v1beta/openai), OpenRouter, Groq,
Ollama (http://localhost:11434/v1) and LM Studio.

Standard library only. Configuration (environment variables):
  RELAY_TOKEN           required; long random secret the app sends as a Bearer token
  UPSTREAM_BASE_URL     required; e.g. https://api.openai.com/v1
  UPSTREAM_API_KEY      provider key (optional for Ollama/LM Studio)
  UPSTREAM_MODEL        model used when the app sends "default"
  UPSTREAM_EMBED_MODEL  embedding model used when the app sends "default" (optional)
  RELAY_BIND            default 127.0.0.1 (use 0.0.0.0 only behind TLS / a private network)
  RELAY_PORT            default 8787
"""
from __future__ import annotations

import hmac
import json
import os
import sys
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MAX_BODY = 4 * 1024 * 1024
TIMEOUT = 120
ROUTES = {"/v1/chat/completions": "chat/completions", "/v1/embeddings": "embeddings"}


class Config:
    def __init__(self, env=os.environ):
        self.token = env.get("RELAY_TOKEN", "")
        self.base = env.get("UPSTREAM_BASE_URL", "").rstrip("/")
        self.key = env.get("UPSTREAM_API_KEY", "")
        self.model = env.get("UPSTREAM_MODEL", "")
        self.embed_model = env.get("UPSTREAM_EMBED_MODEL", "")
        self.bind = env.get("RELAY_BIND", "127.0.0.1")
        self.port = int(env.get("RELAY_PORT", "8787"))

    def problems(self):
        out = []
        if len(self.token) < 24:
            out.append("RELAY_TOKEN must be set to a random secret of at least 24 characters")
        if not self.base.startswith(("https://", "http://")):
            out.append("UPSTREAM_BASE_URL must be an http(s) URL")
        if not self.model:
            out.append("UPSTREAM_MODEL must be set")
        return out


def make_handler(cfg: Config):
    class Handler(BaseHTTPRequestHandler):
        server_version = "UltronRelay/1.0"

        def log_message(self, fmt, *args):  # never log headers or bodies
            sys.stderr.write("%s %s\n" % (self.address_string(), fmt % args))

        def _send(self, code, payload):
            body = json.dumps(payload).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def _authorized(self):
            header = self.headers.get("Authorization", "")
            supplied = header[7:] if header.startswith("Bearer ") else ""
            return hmac.compare_digest(supplied.encode(), cfg.token.encode())

        def _upstream(self, method, path, body=None):
            req = urllib.request.Request(cfg.base + "/" + path, data=body, method=method)
            req.add_header("Content-Type", "application/json")
            if cfg.key:
                req.add_header("Authorization", "Bearer " + cfg.key)
            try:
                with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
                    return r.status, r.read()
            except urllib.error.HTTPError as e:
                data = e.read()
                if cfg.key:
                    data = data.replace(cfg.key.encode(), b"[redacted]")
                return e.code, data
            except (urllib.error.URLError, TimeoutError, OSError) as e:
                return 502, json.dumps({"error": {"message": "Upstream unreachable: %s" % type(e).__name__}}).encode()

        def _relay(self, status, data):
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            if self.path == "/health":
                return self._send(200, {"ok": True})
            if not self._authorized():
                return self._send(401, {"error": {"message": "Invalid relay token"}})
            if self.path == "/v1/models":
                status, data = self._upstream("GET", "models")
                if status >= 400:  # many upstreams lack /models; report the configured model instead
                    ids = [m for m in (cfg.model, cfg.embed_model) if m]
                    return self._send(200, {"object": "list", "data": [{"id": i, "object": "model"} for i in ids]})
                return self._relay(status, data)
            self._send(404, {"error": {"message": "Not found"}})

        def do_POST(self):
            route = ROUTES.get(self.path)
            if route is None:
                return self._send(404, {"error": {"message": "Not found"}})
            if not self._authorized():
                return self._send(401, {"error": {"message": "Invalid relay token"}})
            try:
                length = int(self.headers.get("Content-Length", "0"))
            except ValueError:
                return self._send(400, {"error": {"message": "Bad Content-Length"}})
            if length <= 0 or length > MAX_BODY:
                return self._send(413, {"error": {"message": "Request body missing or too large"}})
            try:
                payload = json.loads(self.rfile.read(length))
                if not isinstance(payload, dict):
                    raise ValueError
            except ValueError:
                return self._send(400, {"error": {"message": "Body must be a JSON object"}})
            if payload.get("model") in (None, "", "default"):
                payload["model"] = cfg.embed_model if route == "embeddings" and cfg.embed_model else cfg.model
            payload.pop("stream", None)
            status, data = self._upstream("POST", route, json.dumps(payload).encode())
            self._relay(status, data)

    return Handler


def main():
    cfg = Config()
    problems = cfg.problems()
    if problems:
        for p in problems:
            print("config error:", p, file=sys.stderr)
        sys.exit(2)
    httpd = ThreadingHTTPServer((cfg.bind, cfg.port), make_handler(cfg))
    print("Ultron relay listening on http://%s:%d -> %s (model %s)" % (cfg.bind, cfg.port, cfg.base, cfg.model), file=sys.stderr)
    httpd.serve_forever()


if __name__ == "__main__":
    main()
