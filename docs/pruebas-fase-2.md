# Pruebas a mano de la fase 2

Qué se prueba: los mensajes viajan en paquetes con la cabecera del protocolo, firmados con Ed25519 y partidos en fragmentos cuando no entran en una escritura.

## Estado de la verificación

- [x] Tests automáticos de `protocol/`: 45 de 45 pasan. Usan libsodium de verdad, con vectores oficiales de Ed25519 y SHA-256.
- [x] La app compila (`assembleDebug`) y lint no da errores. Se compiló en Linux.
- [ ] Compilar en la PC con Windows.
- [x] En un emulador con Android 9, sin Bluetooth: libsodium carga, la clave se guarda cifrada, el ID se mantiene al reabrir la app y, si el archivo está dañado, se crea otra identidad sin que la app se cierre.
- [ ] Todo lo que sigue, con dos teléfonos.

## 1. Instalar

La fase 2 no se entiende con la fase 1: **los dos teléfonos tienen que tener la versión nueva.**

Para compilar en la PC (hace falta JDK 21, el que trae Android Studio):

```
.\gradlew.bat :protocol:test :app:assembleDebug :app:lintDebug
```

Si el teléfono tiene una versión compilada en otra máquina, Android no deja instalar encima: hay que desinstalarla primero.

- [ ] La app abre en los dos teléfonos y muestra "Tu ID" con 16 letras y números.
- [ ] Los dos ID son distintos.

## 2. Identidad

- [ ] Al conectarse, cada teléfono muestra el ID del otro con "(firma válida)". Coincide con el "Tu ID" que muestra el otro.
- [ ] Cerrar la app del todo y volver a abrirla: "Tu ID" no cambia.
- [ ] Reiniciar el teléfono: "Tu ID" no cambia.

Desinstalar la app borra la clave, así que ahí sí cambia. También cambia **una sola vez** al actualizar desde el primer APK de la fase 2: guardaba la clave sin cifrar, y esa clave se descarta.

## 3. Mensajes firmados

- [ ] Un mensaje corto llega una sola vez en cada sentido.
- [ ] `¿Está el ñandú? 🎸` llega igual.
- [ ] 10 mensajes seguidos y rápidos llegan completos y en orden.
- [ ] Dejar los dos conectados 3 minutos sin tocar nada y mandar otro mensaje: llega. En ese tiempo no aparece ningún aviso ni mensaje extra (el anuncio se repite cada 60 segundos y no se ve).

## 4. Mensajes largos (fragmentos)

El límite ahora es de 1.024 bytes y no depende del MTU. Un mensaje de más de unos 400 bytes sale partido.

- [ ] Un texto de unos 1.000 caracteres llega completo en cada sentido. Conviene que el principio y el final sean fáciles de reconocer.
- [ ] 5 textos largos seguidos llegan completos y en orden.
- [ ] Los dos mandan un texto largo a la vez y llegan los dos.
- [ ] Un texto que ocupa justo 1.024 bytes llega. Con un byte más aparece el aviso, no se manda y el texto queda en el campo.
- [ ] Cortar en el medio: mandar un texto largo y salir de la app enseguida. No llega un mensaje a medias, y al reconectar los mensajes nuevos llegan bien.

## 5. Versiones mezcladas

Solo si es fácil dejar la fase 1 en un teléfono:

- [ ] Al mandar un mensaje desde el teléfono con la fase 1, el de la fase 2 avisa que no se pudo leer y no muestra el mensaje. Ninguna app se cierra.

## 6. Lo que no tiene que haber cambiado

- [ ] Al salir de la app se corta la conexión, y al volver se reconecta sola.
- [ ] Girar la pantalla no corta la conexión ni borra los mensajes.

## Pendiente de la fase 1

- [ ] Medir el alcance con exactitud, **antes de la fase 3** (paso 7 de `docs/pruebas-fase-1.md`). Se puede hacer con esta versión.

## Si algo falla

Anotá el modelo y la versión de Android de cada teléfono, y qué decía la pantalla. Con el teléfono conectado a la PC, filtrá el Logcat de Android Studio por `Blu` y copiá esas líneas. Si la app se cierra al abrirla, lo más importante es el error que aparece como `FATAL EXCEPTION`.
