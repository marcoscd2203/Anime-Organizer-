# Anime Organizer 1.19

App Android (11 o superior) que encuentra imágenes de **Hatsune Miku** y **Kasane Teto** en el
teléfono con inteligencia artificial local y las reúne en `Pictures/Miku y Teto`.

> Estado: compila en GitHub Actions; **todavía no probado en un teléfono**.

## Cómo funciona

### Buscador (1.14)
- Botón de lupa arriba o tarjeta "Abrir el buscador": encuentra **cualquier personaje o
  descripción** ("chica de pelo rosa con orejas de gato", "frieren", "genshin", "sin gafas").
- **Mis personajes (1.18):** en el buscador se agrega un personaje escribiendo su nombre. La app busca
  sus rasgos en internet (Danbooru), arma el filtro con su color de pelo y analiza sola las imágenes de
  ese color, sin analizar todo el teléfono antes. Cada vez que se abre la app sigue con las imágenes
  nuevas y muestra cuántas reconoce de cada uno; tocar uno abre sus resultados para organizarlos.
- **Buscar personajes con filtro de color (1.18):** como con Miku y Teto, al buscar un personaje la app
  mira primero los colores de cada imagen y la IA analiza solo las que tienen su color de pelo (sacado
  de sus datos de internet). La huella de color queda guardada: buscar otro personaje después descarta
  al instante las imágenes que no corresponden, sin volver a abrirlas. En modo Exhaustivo se analiza todo.
- **Aviso instantáneo de versión nueva (1.18):** al publicar una versión, GitHub manda un aviso por
  ntfy.sh y la app abierta la busca en el momento. Con la app cerrada sigue revisando sola cada 15 minutos
  y, al abrirla, detecta las versiones publicadas en las últimas 12 horas.
- **Eliminar o subir a la nube (1.19):** en los resultados del buscador se marcan imágenes y se pueden
  mandar a la papelera de Android o subir a la nube. Google Drive y Google Fotos suben directo
  desde la app (la primera vez piden permiso a la cuenta) a «Anime Organizer/<búsqueda>» o al álbum
  «Anime Organizer - <búsqueda>», con barra de progreso y botón para cancelar. OneDrive se las pasa a
  la app de OneDrive del teléfono (con su cuenta ya abierta), donde se elige la carpeta. "Otra app
  (Compartir)" usa las apps instaladas (Mega, Dropbox…), hasta 500 por vez.
- **Buscar y organizar (1.18):** no hace falta preparar nada antes. Se escribe el personaje, la app
  trae sus datos de internet y, si hay imágenes que la IA todavía no miró, las analiza sola en segundo
  plano; los resultados aparecen a medida que avanza. Al terminar, "Organizar en carpeta nueva" marca
  las imágenes donde la IA reconoce al personaje y las mueve a una carpeta con su nombre. Cada imagen
  se analiza una sola vez: las búsquedas siguientes son instantáneas.
- **Sin saber etiquetas:** se escribe en español o con el nombre del personaje y la consulta se
  convierte sola en etiquetas: diccionario propio (colores, ropa, rasgos), autocompletado de
  **Danbooru** (personajes, series y alias) y traducción con **MyMemory** para lo demás. Si el
  modelo no conoce a un personaje, se arma su descripción con las etiquetas que más lo acompañan
  en Danbooru (pelo, ojos, ropa) y se busca por rasgos (resultados con ≈).
- Solo se envía por internet el texto buscado; las respuestas se guardan y la misma búsqueda
  después funciona sin conexión. Sin internet usa el diccionario y las etiquetas del modelo.
- Cada condición aparece como una ficha (se quita tocándola; "sin" o "-" excluye). Los resultados
  se ordenan por coincidencia y se pueden mover a `<carpeta principal>/<carpeta>`.
- **Búsqueda más precisa (1.17):** al buscar un personaje, primero salen las imágenes donde la IA lo
  reconoce y después las parecidas por rasgos (marcadas con ≈). Los rasgos solos tienen que coincidir mucho,
  y si la IA ve con seguridad a otro personaje, esa imagen no aparece como parecida. En imágenes con
  varias chicas los rasgos no cuentan (ni en el buscador ni en el escaneo de Miku y Teto): el pelo de
  una y el peinado de otra ya no se confunden con un personaje. La primera búsqueda de la 1.17 vuelve a
  analizar las imágenes que tenían algún indicio de Miku o Teto.
- **Búsquedas recientes (1.16):** con el buscador vacío aparecen las últimas 10 búsquedas; se
  repiten tocándolas, se olvidan con la X o todas con "Borrar historial". Solo se guardan en el
  teléfono.

### Carpeta principal (1.14)
- Configurar → "Dónde se guardan" → **Elegir carpeta**: se elige con el selector de Android
  dónde quedan todas las imágenes organizadas (por defecto `Pictures`). Adentro se crean
  `Miku y Teto`, `Anime Studio` y las carpetas del buscador. Android solo permite guardar imágenes
  dentro de `Pictures` o `DCIM` de la memoria interna. Lo que ya se movió queda donde está.

### Motor de búsqueda inteligente
- **Modelo:** WD v1.4 ConvNext v2 (SmilingWolf, Apache-2.0) en ONNX Runtime. Analiza cada imagen
  sin conexión: ninguna imagen sale del teléfono. Internet se usa para las actualizaciones y
  para entender las búsquedas (solo se envía el texto buscado).
- **Dos fuentes de evidencia:** la etiqueta del personaje (`hatsune_miku`, `kasane_teto`) y sus
  **rasgos** (pelo turquesa + coletas + auriculares, corbata, tatuaje "01"… para Miku; pelo rojo +
  tirabuzones para Teto). Los rasgos encuentran fan art, chibi y 3D donde la etiqueta falla; se
  marcan con ≈ y nunca cuentan como "seguras".
- **Versiones de Miku (1.13):** el modelo tiene etiquetas propias para Snow Miku, Sakura Miku,
  Miku Append, Magical Mirai, Racing Miku y Chibi Miku. En esas imágenes la etiqueta
  `hatsune_miku` a veces sale baja; ahora la de la versión cuenta igual que la principal (también
  para "Seguras"), y la versión aparece en la tarjeta de Revisar y en el visor. Al actualizar, la
  memoria de escaneo vuelve a analizar solo las imágenes que ya tenían algún indicio (etiqueta del
  personaje, color de pelo o peinado de al menos 20 %), no toda la galería.
- **Niveles de confianza:** Seguras, Probables y Dudosas (cerca del umbral, se muestran sin marcar).
- **GIF animados:** varios fotogramas repartidos (hasta 3, 4 u 8 según el modo); se detiene en
  cuanto encuentra al personaje o si el primer fotograma no tiene indicios.
- **Memoria de escaneo:** se guarda lo que la IA vio en cada imagen (también las descartadas por
  el filtro de color), cada 30 segundos durante la búsqueda. Volver a escanear solo analiza las
  imágenes nuevas o modificadas, y cambiar la sensibilidad actualiza los resultados al instante.
  Cada imagen se reconoce por nombre, tamaño y fecha, así que se recuerda aunque se mueva de carpeta.
  Para que la memoria sobreviva a las actualizaciones, la APK se firma siempre con la misma clave
  (secretos `SIGNING_KEYSTORE_B64` y `SIGNING_PASSWORD` del repositorio).
  El guardado reemplaza el archivo en un solo paso (si la app se cierra en ese momento, no se
  pierde), y el formato guarda los nombres de las etiquetas: si una versión nueva cambia los
  rasgos, la memoria se adapta en lugar de borrarse. Después de cada escaneo se deja una copia en
  `Descargas/Anime Organizer/memoria-de-escaneo.aomem`, que sobrevive a una desinstalación y se
  recupera con Ajustes → Memoria de escaneo → "Restaurar copia".
- **Duplicados:** copias exactas (SHA-256) y casi iguales (dHash), comparadas también con lo que ya
  está en la carpeta de destino. Se muestran como "Repetidas" y no se marcan solas.

### Velocidad
- **Modelo INT8 parcial (1.9):** las convoluciones 1x1 que expanden canales (todas las etapas)
  y las que los reducen en la etapa 2 calculan en INT8, calibradas con imágenes reales; la GELU
  va fusionada. En el servidor ARM de GitHub: 445 ms por imagen a 448 px contra 1141 ms del
  modelo FP16 de la 1.8 (~2,5 veces más rápido), y el modelo baja de 194 a 170 MB. Sin
  detecciones perdidas ni falsos positivos nuevos en las imágenes de prueba. El modelo se
  comprime y verifica en ARM porque en x86 el INT8 redondea distinto.
- **Modos de búsqueda:** Rápido (por defecto), Equilibrado y Exhaustivo.
- **Filtro de color previo:** en milisegundos descarta, sin usar la IA, las imágenes sin pelo
  turquesa/celeste (Miku, Snow Miku) ni rojo/rosa (Teto, Sakura Miku). En modo Equilibrado se
  conservan las imágenes en blanco y negro (manga, bocetos).
- **Carpetas:** se elige dónde buscar; las fotos de la cámara (DCIM) empiezan excluidas.
- **Miniaturas del sistema** en lugar de decodificar cada foto completa, preparadas en paralelo
  mientras la IA analiza.
- **Celulares con procesadores modestos (POCO X7, Samsung A53…):** la primera vez se prueba cuántos
  núcleos usar: solo los rápidos, rápidos + medianos, o 4. Usar los núcleos lentos hacía ir todo a
  su ritmo (en GitHub: 2 hilos 677 ms, 4 hilos 699 ms). El modo Rápido analiza a 384 px en vez de
  448: con las imágenes de prueba se conservaron las 13 de Miku/Teto sin falsos positivos nuevos y
  es ~26 % más rápido (a 352 px o menos aparecían errores, por eso no se baja más).
- **Motor de IA automático:** la primera vez se comparan el procesador, XNNPACK y NNAPI, y se usa
  el más rápido que da los mismos resultados.
- **Varias imágenes por vez (1, 3 o 5):** el modelo convertido normalizaba cada capa promediando
  sobre el eje del lote, lo que mezclaba las imágenes entre sí. Al compilar se reescribe esa
  normalización para que sea por imagen, y se verifica que 5 juntas den lo mismo que de a una
  (diferencia 0,000001). En el procesador de prueba no resultó más rápido (≈420 ms por imagen de a
  una contra ≈480 ms en lotes), así que por defecto se analiza de a una.
- **Recuperación si la app se cierra:** se detecta el motivo (falta de memoria, error del motor de
  IA, imagen dañada) y la búsqueda se retoma sola desde donde quedó, con menos imágenes por vez y,
  si falló el acelerador, con el procesador. Las imágenes que se estaban procesando se revisan al
  final de a una; si una sola vuelve a cerrar la app, se marca como dañada y se saltea.
- **Recortes y fotogramas extra** solo cuando una imagen queda cerca de coincidir.
- **Segundo plano:** la búsqueda corre en un servicio en primer plano con notificación de progreso
  (y botón Cancelar) y un wake lock parcial, así sigue a la misma velocidad con el teléfono
  bloqueado o la app cerrada. Se puede pedir quitar las restricciones de batería.
- **Guardado cada 200 imágenes:** si el proceso se corta, el siguiente escaneo sigue desde ahí.

### Actualizaciones automáticas
- Cada 30 minutos (y con "Buscar ahora" en Ajustes) consulta la última versión principal en GitHub
  Releases, la descarga (por defecto solo con Wi-Fi), comprueba que esté firmada con la misma clave
  que la instalada y la instala. Nunca durante una búsqueda.
- La descarga (~230 MB) la hace el administrador de descargas de Android: muestra el progreso en la
  notificación, sigue aunque se cierre la app y retoma si se corta la conexión. Antes la hacía una
  tarea en segundo plano que Android corta a los ~10 minutos, y por eso nunca terminaba.
- Cuando hay una versión nueva publicada, la app lo indica (1.13): ícono de actualización arriba,
  punto en la pestaña Ajustes y un aviso en Actualizaciones con el botón "Descargar".
- En Ajustes → Actualizaciones, "Cancelar descarga" la detiene y borra lo bajado. La actualización
  automática no vuelve a bajar esa versión: solo con "Buscar ahora" o cuando salga una más nueva.
- Android pide permitir "instalar apps desconocidas" la primera vez. La instalación es la normal de
  Android: con la versión descargada y verificada se abre su pantalla "¿Querés actualizar esta app?"
  (o se toca la notificación, o **Instalar versión X** en Ajustes) y se confirma con Actualizar.
- Solo funciona con la firma fija (secretos `SIGNING_KEYSTORE_B64` y `SIGNING_PASSWORD`): las
  versiones con firma temporal se publican como "de prueba" y el actualizador las ignora.

### Interfaz
- **Diseño 1.1:** paleta turquesa/carmesí completa en modo claro y oscuro, íconos nuevos en la
  barra inferior (rellenos en la pestaña activa), transiciones deslizantes entre pestañas, tarjetas
  con íconos, pantalla de inicio con el ícono de la app, vibración suave al marcar y zoom con doble
  toque en el visor.
- **Escanear:** progreso en anillo con tiempo restante, tira de imágenes recién encontradas y
  resumen por confianza.
- **Revisar:** cuadrícula por secciones (Seguras, Probables, Dudosas), filtros (Miku, Teto,
  Juntas, Repetidas), visor a pantalla completa deslizable y barra flotante de selección.
- **Eliminar desde Revisar:** las marcadas (por ejemplo, las Repetidas) se pueden mandar a la
  papelera de Android, recuperables unos 30 días.
- **Organizar:** vista previa, resumen y movimiento con confirmación de Android. El archivo
  original se mueve sin recomprimir y se puede **deshacer**. Se pueden mover **todas las
  marcadas juntas**, sin límite: Android no acepta pedir permiso por miles de imágenes en un solo
  aviso, así que lo pide de a 400 (se encadenan solos) y al final se mueven todas. Lo mismo para
  la papelera, deshacer y Studio. Si se cancela un aviso, se aplica solo lo ya aceptado.
  En Android 12 o superior, el botón "Activar" lleva a "Gestión de contenido multimedia": con
  ese acceso, Android aprueba solo mover y mandar a la papelera, sin ningún aviso, y se mueven
  todas de una vez. En Android 11 ese acceso no existe: el botón lleva a "Acceso a todos los
  archivos", que permite mover (y deshacer) sin avisos; la papelera sigue pidiendo confirmación.
- **Studio:** busca las imágenes creadas por **Anime Studio**. Android 11+ registra qué app creó
  cada archivo; se detectan solas las fuentes (app, carpeta o nombres de archivo) que contienen
  "Anime Studio", y se puede elegir a mano otra app o carpeta (se recuerda). Buscar por nombre,
  ordenar por fecha, tamaño o nombre, ver en grande manteniendo apretada una imagen, **mover** a `Pictures/Anime Studio` o **eliminar** (van a la
  papelera de Android, recuperables unos 30 días). Ambas acciones piden confirmación del sistema.
- **Papelera:** botón con el tacho arriba a la derecha, o manteniendo apretado el ícono de la app
  → "Papelera". Muestra las imágenes en la papelera de Android con los días que les quedan;
  se pueden marcar (o "Todas") y **restaurar** a su carpeta o **eliminar para siempre** (pide
  confirmación). Android solo deja ver las que la app puede leer.
- **Salir:** botón de apagado arriba a la derecha. Cancela la búsqueda si hay una (guardando lo
  analizado), detiene el servicio en segundo plano y cierra la app por completo, también de
  "Recientes". No deja salir mientras se están moviendo imágenes. Salir nunca cuenta como cierre
  inesperado: al volver no se achica el lote ni se deja de usar el acelerador.
- **Configurar:** sensibilidad (con el número de resultados en vivo), personajes, rasgos, dudosas,
  recortes, fotogramas de GIF y memoria de escaneo.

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
├── Organizer.kt            Estado de la app, escaneo y movimiento
├── ScanService.kt          Búsqueda en segundo plano (servicio en primer plano)
├── Studio.kt               Imágenes de Anime Studio: fuentes, orden, mover y eliminar
├── data/                   Personajes, ajustes, acceso a MediaStore
├── ml/Tagger.kt            Modelo ONNX: preparación de la imagen e inferencia
├── scan/                   Decodificación, GIF, recortes, duplicados, motor de escaneo
└── ui/                     Pantallas Compose y tema turquesa/carmesí
```

## Limitaciones conocidas

- El modelo se comprime al compilar (`scripts/quantize_model.py`): se prueban INT8 dinámico,
  pesos INT8, INT8 estático parcial ("int8-e2") y pesos FP16, y se elige el más chico que pasa
  la verificación con imágenes de prueba y no es más lento; si ninguno pasa, se usa el original.
  int8-e2 se acepta si no cambia ninguna detección de Miku/Teto ni agrega falsos positivos en
  fotos comunes, aunque algún rasgo puntual se mueva más que con FP16. La APK incluye solo
  procesadores ARM (celulares), no x86 (emuladores).
- La primera vez, el modelo se copia al almacenamiento interno (ocupa lo mismo otra vez).
- Un análisis tarda aproximadamente 1–3 segundos por imagen en el procesador del teléfono.
- Solo ve imágenes indexadas por Android: no las carpetas con `.nomedia` ni `Android/data`.
- WebP animados: solo se analiza el primer fotograma.
- Studio: si Android no registró la app de origen y ni la carpeta ni los archivos se llaman
  "Anime Studio", hay que elegir la fuente a mano.
- La detección por rasgos puede confundir personajes parecidos (por eso nunca cuenta como segura).
