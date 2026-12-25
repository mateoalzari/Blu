# Blu — reglas del proyecto

Blu es una app de mensajería de texto por Bluetooth Low Energy (BLE) con reenvío mesh, pensada para lugares con mucha gente y poca señal (recitales, festivales, estadios). Funciona sin internet, sin servidores y sin cuentas.

La especificación completa está en `docs/protocolo.md`. Es la fuente de verdad del proyecto.

## Reglas

- Seguir `docs/protocolo.md`. Si algo no está definido ahí, preguntar antes de inventarlo.
- Trabajar solo en la fase que se pide. No adelantar funciones de fases siguientes.
- Separar el código en dos partes:
  - `protocol/`: lógica del protocolo (paquetes, firma, deduplicación, TTL, límites de spam) en Kotlin puro, sin dependencias de Android ni de Bluetooth.
  - `app/`: la app Android, con el transporte BLE y la interfaz.
- Toda la lógica de `protocol/` lleva tests automáticos (JUnit). Los tests tienen que pasar antes de dar una fase por terminada.
- Nada de criptografía propia: usar solo libsodium (por ejemplo, Lazysodium en Android). Única excepción: Android Keystore, para cifrar la clave privada guardada en el teléfono.
- Pedir permiso antes de agregar cualquier biblioteca nueva.
- Toda decisión que se tome y no esté en los documentos se anota en `CLAUDE.md` o en `docs/protocolo.md` antes de seguir.
- La app es solo texto: nada de audio, imágenes, stickers ni video en los mensajes.
- Al terminar cada fase, escribir en `docs/pruebas-fase-N.md` qué hay que probar a mano con los teléfonos, paso a paso.

## Stack

- Android: Kotlin, Jetpack Compose, minSdk 26.
- applicationId: `io.github.mateoalzari.blu`. Paquetes: `io.github.mateoalzari.blu.protocol` (módulo `protocol/`) e `io.github.mateoalzari.blu.app` (módulo `app/`).
- Bibliotecas aprobadas: Kotlin, Android Gradle Plugin, AndroidX Core, Activity Compose, Compose (BOM y Material 3), Lifecycle ViewModel Compose, kotlinx-coroutines, JUnit y Lazysodium (firma y hash).
- Lazysodium: la app usa `lazysodium-android` y los tests de `protocol/` usan `lazysodium-java`. Las dos necesitan JNA, que entra solo como dependencia suya. El código que las llama es uno solo, `SodiumCrypto`, en `protocol/`.
- Lógica del protocolo: módulo Kotlin puro (pensado para convertirse en Kotlin Multiplatform cuando llegue iOS).
- iOS (fase 5): Swift y SwiftUI.
- Compilación: JDK 21 (lo pide Lazysodium; es el que trae Android Studio), compileSdk y targetSdk 36. Las versiones de las bibliotecas están en `gradle/libs.versions.toml`.
- Comando de verificación: `.\gradlew.bat :protocol:test :app:assembleDebug :app:lintDebug`.

## Entorno

- Desarrollo en Windows.
- Teléfono de prueba principal: Xiaomi Redmi Note 11 (MIUI / HyperOS). Tener en cuenta que MIUI cierra apps en segundo plano y pide permisos extra de Bluetooth y ubicación.
