# Pruebas a mano de la fase 1

Qué se prueba: dos teléfonos Android con Blu se encuentran, se conectan y se mandan texto sin cifrar.

## Estado de la verificación

- [x] Tests automáticos de `protocol/`: 17 de 17 pasan.
- [x] La app Android compila (`assembleDebug`) y lint no da errores. Quedan 3 advertencias menores; una es que la app todavía no tiene ícono. Se compiló en Linux: falta repetirlo en la PC con Windows (paso 1).
- [ ] Pruebas con dos teléfonos: hechas en parte (ver los resultados).

## Resultados con teléfonos reales

Anotados el 2026-12-25. Dos teléfonos; uno es el Redmi Note 11.

- [x] Se conectan y se mandan mensajes, emojis incluidos.
- [x] Al salir de la app en un teléfono, la conexión se corta (es lo esperado) y al volver se reconecta sola.
- [ ] **Pendiente antes de la fase 3:** medir el alcance (paso 7). A simple vista es bueno, pero no se midió con exactitud.

Las casillas de los pasos de abajo que siguen vacías son pruebas de las que no hay un resultado anotado.

## Qué hace falta

- La PC con Windows y Android Studio, con la rama `fase-1` abierta y el SDK de Android 36 instalado.
- Dos teléfonos con Android 8 o superior. Uno es el Redmi Note 11.
- Un cable USB y la depuración USB activada en los dos teléfonos. En Xiaomi hay que activar también "Instalar vía USB", en las opciones de desarrollador.

## 1. Compilar

En la terminal de Android Studio, desde la carpeta del proyecto:

```
.\gradlew.bat :protocol:test :app:assembleDebug :app:lintDebug
```

- [ ] Termina con `BUILD SUCCESSFUL`. Si falla, copiá el primer error completo.

## 2. Instalar y dar permisos

En cada teléfono:

1. Instalá la app desde Android Studio (botón Run, eligiendo el teléfono).
2. Abrí Blu y tocá **Dar permisos**.
   - Android 12 o superior: pide "Dispositivos cercanos".
   - Android 11 o anterior: pide la ubicación. Elegí la precisa y dejá la ubicación prendida.
3. En el Redmi, para que MIUI no cierre la app: Ajustes → Aplicaciones → Blu → Ahorro de batería → **Sin restricciones**.
4. Subí el tiempo de apagado de pantalla a 10 minutos. Si la pantalla se apaga, la conexión se corta (es lo esperado en esta fase).

- [ ] Los dos muestran "Buscando un teléfono cerca…".
- [ ] Si rechazás los permisos, la app no se cierra y sigue ofreciendo darlos.

## 3. Encontrarse y conectarse

1. Cerrá Blu en los dos teléfonos y ponelos a un metro.
2. Abrí Blu en los dos y medí cuánto tardan.

- [x] Los dos pasan a "Conectado" sin tocar nada.
- [ ] Los dos muestran el mismo MTU.
- [ ] Repetilo 5 veces, cerrando la app del todo cada vez. El ID de conexión cambia en cada apertura, así que a veces inicia uno y a veces el otro. El que inicia muestra "Conectando…" antes de "Conectado"; conviene ver al menos una vez a cada teléfono en ese papel.

| Intento | ¿Conectó? | Segundos | ¿Cuál mostró "Conectando…"? | MTU |
| --- | --- | --- | --- | --- |
| 1 | | | | |
| 2 | | | | |
| 3 | | | | |
| 4 | | | | |
| 5 | | | | |

## 4. Mandar texto

- [ ] "Hola" de A a B llega una sola vez.
- [ ] "Hola" de B a A llega una sola vez.
- [ ] `¿Está el ñandú? 🎸` llega igual, con tildes y emoji.
- [ ] 10 mensajes seguidos y rápidos llegan completos y en orden.
- [ ] Los dos mandan a la vez y llega todo.
- [ ] El botón **Enviar** está apagado con el campo vacío o sin conexión.

Que un mensaje aparezca en tu pantalla quiere decir que salió de tu teléfono, no que llegó. Mirá siempre el otro.

## 5. Límite de tamaño

El contador muestra los bytes usados y el máximo: MTU − 3, con tope de 512.

- [ ] El máximo coincide con esa cuenta (MTU 517 → 512; MTU 512 → 509; MTU 247 → 244).
- [ ] Una "ñ" suma 2 bytes y 🎸 suma 4.
- [ ] Un texto que ocupa justo el máximo llega completo.
- [ ] Con un byte más, al tocar **Enviar** aparece el aviso, no se manda y el texto queda en el campo.

## 6. Cortes y reconexión

Después de un corte, la búsqueda puede tardar hasta 7 segundos en arrancar: Android limita cuántas veces se puede iniciar.

- [ ] Apagar el Bluetooth de A: A avisa que está apagado y B vuelve a buscar.
- [ ] Prenderlo de nuevo: se reconectan solos.
- [x] Salir de Blu en A con el botón de inicio: B vuelve a buscar. Al volver a A se reconectan.
- [ ] Girar la pantalla: no se corta la conexión ni se pierden los mensajes.
- [ ] Solo en Android 11 o anterior: con la ubicación apagada, mientras busca, la app pide prenderla.
- [ ] Si hay un tercer teléfono: abrir Blu ahí no corta la conexión de los otros dos.

## 7. Distancia máxima

**Pendiente. Hay que medirla antes de la fase 3.**

Al aire libre y con vista directa. A queda quieto y B se aleja, mandando un mensaje numerado cada 5 metros.

| Situación | Último mensaje que llegó (m) | Se cortó a los (m) | Se reconectó a los (m) |
| --- | --- | --- | --- |
| Teléfonos en la mano, vista directa | | | |
| Uno en el bolsillo | | | |
| Con gente o una pared en el medio | | | |

## Si algo falla

Anotá el modelo y la versión de Android de cada teléfono, y qué decía la línea de estado. Con el teléfono conectado a la PC, filtrá el Logcat de Android Studio por `BluBle` y copiá esas líneas.

La fase 1 se da por terminada cuando pasan los puntos 1 a 6. En ese momento se marca en el plan de `docs/protocolo.md`.
