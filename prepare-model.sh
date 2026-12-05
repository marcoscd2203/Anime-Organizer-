#!/usr/bin/env bash
# Descarga el modelo WD v1.4 ConvNext v2 (SmilingWolf, licencia Apache-2.0)
# y su lista de etiquetas dentro de app/src/main/assets.
set -euo pipefail
cd "$(dirname "$0")"
dest=app/src/main/assets
mkdir -p "$dest"
base=https://huggingface.co/SmilingWolf/wd-v1-4-convnext-tagger-v2/resolve/main
for f in model.onnx selected_tags.csv; do
  if [ -s "$dest/$f" ]; then
    echo "$f ya existe, no se descarga de nuevo."
    continue
  fi
  curl --fail --location --retry 3 "$base/$f" -o "$dest/$f.tmp"
  mv "$dest/$f.tmp" "$dest/$f"
done
# La app necesita estas etiquetas de personaje.
grep -q ',hatsune_miku,' "$dest/selected_tags.csv"
grep -q ',kasane_teto,' "$dest/selected_tags.csv"
ls -lh "$dest"

# Informe (no bloquea): rasgos que usa la detección inteligente.
for t in aqua_hair twintails very_long_hair headset necktie aqua_necktie detached_sleeves aqua_eyes \
         number_tattoo shoulder_tattoo red_hair twin_drills drill_hair red_eyes ahoge medium_hair; do
  if grep -q ",$t," "$dest/selected_tags.csv"; then echo "rasgo OK: $t"; else echo "rasgo AUSENTE: $t"; fi
done
