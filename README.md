# 🍊 Orange N64

Emulador de Nintendo 64 para Android, del proyecto Orange de **zakponeck**
(vargvikernes05@gmail.com).

- Biblioteca Orange con búsqueda, favoritos, recientes, Continuar, colecciones/etiquetas,
  portadas manuales u online (solo al tocar, libretro-thumbnails), temas y estadísticas/logros locales.
- Importa tus propios juegos `.z64`, `.n64` o `.v64` (varios a la vez).
- Stick analógico táctil, cruceta, A/B, botones C amarillos, Z, L, R y START.
  También mando físico Bluetooth/USB (stick, cruceta, A/B, C con X/Y, L/R, Z con gatillos).
- Menú en partida con **↺ Reiniciar juego** visible y confirmación,
  10 estados guardables y salida.
- Resolución interna 320x240, 640x480 o 960x720 global o por juego, con perfil
  Equilibrado/Rendimiento/Compatibilidad y frameskip de presentación por juego.
- Trucos GameShark por juego, captura PNG, grabación GIF/MP4 (10 s), compartir
  estado/captura, controles movibles y tamaño por juego.
- Respaldo ZIP o WebDAV (tu servidor) de estados, partidas, portadas y ajustes (sin ROMs).
- Comprobación de actualización en GitHub solo al tocarla. Internet solo se usa
  en esas acciones que tú tocas.
- Universal arm64/ARM/x86_64/x86, Android 7+ con OpenGL ES 3.

**Sin juegos ni BIOS incluidos.** Cada quien importa sus propios archivos.
Proyecto sin afiliación con Nintendo.

## Núcleo y licencia

La emulación la hace **Mupen64Plus** (versión libretro
[mupen64plus-next](https://github.com/libretro/mupen64plus-libretro-nx))
con el plugin gráfico **GLideN64**, bajo licencia **GPL-2.0 o posterior**.
La app y el puente libretro son código propio de zakponeck, publicados aquí
junto con `build.sh` para recompilar el APK completo. Detalle en
[`docs/LICENCIAS.md`](docs/LICENCIAS.md).

## Compilar

Requiere JDK 17, Android SDK 35/build-tools 35 y NDK r26:

```bash
export JAVA_HOME=/ruta/al/jdk17
export ANDROID_HOME=/ruta/al/sdk
export ANDROID_NDK_HOME=/ruta/al/ndk-r26
./build.sh
```

Compilador para GitHub Actions en `docs/build.yml` (copiar a `.github/workflows/build.yml` en la web de GitHub):
Actions → «Compilar Orange N64» → Run workflow.

## v1.2.3
- **🔎 Búsqueda más ligera y sin acentos:** espera a que dejes de teclear para reconstruir la lista (bibliotecas grandes ya no se traban tecla a tecla) y «pokemon» encuentra «Pokémon».
- **🖼 Portadas ligeras:** miniaturas muestreadas según su tamaño real y caché acotada a 48; una portada manual de varios MP ya no se decodifica casi entera.
- **Pulido:** al volver a la biblioteca, borrar la copia temporal del juego sin copiar ya no traba la pantalla.
- Misma firma: instala encima. Compilado no es probado: falta prueba en el realme C75.

## v1.2.2
- **📂 Añadir sin copiar (sin duplicar):** al importar eliges sin copiar o copiando. Sin copiar guarda solo una referencia a tu .z64/.n64/.v64 o ZIP (con cabecera N64 validada); al jugar, solo ese juego va a cache temporal y se borra al volver a la biblioteca. Tu archivo original no se toca y quitarlo de la biblioteca no lo borra.
- **🧹 Liberar espacio** en Ajustes: borra cache temporal (juego sin copiar, capturas para compartir, respaldos temporales) y dice cuánto ocupan los juegos copiados y cuántos van sin copiar. Estados/partidas/portadas no se tocan.
- **✏️ Ocultar/mostrar botón por botón** en partida (☰): stick, cruceta, A/B, C, L/Z/R y START, guardado por juego, con Mostrar todos; el ☰ Menú nunca se oculta. ↺ Reiniciar juego sigue visible en el menú con confirmación.
- **Pulido:** insets de barras del sistema, barra lateral con scroll en horizontal, puerta anti doble toque al jugar/importar, atrás termina la edición de controles en vez de dejarte dentro, captura sin estirar el aspecto y sin entradas vacías en galería si falla, diálogos naranja oscuro.
- Sin multijugador fingido: sigue siendo de un jugador (Mupen64Plus/GLideN64). Misma firma: instala encima. Compilado no es probado: falta prueba en el realme C75 (sin copiar desde SD, ocultar botones, Liberar espacio).

## v1.1.0

- Ir a inicio/recientes ya no reinicia el juego: la ventana se desacopla y se
  vuelve a acoplar al regresar.
- Botones multitáctiles por dedo (no se quedan pegados), stick con zona muerta
  y limpieza de controles al pausar/abrir el menú.
- El audio se pausa con el juego y se cierra limpio al salir.
- Guardar/cargar estado confirma el resultado real del núcleo, escribe de forma
  atómica y funciona con el juego en pausa.
- Importar valida la cabecera N64, no sobrescribe juegos ya importados
  (crea «nombre (2)») y descarta copias incompletas; tope 128 MB.
- Ritmo de fotogramas sin ráfagas tras tirones; sin permisos de internet ni
  vibración (no se usaban).

## v1.2.1
- Importar ZIP con ROMs .z64/.n64/.v64 dentro: se extrae solo lo válido
  (cabecera N64 comprobada), atómico y sin sobrescribir.
- Botones: deslizar el dedo fuera suelta y volver a entrar pulsa,
  manteniendo el multitáctil por puntero.
- El stick analógico también responde si es el segundo dedo en pantalla.

## v1.2.0

- Portadas manuales y online al tocar (libretro-thumbnails, Nintendo 64).
- Trucos GameShark por juego con validación de formato y activar/desactivar.
- Captura PNG a Pictures/Orange N64; grabación GIF y MP4 de hasta 10 s
  (GIF a Pictures, MP4 a Movies); compartir estado y captura.
- Respaldo ZIP exportable/importable y WebDAV (subir/bajar a tu servidor)
  de estados, partidas guardadas, portadas y ajustes. Sin ROMs; la contraseña
  WebDAV no viaja dentro del respaldo.
- Controles movibles por grupo y tamaño ajustable, guardados por juego.
- Perfil por juego: resolución, Equilibrado/Rendimiento/Compatibilidad
  (framebuffer y copias a RDRAM del núcleo) y frameskip de presentación.
- Estadísticas y logros locales, colecciones/etiquetas, 4 temas y
  comprobación de actualización en GitHub al tocarla.
- Sin multijugador: el núcleo/puente actual es de un jugador y no se finge
  un modo que no funciona de verdad.
