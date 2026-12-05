"""
Comprime el modelo WD a INT8 (cuantización dinámica de las capas MatMul/Gemm,
que concentran casi todos los pesos) y verifica que responda casi igual que el
original con imágenes reales. Si la diferencia supera el límite, conserva el
modelo original y sale sin error: la app funciona con cualquiera de los dos.

Uso: python quantize_model.py <model_fp32.onnx> <selected_tags.csv> <salida.onnx> <carpeta_imagenes>
"""
import csv
import glob
import json
import os
import shutil
import sys
import urllib.parse
import urllib.request

import numpy as np
import onnx
import onnxruntime as ort
from onnxruntime.quantization import QuantType, quantize_dynamic
from PIL import Image

TRACKED = [
    "hatsune_miku", "kasane_teto", "aqua_hair", "twintails", "very_long_hair", "headset",
    "necktie", "aqua_necktie", "detached_sleeves", "aqua_eyes", "number_tattoo",
    "shoulder_tattoo", "red_hair", "twin_drills", "drill_hair", "red_eyes", "ahoge", "medium_hair",
]
# Diferencia máxima tolerada en las etiquetas que usa la app.
MAX_TRACKED_DIFF = 0.08
MEAN_TRACKED_DIFF = 0.015


def fetch_test_images(folder, per_query=15):
    """Descarga imágenes libres de Miku y Teto de Wikimedia Commons (si hay red)."""
    os.makedirs(folder, exist_ok=True)
    if glob.glob(os.path.join(folder, "*")):
        return
    headers = {"User-Agent": "AnimeOrganizer-CI/1.0 (model quantization check)"}
    for query in ["Hatsune Miku", "Kasane Teto", "Vocaloid illustration"]:
        params = urllib.parse.urlencode({
            "action": "query", "format": "json", "generator": "search", "gsrnamespace": 6,
            "gsrsearch": f"{query} filetype:bitmap", "gsrlimit": per_query,
            "prop": "imageinfo", "iiprop": "url|mime", "iiurlwidth": 512,
        })
        try:
            req = urllib.request.Request("https://commons.wikimedia.org/w/api.php?" + params, headers=headers)
            pages = json.load(urllib.request.urlopen(req, timeout=30)).get("query", {}).get("pages", {})
        except Exception as e:
            print(f"  (sin imágenes de prueba para {query}: {e})")
            continue
        for pid, page in pages.items():
            info = (page.get("imageinfo") or [{}])[0]
            url = info.get("thumburl")
            if not url or info.get("mime") not in ("image/jpeg", "image/png"):
                continue
            try:
                req = urllib.request.Request(url, headers=headers)
                data = urllib.request.urlopen(req, timeout=30).read()
                with open(os.path.join(folder, f"{pid}.img"), "wb") as f:
                    f.write(data)
            except Exception:
                pass
    print(f"Imágenes de prueba: {len(glob.glob(os.path.join(folder, '*')))}")


def preprocess(path, size):
    """Igual que la app: centrar sobre fondo blanco, 448x448, BGR, 0-255."""
    img = Image.open(path)
    img.seek(0)
    img = img.convert("RGBA")
    canvas = Image.new("RGBA", img.size, (255, 255, 255, 255))
    canvas.alpha_composite(img)
    img = canvas.convert("RGB")
    scale = size / max(img.size)
    w, h = max(1, round(img.width * scale)), max(1, round(img.height * scale))
    img = img.resize((w, h), Image.BICUBIC)
    square = Image.new("RGB", (size, size), (255, 255, 255))
    square.paste(img, ((size - w) // 2, (size - h) // 2))
    arr = np.asarray(square, dtype=np.float32)[:, :, ::-1]  # RGB -> BGR
    return np.ascontiguousarray(arr[None, ...])


def main():
    fp32, tags_csv, out, images_dir = sys.argv[1:5]
    int8 = out + ".int8.tmp"
    fetch_test_images(images_dir)
    ir_version = onnx.load(fp32, load_external_data=False).ir_version

    quantize_dynamic(fp32, int8, op_types_to_quantize=["MatMul", "Gemm"], weight_type=QuantType.QInt8)
    q = onnx.load(int8)
    q.ir_version = min(q.ir_version, ir_version)  # Compatible con ONNX Runtime 1.20 de Android
    onnx.save(q, int8)

    with open(tags_csv, newline="", encoding="utf-8") as f:
        names = [row["name"] for row in csv.DictReader(f)]
    tracked_idx = [names.index(t) for t in TRACKED if t in names]

    a = ort.InferenceSession(fp32, providers=["CPUExecutionProvider"])
    b = ort.InferenceSession(int8, providers=["CPUExecutionProvider"])
    name = a.get_inputs()[0].name
    size = a.get_inputs()[0].shape[1]
    if not isinstance(size, int):
        size = 448

    inputs = []
    paths = sorted(glob.glob(os.path.join(images_dir, "*")))
    for p in paths:
        try:
            inputs.append((os.path.basename(p), preprocess(p, size)))
        except Exception as e:  # imagen dañada: se ignora
            print(f"  (se ignora {p}: {e})")
    if len(inputs) < 5:
        print("Pocas imágenes de prueba: se agregan imágenes sintéticas.")
        rng = np.random.default_rng(0)
        for i in range(8):
            base = rng.uniform(0, 255, (1, 8, 8, 3)).astype(np.float32)
            inputs.append((f"sintetica{i}", np.kron(base, np.ones((1, size // 8, size // 8, 1), np.float32))))

    diffs, tracked_diffs = [], []
    for label, x in inputs:
        pa = a.run(None, {name: x})[0][0]
        pb = b.run(None, {name: x})[0][0]
        d = np.abs(pa - pb)
        diffs.append(d.max())
        tracked_diffs.append(d[tracked_idx])
        miku, teto = names.index("hatsune_miku"), names.index("kasane_teto")
        print(f"  {label[:40]:40s} miku {pa[miku]:.3f}->{pb[miku]:.3f}  teto {pa[teto]:.3f}->{pb[teto]:.3f}  "
              f"dif.máx {d.max():.3f}")

    t = np.array(tracked_diffs)
    size_a, size_b = os.path.getsize(fp32) / 1e6, os.path.getsize(int8) / 1e6
    print(f"Tamaño: {size_a:.0f} MB -> {size_b:.0f} MB")
    print(f"Etiquetas de la app: dif. máxima {t.max():.4f}, media {t.mean():.4f} "
          f"(límites {MAX_TRACKED_DIFF}, {MEAN_TRACKED_DIFF})")

    if t.max() <= MAX_TRACKED_DIFF and t.mean() <= MEAN_TRACKED_DIFF:
        shutil.move(int8, out)
        print("OK: se usa el modelo INT8.")
    else:
        os.remove(int8)
        shutil.copy(fp32, out)
        print("AVISO: la diferencia es demasiado grande; se conserva el modelo original.")


if __name__ == "__main__":
    main()
