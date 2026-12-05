# Anime Organizer 0.3

App Android (11 o superior) que encuentra imágenes de **Hatsune Miku** y **Kasane Teto** en el
teléfono con inteligencia artificial local y las reúne en `Pictures/Miku y Teto`.

> Estado: código completo en Kotlin, **todavía no compilado ni probado en un teléfono**.

## Cómo funciona

- **Modelo:** WD v1.4 ConvNext v2 (SmilingWolf, Apache-2.0) en ONNX Runtime. Analiza cada imagen
  sin conexión; la app no tiene permiso de Internet.
- **Escanear:** lee las imágenes JPG, PNG, WebP y GIF que Android indexa (MediaStore). El escaneo
  muestra progreso, se puede cancelar y sigue funcionando aunque gires la pantalla.
- **GIF animados:** se analizan varios fotogramas repartidos (6 por defecto, configurable de 1 a 12).
- **Análisis profundo (opcional):** si no encuentra al personaje en la imagen completa, revisa 5
  recortes. Sirve para grupos, pero es hasta 6 veces más lento.
- **Revisar:** cuadrícula con miniaturas, puntuación separada para Miku y Teto, y filtros
  (Todas, Miku, Teto, Juntas, Duplicadas).
- **Duplicados:** copias exactas (SHA-256) e imágenes casi iguales (huella perceptual dHash),
  comparadas también con lo que ya está en la carpeta de destino. Aparecen sin marcar; nunca se
  borran.
- **Organizar:** Android pide confirmación y el archivo original se **mueve** sin recomprimir:
  conserva resolución, calidad y formato. Si ya existe un archivo con el mismo nombre, se agrega
  un sufijo, por ejemplo `imagen (1).png`.
- **Configurar:** confianza mínima (60 % por defecto), personajes activados, análisis profundo y
  fotogramas por GIF.

## Compilar con GitHub Actions (recomendado)

1. Subí este proyecto a un repositorio de GitHub, en la rama `main`.
2. El workflow **Compilar AnimeOrganizer.apk** se ejecuta solo (o desde Actions → Run workflow).
   Descarga el modelo (~400 MB), compila y publica `AnimeOrganizer.apk` como artefacto.

## Compilar en una computadora

Requisitos: Java 17 y Android SDK 35 (por ejemplo, con Android Studio).

```bash
bash prepare-model.sh
./gradlew assembleDebug
```

El APK queda en `app/build/outputs/apk/debug/`.

## Estructura

```
app/src/main/java/com/animeorganizer/
├── MainActivity.kt         Punto de entrada
├── MainViewModel.kt        Estado de la app, escaneo y movimiento
├── data/                   Personajes, ajustes, acceso a MediaStore
├── ml/Tagger.kt            Modelo ONNX: preparación de la imagen e inferencia
├── scan/                   Decodificación, GIF, recortes, duplicados, motor de escaneo
└── ui/                     Pantallas Compose y tema turquesa/carmesí
```

## Limitaciones conocidas

- El APK pesa ~400 MB por el modelo, y la primera vez el modelo se copia al almacenamiento
  interno (otros ~400 MB).
- Un análisis tarda aproximadamente 1–3 segundos por imagen en el procesador del teléfono.
- Solo ve imágenes indexadas por Android: no las carpetas con `.nomedia` ni `Android/data`.
- WebP animados: solo se analiza el primer fotograma.
- El escaneo se detiene si se cierra la app.
