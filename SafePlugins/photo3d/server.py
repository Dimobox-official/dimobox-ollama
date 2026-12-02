# photo3d — локальный сервер "фото -> 3D (GLB)" для плагина Dimobox.
# Запуск: python server.py   (после setup.ps1)
# Слушает http://127.0.0.1:8321/generate  POST {"image_path": "C:/.../photo.jpg"}
# Ответ: {"ok": true, "glb": "C:/.../model.glb"}  или  {"ok": false, "error": "..."}

import json
import subprocess
import sys
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent
TRIPOSR = ROOT / "TripoSR"          # клонируется setup.ps1
OUT = ROOT / "output"               # сюда падают готовые модели
PORT = 8321


def generate(image_path: str) -> dict:
    img = Path(image_path)
    if not img.is_file():
        return {"ok": False, "error": f"file not found: {image_path}"}
    if not (TRIPOSR / "run.py").is_file():
        return {"ok": False, "error": "TripoSR not installed, run setup.ps1 first"}

    stamp = time.strftime("%Y%m%d_%H%M%S")
    out_dir = OUT / stamp
    out_dir.mkdir(parents=True, exist_ok=True)

    # TripoSR: картинка -> mesh (obj). Работает на CUDA и на CPU (медленно).
    cmd = [sys.executable, str(TRIPOSR / "run.py"), str(img),
           "--output-dir", str(out_dir), "--model-save-format", "obj"]
    proc = subprocess.run(cmd, cwd=TRIPOSR, capture_output=True, text=True, timeout=1800)
    if proc.returncode != 0:
        return {"ok": False, "error": proc.stderr[-2000:] or "triposr failed"}

    objs = list(out_dir.rglob("*.obj"))
    if not objs:
        return {"ok": False, "error": "no mesh produced"}

    # obj -> glb через trimesh
    try:
        import trimesh
        mesh = trimesh.load(str(objs[0]))
        glb = out_dir / (img.stem + ".glb")
        mesh.export(str(glb))
    except Exception as exc:  # glb не собрался — отдаём obj
        return {"ok": True, "glb": str(objs[0]), "warn": f"obj only: {exc}"}
    return {"ok": True, "glb": str(glb)}


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.path != "/generate":
            self.send_error(404)
            return
        try:
            body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))))
            result = generate(body.get("image_path", ""))
        except Exception as exc:
            result = {"ok": False, "error": str(exc)}
        data = json.dumps(result, ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    print(f"photo3d server on http://127.0.0.1:{PORT}/generate")
    HTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
