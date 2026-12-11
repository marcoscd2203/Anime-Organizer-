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
- [ ] **Probar la 1.12 en el teléfono.** Nada se probó en un dispositivo real; solo compiló en CI.
- [ ] **Pasar de 1.11 a 1.12.** Todavía usa el instalador viejo y puede fallar. Si falla, instalar la APK a mano desde la Release v1.12; desde ahí, las siguientes usan el instalador normal.
- [ ] **Confirmar que el actualizador funciona** cuando salga la 1.13: debe aparecer la pantalla "¿Querés actualizar esta app?".
- [ ] **Probar la 1.13:** volver a escanear y comprobar que solo se repasan las imágenes con indicios (no toda la galería) y que aparecen las etiquetas de versión (Snow Miku…) en Revisar.
- [ ] **Probar la 1.14:** buscar un personaje que el modelo no conoce (por rasgos), una descripción en español y "sin" algo; mover resultados a una carpeta; elegir otra carpeta principal en Configurar y comprobar que Miku y Teto se mueven ahí.
- [ ] **Probar el indicador de versión nueva** cuando salga la 1.14: ícono arriba, punto en Ajustes y aviso con "Descargar" (la búsqueda corre cada 30 minutos).
- [ ] **Revisar la Papelera.** Comprobar si muestra imágenes que mandaron a la papelera otras apps; depende de lo que MediaStore deje leer.
- [ ] **Revisar la memoria de escaneo al salir.** Probar **Salir** en medio de una búsqueda y comprobar que al volver no se pierde lo analizado ni aparece un aviso de cierre inesperado. En la 1.15, `Organizer.shutdown()` marca la búsqueda como terminada aunque el modelo no llegue a frenar en 8 s.
- [ ] **Android 11 (1.15).** En un teléfono con Android 11, activar "Acceso a todos los archivos" desde el aviso de Organizar y comprobar que mover y deshacer ya no piden "Permitir". La papelera sigue pidiendo confirmación por bloque.
- [ ] **Probar la 1.18:** con imágenes sin analizar, buscar un personaje y comprobar que el análisis arranca solo, que los resultados van apareciendo y que "Organizar en carpeta nueva" mueve las reconocidas a una carpeta con su nombre. Pausar y volver a buscar lo mismo debe retomar. Marcar imágenes y probar "Eliminar" (van a la papelera) y el botón de nube (Drive, Fotos y OneDrive directo; "Otra app" abre Compartir).
- [ ] **Probar "Mis personajes" (1.18):** agregar un personaje por nombre (ej.: frieren) sin haber analizado la galería; tiene que avisar el color de pelo del filtro y arrancar el análisis solo. Al terminar, la tarjeta muestra cuántas reconoce; tocarlo abre los resultados. Pausar el análisis no debe reanudarse solo hasta volver a abrir la app o agregar otro personaje.
- [ ] **Probar el filtro de color del buscador (1.18):** buscar un personaje de pelo llamativo (rosa, turquesa…) con imágenes sin analizar; el aviso debe decir "solo se miran las que tienen pelo …" y el progreso, cuántas se descartaron por color. Buscar después otro personaje: las ya descartadas por color no deben volver a abrirse. Personajes de pelo negro, blanco o castaño no filtran.
- [ ] **Probar la 1.17:** buscar un personaje con parecidos (por ejemplo uno de pelo azul) y comprobar que arriba salen solo imágenes de ese personaje y que los ≈ van al final sin otros personajes conocidos. Comprobar que imágenes de grupo (Roselia) ya no salen como Miku ni Teto.
- [ ] **Probar la 1.16:** buscar dos cosas seguidas rápido y comprobar que quedan los resultados de la última; que aparezcan las búsquedas recientes con el buscador vacío y que la X y "Borrar historial" funcionen.
- [ ] **Probar el aviso instantáneo cuando salga la 1.19:** con la 1.18 instalada y la app abierta, la versión nueva debe aparecer segundos después de publicarse.
- [ ] **Probar OneDrive (1.19):** con la app de OneDrive instalada y la cuenta abierta, marcar imágenes en el buscador y elegir OneDrive; tiene que abrirse OneDrive para elegir la carpeta y subirlas. Sin la app de OneDrive instalada, debe avisarlo.
- [ ] **Probar Drive y Fotos en el teléfono:** al pedir permiso por primera vez hay que elegir la cuenta cargada como usuario de prueba; otra cuenta la rechaza Google mientras la app esté en modo Prueba (o se agrega como usuario de prueba en Google Auth Platform → Público).
- [x] **Registrar la app en Google (verificado el 2026-12-08):** proyecto `anime-organizer-517022` con Google Drive API y Photos Library API activadas; pantalla de consentimiento Externa en modo Prueba con 1 usuario de prueba; cliente OAuth **Android** con el paquete `com.animeorganizer` y el SHA-1 `75:7C:21:1C:89:6B:99:25:CF:C6:74:60:00:09:CB:9F:1E:77:63:FD`, igual al de la firma del CI.
- [x] **Unir el PR #11 (1.18):** unido, Release v1.18 publicada.
- [x] **Registro en Microsoft Entra:** ya no hace falta desde la 1.19 (OneDrive usa su propia app).
- [ ] **Corregir el comentario de `AndroidManifest.xml` línea 5** en la próxima versión (1.20): dice "No se pide permiso de Internet: todo es local", pero desde la 1.14 la app pide `INTERNET` (Danbooru, ntfy.sh, Drive, Fotos). No se corrige sola porque cambiar el manifiesto vuelve a publicar la Release.
- [ ] **Agregar pruebas automáticas.** No hay `app/src/test` ni `androidTest`; hoy solo se verifica que compile.
- [x] **Limpieza del repo (2026-12-11):** borradas las 8 ramas ya unidas en GitHub, sus ramas locales y las worktrees viejas; el `main` de `D:\Anime Organizer` quedó al día.
- [x] **`AGENTS.md`**: ya está en el repo desde el PR #5.

## Cómo se trabaja (recordatorio)
- Las ramas van con un PR; el CI corre con `gh workflow run build.yml --ref <rama>`.
- Al unir a `main` se publica una Release que el actualizador instala.
- Cada versión sube `versionName`/`versionCode` en `app/build.gradle.kts` y el título del `README.md`.
