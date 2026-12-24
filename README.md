# 🍊 Orange N64

Emulador de Nintendo 64 para Android, del proyecto Orange de **zakponeck**
(vargvikernes05@gmail.com).

- Biblioteca Orange con búsqueda, favoritos, recientes y Continuar.
- Importa tus propios juegos `.z64`, `.n64` o `.v64` (varios a la vez).
- Stick analógico táctil, cruceta, A/B, botones C amarillos, Z, L, R y START.
  También mando físico Bluetooth/USB (stick, cruceta, A/B, C con X/Y, L/R, Z con gatillos).
- Menú en partida con **↺ Reiniciar juego** visible y confirmación,
  10 estados guardables y salida.
- Resolución interna 320x240, 640x480 o 960x720 (Ajustes).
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
