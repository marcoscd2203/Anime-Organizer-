"""
Verifica el filtro de color de la app con las imágenes de prueba: cuenta cuántas
imágenes donde la IA SÍ reconoce a Miku o a Teto serían descartadas por el filtro.
Replica ImageTools.colorProfile y los umbrales de ScanEngine.

Uso: python check_color_filter.py <model.onnx> <selected_tags.csv> <carpeta_imagenes>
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
from quantize_model import preprocess  # noqa: E402

COLOR_MIN = 0.004
THRESHOLD = 0.6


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
    model, tags_csv, folder = sys.argv[1:4]
    with open(tags_csv, newline="", encoding="utf-8") as f:
        names = [row["name"] for row in csv.DictReader(f)]
    miku, teto = names.index("hatsune_miku"), names.index("kasane_teto")
    sess = ort.InferenceSession(model, providers=["CPUExecutionProvider"])
    name = sess.get_inputs()[0].name

    positives = lost = kept_negatives = negatives = 0
    for p in sorted(glob.glob(os.path.join(folder, "*"))):
        try:
            out = sess.run(None, {name: preprocess(p, 448)})[0][0]
            aqua, red, gray = color_profile(p)
        except Exception:
            continue
        passes = aqua >= COLOR_MIN or red >= COLOR_MIN
        is_char = max(out[miku], out[teto]) >= THRESHOLD
        status = "pasa" if passes else ("gris" if gray else "DESCARTADA")
        print(f"  {os.path.basename(p):18s} miku {out[miku]:.2f} teto {out[teto]:.2f} "
              f"turquesa {aqua * 100:5.1f}% rojo {red * 100:5.1f}% -> {status}")
        if is_char:
            positives += 1
            lost += 0 if passes else 1
        else:
            negatives += 1
            kept_negatives += 1 if passes else 0
    print(f"Filtro de color: {positives - lost} de {positives} imágenes con Miku/Teto pasan el filtro "
          f"({lost} se perderían); {negatives - kept_negatives} de {negatives} sin personaje se descartan.")


if __name__ == "__main__":
    main()
