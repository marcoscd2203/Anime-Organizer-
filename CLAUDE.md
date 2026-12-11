# Anime Organizer — guía para Claude

App Android (Kotlin + Jetpack Compose, minSdk 30) que detecta imágenes de Hatsune Miku y Kasane Teto
con el modelo WD v1.4 ConvNext v2 (ONNX Runtime) en el teléfono. Detalle funcional en `README.md`.

## Dónde se trabaja
- **Local (Windows, `D:\Anime Organizer`)** y **nube (claude.ai/code)** sobre el mismo repo
  `marcoscd2203/Anime-Organizer-`. La única fuente de verdad es GitHub: antes de empezar, `git pull`;
  al terminar, commit y push.
- **No hacer push directo a `main`** salvo pedido explícito: cada push a `main` (que no sea solo `.md`)
  compila y **publica un Release** que el actualizador de la app instala en el teléfono.
  Trabajar en una rama y abrir PR.

## Compilar y verificar
- La compilación oficial es el workflow `.github/workflows/build.yml` (GitHub Actions):
  descarga el modelo (~400 MB), lo cuantiza, compila `assembleDebug` y firma con la clave fija
  (secretos `SIGNING_KEYSTORE_B64`, `SIGNING_PASSWORD`).
- Local/nube: `bash prepare-model.sh` (o `SKIP_QUANTIZE=1 bash prepare-model.sh`) y luego
  `./gradlew assembleDebug`. Requiere Java 17 y Android SDK 35; en la nube puede no estar el SDK:
  en ese caso validar con el CI del PR.
- `app/src/main/assets/model.onnx` y `model-cache/` no se versionan.

## Versionado
- Cada cambio publicado sube `versionName`/`versionCode` en `app/build.gradle.kts` y el título de
  `README.md` (`# Anime Organizer X.Y`). Mensajes de commit: `X.Y: descripción en español`.
- No cambiar la firma ni el `applicationId`: rompe la actualización y la memoria de escaneo.

## Estilo
- Textos de la interfaz y documentación en español.
- Código en `app/src/main/java/com/animeorganizer/` (`cloud/`, `data/`, `ml/`, `scan/`, `search/`, `ui/`, `update/`).
