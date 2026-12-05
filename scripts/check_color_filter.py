"""
Verifica el filtro de color de la app con las imágenes de prueba: cuenta cuántas
imágenes donde la IA SÍ reconoce a Miku o a Teto serían descartadas por el filtro.
Replica ImageTools.colorProfile y los umbrales de ScanEngine.

También mide qué proporción de fotos comunes (paisajes, comida, documentos…)
descarta cada umbral, que es de donde sale la ganancia de velocidad.

Uso: python check_color_filter.py <model.onnx> <selected_tags.csv> <carpeta_imagenes> <carpeta_fotos_comunes>
"""
import colorsys
import csv
import glob
import os
import sys

import numpy as np
import onnxruntime as ort
from PIL import Image

sys.path.insert(0, os.path.dirname(__file__))
from quantize_model import fetch_test_images, preprocess  # noqa: E402

THRESHOLDS = [0.004, 0.012]  # Equilibrado y Rápido (ver SearchMode)
THRESHOLD = 0.6
GENERIC = ("landscape photograph", "food photograph", "street photography", "scanned document",
           "cat photograph", "family photograph", "screenshot")


def color_profile(path):
    img = Image.open(path)
    img.seek(0)
    img = img.convert("RGB")
    w = 96
    h = max(1, img.height * w // max(1, img.width))
    img = img.resize((w, h), Image.NEAREST)
    aqua = red = 0
    sat_sum = 0.0
    px = list(img.getdata())
    for r, g, b in px:
        hue, sat, v = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
        hue *= 360
        sat_sum += sat
        if sat < 0.22 or v < 0.2:
            continue
        if 155 <= hue <= 215:
            aqua += 1
        if (hue >= 320 or hue <= 14) and sat >= 0.3:
            red += 1
    n = len(px)
    return aqua / n, red / n, sat_sum / n < 0.07


def main():
    model, tags_csv, folder, generic_folder = sys.argv[1:5]
    with open(tags_csv, newline="", encoding="utf-8") as f:
        names = [row["name"] for row in csv.DictReader(f)]
    miku, teto = names.index("hatsune_miku"), names.index("kasane_teto")
    sess = ort.InferenceSession(model, providers=["CPUExecutionProvider"])
    name = sess.get_inputs()[0].name

    # Imágenes donde la IA reconoce a Miku o Teto: el filtro NO debe descartarlas.
    positives = []
    for p in sorted(glob.glob(os.path.join(folder, "*"))):
        try:
            out = sess.run(None, {name: preprocess(p, 448)})[0][0]
            prof = color_profile(p)
        except Exception:
            continue
        if max(out[miku], out[teto]) >= THRESHOLD:
            positives.append((os.path.basename(p), out[miku], out[teto], prof))

    fetch_test_images(generic_folder, per_query=12, queries=GENERIC)
    generic = []
    for p in sorted(glob.glob(os.path.join(generic_folder, "*"))):
        try:
            generic.append(color_profile(p))
        except Exception:
            continue

    print(f"Con personaje: {len(positives)} imágenes; fotos comunes: {len(generic)}")
    for label, m, t, (aqua, red, _) in positives:
        print(f"  {label:18s} miku {m:.2f} teto {t:.2f} turquesa {aqua * 100:5.1f}% rojo {red * 100:5.1f}%")
    for th in THRESHOLDS:
        lost = sum(1 for *_, (a, r, _) in positives if a < th and r < th)
        dropped = sum(1 for (a, r, gray) in generic if a < th and r < th)
        dropped_color = sum(1 for (a, r, gray) in generic if a < th and r < th and not gray)
        print(f"Umbral {th * 100:.1f}%: se perderían {lost}/{len(positives)} con personaje; "
              f"se descartan {dropped}/{len(generic)} fotos comunes "
              f"({dropped_color} en color, {dropped - dropped_color} en blanco y negro)")


if __name__ == "__main__":
    main()
