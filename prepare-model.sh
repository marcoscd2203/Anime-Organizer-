#!/usr/bin/env bash
# Descarga el modelo WD v1.4 ConvNext v2 (SmilingWolf, licencia Apache-2.0),
# lo comprime a INT8 (si mantiene la precisión) y lo deja en app/src/main/assets.
set -euo pipefail
cd "$(dirname "$0")"
cache=model-cache
dest=app/src/main/assets
mkdir -p "$cache" "$dest"
base=https://huggingface.co/SmilingWolf/wd-v1-4-convnext-tagger-v2/resolve/main

[ -s "$cache/model_fp32.onnx" ] || {
  curl --fail --location --retry 3 "$base/model.onnx" -o "$cache/model_fp32.onnx.tmp"
  mv "$cache/model_fp32.onnx.tmp" "$cache/model_fp32.onnx"
}
[ -s "$cache/selected_tags.csv" ] || {
  curl --fail --location --retry 3 "$base/selected_tags.csv" -o "$cache/selected_tags.csv.tmp"
  mv "$cache/selected_tags.csv.tmp" "$cache/selected_tags.csv"
}

# La app necesita estas etiquetas de personaje.
grep -q ',hatsune_miku,' "$cache/selected_tags.csv"
grep -q ',kasane_teto,' "$cache/selected_tags.csv"
cp "$cache/selected_tags.csv" "$dest/selected_tags.csv"

if [ "${SKIP_QUANTIZE:-0}" = "1" ]; then
  cp "$cache/model_fp32.onnx" "$dest/model.onnx"
else
  # Mismas versiones que usa la app (ONNX Runtime 1.20).
  python3 -m pip install --quiet "onnxruntime==1.20.1" "onnx==1.17.0" pillow numpy
  python3 scripts/quantize_model.py "$cache/model_fp32.onnx" "$cache/selected_tags.csv" \
    "$dest/model.onnx" "$cache/test-images" "$cache/generic-images"
fi

# Informe (no bloquea): rasgos que usa la detección inteligente.
for t in aqua_hair twintails very_long_hair headset necktie aqua_necktie detached_sleeves aqua_eyes \
         number_tattoo shoulder_tattoo red_hair twin_drills drill_hair red_eyes ahoge medium_hair \
         yuki_miku sakura_miku "hatsune_miku_(append)" magical_mirai_miku racing_miku chibi_miku; do
  if grep -q ",$t," "$dest/selected_tags.csv"; then echo "rasgo OK: $t"; else echo "rasgo AUSENTE: $t"; fi
done
ls -lh "$dest"
