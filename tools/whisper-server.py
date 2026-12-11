#!/usr/bin/env python3
"""Minimal OpenAI-compatible /v1/audio/transcriptions server backed by whisper.cpp.

Used by DeepSeek Assist as a free, no-key speech-to-text endpoint on the LAN.
"""
import json
import os
import subprocess
import tempfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MODEL = os.path.expanduser(os.environ.get("WHISPER_MODEL", "~/whisper/ggml-small.en-q5_1.bin"))
CLI = os.environ.get("WHISPER_CLI", "/opt/homebrew/bin/whisper-cli")
PORT = int(os.environ.get("WHISPER_PORT", "8787"))


def parse_multipart(body, content_type):
    if "boundary=" not in content_type:
        return None, ""
    boundary = content_type.split("boundary=", 1)[1].strip().strip('"').encode()
    audio = None
    prompt = ""
    for part in body.split(b"--" + boundary):
        if b"\r\n\r\n" not in part:
            continue
        head, data = part.split(b"\r\n\r\n", 1)
        data = data.rstrip(b"\r\n")
        headers = head.decode("utf-8", "replace")
        if "filename=" in headers:
            audio = data
        elif 'name="prompt"' in headers:
            prompt = data.decode("utf-8", "replace").strip()
    return audio, prompt


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        if self.path.startswith("/health"):
            self._json({"ok": True})
        else:
            self.send_error(404)

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length)
        audio, prompt = parse_multipart(body, self.headers.get("Content-Type", ""))
        if not audio:
            self._json({"error": "no audio file"}, 400)
            return

        print(f"request: {len(audio)} bytes, prompt={'yes' if prompt else 'no'}", flush=True)
        path = None
        try:
            with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as f:
                f.write(audio)
                path = f.name
            if not os.path.exists(MODEL):
                self._json({"error": "whisper model missing: " + MODEL}, 500)
                return
            cmd = [CLI, "-m", MODEL, "-f", path, "-nt", "-l", "en"]
            if prompt:
                cmd += ["--prompt", prompt[:500]]
            result = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
            text = " ".join(line.strip() for line in result.stdout.splitlines() if line.strip())
            print("text:", text, flush=True)
            self._json({"text": text})
        except Exception as exc:  # noqa: BLE001
            self._json({"error": str(exc)}, 500)
        finally:
            if path and os.path.exists(path):
                os.unlink(path)

    def _json(self, obj, code=200):
        data = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    print(f"whisper server on 0.0.0.0:{PORT} model={MODEL}", flush=True)
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
