# Respaldo del chat y pendientes — 2026-12-11

## Hecho en esta sesión
| Versión | Cambio | Estado |
|---|---|---|
| 1.9 | Modelo INT8 parcial (variante e2) verificado en ARM | Publicada (PR #1) |
| 1.10 | Mover todas las imágenes marcadas juntas, sin el límite de 1000. Los permisos de Android se piden en bloques de 400 encadenados (`data/SystemBatches.kt`) | Publicada (PR #2) |
| 1.11 | Mover sin tocar "Permitir" en cada bloque, con el permiso "Gestión de contenido multimedia" (`MANAGE_MEDIA`, Android 12+). El aviso para activarlo está en `ui/MediaAccess.kt` | Publicada (PR #3) |
| 1.12 | Botón **Salir**, **Papelera** con acceso directo e **instalador normal** de Android para las actualizaciones | Publicada (PR #4) |
| 1.13 | Versiones de Miku (Snow, Sakura, Append, Magical Mirai, Racing, Chibi) cuentan como Miku y se muestran en Revisar; al actualizar solo se vuelven a analizar las imágenes con indicios; indicador de versión nueva y búsqueda de actualizaciones cada 30 minutos | Publicada (PR #6) |
| 1.14 | Buscador de cualquier personaje o descripción: índice de etiquetas de la galería, consultas en español o por nombre que se convierten en etiquetas con Danbooru y traducción, mover resultados a una carpeta; elegir la carpeta principal donde quedan todas las imágenes organizadas | Publicada (PR #7) |
| 1.15 | Android 11: mover sin avisos con "Acceso a todos los archivos"; Salir en medio de una búsqueda ya no cuenta como cierre inesperado; `AGENTS.md` queda en el repo | Publicada (PR #8) |
| 1.16 | Búsquedas recientes en el buscador; una búsqueda nueva ya no se mezcla con la anterior si se escribe rápido (la puntuación va de a una y el indicador de "buscando" lo maneja la última); el buscador se identifica ante Danbooru con la versión real de la app | Publicada (PR #9) |
| 1.17 | Búsqueda más precisa: si la IA reconoce al personaje, eso manda; los rasgos solo cuentan si coinciden mucho y no hay otro personaje claro; primero lo reconocido y después lo aproximado (≈); en imágenes de grupo los rasgos no cuentan (buscador y escaneo), para no confundir grupos como Roselia con Miku o Teto | Publicada (PR #10) |
| 1.18 | El buscador ya no pide "preparar" antes: al buscar un personaje trae sus datos de internet, analiza solo las imágenes que faltan y muestra resultados a medida que avanza; botón "Organizar en carpeta nueva"; resultados separados en "La IA lo reconoce" y "Parecidas por rasgos"; marcar para eliminar (papelera) o subir directo a Google Drive, Google Fotos u OneDrive (o con "Compartir"); aviso instantáneo de versión nueva por ntfy.sh con la app abierta y revisión cada 15 minutos con la app cerrada; búsqueda de personajes con filtro de color como Miku y Teto (solo se analizan las imágenes con su color de pelo; las huellas de color quedan guardadas en `color_index.bin`); "Mis personajes": se agrega un personaje por nombre y se analizan solas las imágenes con su color de pelo, al agregarlo y cada vez que se abre la app | Publicada (PR #11) |
| 1.19 | OneDrive ya no usa el inicio de sesión de Microsoft (OAuth), que exigía registrar la app en Microsoft Entra: las imágenes se entregan a la app de OneDrive del teléfono, que ya tiene la cuenta abierta, y ahí se elige la carpeta. Drive y Fotos siguen subiendo directo | Publicada (PR #12) |

### Detalle de la 1.12
- **Salir** (ícono de apagado en el encabezado, `ui/AppRoot.kt`):
  - Pide confirmación antes de cerrar.
  - Si hay una búsqueda, la cancela y espera a que se guarde la memoria (`Organizer.shutdown()`, máximo 8 s).
  - Detiene `ScanService`, hace `finishAndRemoveTask` y termina el proceso.
  - No deja salir mientras se están moviendo imágenes.
- **Papelera** (`ui/TrashScreen.kt`):
  - Se abre con el ícono de tacho en el encabezado o con el acceso directo del ícono de la app (`res/xml/shortcuts.xml`, acción `com.animeorganizer.OPEN_TRASH`).
  - Lista lo que está en la papelera con los días que le quedan.
  - Permite **Restaurar** o **Eliminar para siempre**; eliminar pide confirmación.
  - Las consultas están en `MediaRepository.queryTrashed` / `trashActionRequest`.
- **Actualizaciones** (`update/Updater.kt`):
  - Ya no se usa la instalación por sesión de `PackageInstaller`, que daba error; se borró `InstallReceiver`.
  - La APK verificada (misma firma, versión más nueva) se abre con `ACTION_VIEW` + `FileProvider` (`${applicationId}.updates`, `res/xml/update_paths.xml`).
  - El instalador se abre solo si la app está a la vista; si no, queda la notificación "Tocá para instalar".
  - En Ajustes aparece el botón **Instalar versión X**.

## Pendientes
Desde la 1.12 nada se probó en un teléfono real: solo compiló en CI. Probar en este orden.

### 1. Que el teléfono reciba versiones
- [ ] **Tener la 1.19 instalada.** Mirar la versión en Ajustes. Si quedó en una anterior a la 1.12, el instalador viejo puede fallar: instalar a mano la APK de la Release v1.19. Desde ahí las siguientes usan el instalador normal.
- [ ] **Aviso de versión nueva cuando salga la 1.20.** Con la app abierta debe aparecer segundos después de publicarse (ntfy.sh); con la app cerrada, en la revisión cada 15 minutos. Debe verse el ícono arriba, el punto en Ajustes, el botón **Instalar versión X** y la pantalla "¿Querés actualizar esta app?".

### 2. Buscador (1.14–1.18)
- [ ] **Buscar y organizar (1.18):** con imágenes sin analizar, buscar un personaje y comprobar que el análisis arranca solo, que los resultados van apareciendo y que "Organizar en carpeta nueva" mueve las reconocidas a una carpeta con su nombre. Pausar y volver a buscar lo mismo debe retomar. Marcar imágenes y probar "Eliminar" (van a la papelera).
- [ ] **Filtro de color (1.18):** buscar un personaje de pelo llamativo (rosa, turquesa…) con imágenes sin analizar; el aviso debe decir "solo se miran las que tienen pelo …" y el progreso, cuántas se descartaron por color. Buscar después otro personaje: las ya descartadas no deben volver a abrirse. Pelo negro, blanco o castaño no filtran.
- [ ] **Precisión (1.17):** buscar un personaje con parecidos (por ejemplo uno de pelo azul): arriba solo ese personaje y los ≈ al final, sin otros personajes conocidos. Las imágenes de grupo (Roselia) ya no deben salir como Miku ni Teto.
- [ ] **Búsquedas seguidas y recientes (1.16):** buscar dos cosas seguidas rápido y comprobar que quedan los resultados de la última; con el buscador vacío aparecen las recientes; la X y "Borrar historial" funcionan.
- [ ] **Consultas y carpeta principal (1.14):** buscar un personaje que el modelo no conoce (por rasgos), una descripción en español y "sin" algo; mover resultados a una carpeta; elegir otra carpeta principal en Configurar y comprobar que Miku y Teto se mueven ahí.

### 3. Mis personajes (1.18)
- [ ] Agregar un personaje por nombre (ej.: frieren) sin haber analizado la galería: tiene que avisar el color de pelo del filtro y arrancar el análisis solo. Al terminar, la tarjeta muestra cuántas reconoce; tocarla abre los resultados. Un análisis pausado no se reanuda solo hasta volver a abrir la app o agregar otro personaje.

### 4. Subir a la nube (1.18–1.19)
- [ ] **Drive y Fotos:** al pedir permiso por primera vez, elegir la cuenta cargada como usuario de prueba; otra cuenta la rechaza Google mientras la app esté en modo Prueba (o se agrega en Google Auth Platform → Público).
- [ ] **OneDrive:** con la app de OneDrive instalada y la cuenta abierta, elegir OneDrive debe abrirla para elegir la carpeta y subir. Sin la app instalada, debe avisarlo. "Otra app" abre Compartir.

### 5. Resto
- [ ] **Escaneo (1.13):** volver a escanear y comprobar que solo se repasan las imágenes con indicios (no toda la galería) y que aparecen las etiquetas de versión (Snow Miku…) en Revisar.
- [ ] **Salir (1.12/1.15):** Salir en medio de una búsqueda; al volver no se pierde lo analizado ni aparece un aviso de cierre inesperado. `Organizer.shutdown()` marca la búsqueda como terminada aunque el modelo no frene en 8 s.
- [ ] **Papelera (1.12):** Restaurar y Eliminar para siempre; comprobar si muestra imágenes que mandaron a la papelera otras apps (depende de lo que MediaStore deje leer).
- [ ] **Android 11 (1.15):** activar "Acceso a todos los archivos" desde el aviso de Organizar y comprobar que mover y deshacer ya no piden "Permitir". La papelera sigue pidiendo confirmación por bloque.

### Próxima versión (1.20)
- [ ] **Corregir el comentario de `AndroidManifest.xml` línea 5:** dice "No se pide permiso de Internet: todo es local", pero desde la 1.14 la app pide `INTERNET` (Danbooru, ntfy.sh, Drive, Fotos). Va con la 1.20 porque cambiar el manifiesto vuelve a publicar la Release.
- [ ] Arreglar lo que salga de las pruebas.

### Más adelante
- [ ] **Pruebas automáticas.** No hay `app/src/test` ni `androidTest`; hoy solo se verifica que compile. Empezar por lo que no necesita teléfono: `search/QueryResolver.kt` y el filtro de color.

### Hecho
- [x] **Limpieza del repo (2026-12-11):** borradas las ramas ya unidas en GitHub (solo queda `main`), sus ramas locales y las worktrees viejas; el `main` de `D:\Anime Organizer` quedó al día. Guías con todas las carpetas del código (PR #15).
- [x] **Registrar la app en Google (verificado el 2026-12-08):** proyecto `anime-organizer-517022` con Google Drive API y Photos Library API activadas; pantalla de consentimiento Externa en modo Prueba con 1 usuario de prueba; cliente OAuth **Android** con el paquete `com.animeorganizer` y el SHA-1 `75:7C:21:1C:89:6B:99:25:CF:C6:74:60:00:09:CB:9F:1E:77:63:FD`, igual al de la firma del CI.
- [x] **Registro en Microsoft Entra:** ya no hace falta desde la 1.19 (OneDrive usa su propia app).
- [x] **Unir el PR #11 (1.18)** y **`AGENTS.md`** en el repo (PR #5).

## Cómo se trabaja (recordatorio)
- Las ramas van con un PR; el CI corre con `gh workflow run build.yml --ref <rama>`.
- Al unir a `main` se publica una Release que el actualizador instala, salvo que el cambio sea solo de archivos `.md`. Cualquier otro cambio, aunque sea un comentario, vuelve a publicar la versión actual: los arreglos menores esperan a la próxima versión.
- Cada versión sube `versionName`/`versionCode` en `app/build.gradle.kts` y el título del `README.md`.
