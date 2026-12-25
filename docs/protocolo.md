# Protocolo mesh para recitales — borrador v0.1

Fecha: 2026-12-24

## Objetivo y alcance

El protocolo permite mandar mensajes de texto cortos entre teléfonos cercanos, sin internet ni señal, usando Bluetooth Low Energy (BLE) y reenvío de teléfono en teléfono (mesh). El caso de uso inicial son recitales, festivales y estadios: miles de personas juntas y la red celular saturada.

La versión 0.1 cubre:

- Mensajes públicos en un canal del evento ("¿alguien vio mi campera?").
- Mensajes privados cifrados entre dos personas.
- Funcionamiento cruzado entre Android e iOS con las mismas reglas.

Queda fuera, por decisión de diseño: audios, stickers, fotos y videos; la app es solo texto. Queda fuera de la v0.1: cuentas de usuario, servidores y conexión a internet. El protocolo se define independiente del lenguaje: cada app (Kotlin en Android, Swift en iOS) es una implementación de este documento.

## Transporte BLE

Cada teléfono cumple dos roles al mismo tiempo: anuncia su presencia y acepta conexiones (periférico), y a la vez busca y se conecta a otros (central). Así cualquier par de teléfonos puede conectarse, sin importar el sistema.

- **Servicio GATT propio:** un UUID de 128 bits fijo para la app. Todos los teléfonos anuncian ese UUID y solo buscan dispositivos que lo anuncien.
  - UUID del servicio: `0e872533-2c8c-4d6f-a36c-ee68d0b3a35b`
  - UUID de la característica de datos: `f968de51-3a4b-431f-994a-9020c1ddc5b4`
- **Una sola característica de datos:** se escribe con *write without response* para enviar y se recibe con *notify*. Es lo más simple y rápido.
- **Una sola conexión por vecino:** como cada teléfono es central y periférico a la vez, dos teléfonos podrían conectarse dos veces entre sí. Para evitarlo, cada teléfono genera un ID de conexión aleatorio de 8 bytes al iniciar la app y lo publica en la scan response de su anuncio BLE (ver el punto siguiente). Cuando dos teléfonos se ven, solo el que tiene el ID más bajo inicia la conexión como central; el otro espera. Los IDs se comparan como números de 8 bytes sin signo en big-endian. No se usa la dirección MAC, porque Android la cambia al azar. Este ID es distinto del ID del remitente: no está ligado a la clave y cambia cada vez que se abre la app.
- **Reparto entre anuncio y scan response:** cada uno de esos dos paquetes admite 31 bytes, así que los datos se reparten:
  - Anuncio: flags (3 bytes) + UUID del servicio de 128 bits (2 de encabezado + 16 = 18 bytes). Total: 21 bytes.
  - Scan response: el ID de conexión como *service data* del UUID del servicio (2 de encabezado + 16 de UUID + 8 de ID). Total: 26 bytes.
  - El escaneo tiene que ser activo, porque la scan response solo llega si se la pide. Si un resultado llega sin el ID de conexión, se ignora y se espera el siguiente.
- **Conexiones simultáneas:** objetivo de 4 a 6 vecinos conectados. Si hay más cerca, se rotan cada tanto para que la red no quede en "islas".
- **MTU:** se negocia el máximo posible (Android lo pide con `requestMtu(512)`; iOS lo negocia solo, suele quedar cerca de 185 bytes). El tamaño útil por escritura es MTU − 3 bytes, con un tope de 512 bytes: es el máximo que BLE permite para el valor de una característica, y Android 14 o superior negocia un MTU de 517 aunque se pida 512.
- **Fragmentación:** si un paquete no entra en una escritura, se parte en fragmentos numerados y el receptor los vuelve a armar. Los fragmentos incompletos se descartan a los 30 segundos.
- **iOS en segundo plano:** el anuncio pierde el UUID visible y el escaneo es más lento. Para la v0.1 asumimos la app abierta en primer plano, que es lo normal en un recital.

## Formato del paquete

Todo paquete tiene una cabecera fija de 30 bytes, seguida del contenido y de una firma opcional. Los números van en big-endian.

| Campo | Bytes | Descripción |
| --- | --- | --- |
| Versión | 1 | Versión del protocolo; arranca en 1 |
| Tipo | 1 | Tipo de mensaje (ver Tipos de mensaje) |
| TTL | 1 | Saltos restantes; empieza en 4 para públicos y en 7 para privados |
| Flags | 1 | Bit 0: tiene destinatario. Bit 1: tiene firma. Bit 2: es fragmento |
| Timestamp | 8 | Hora de creación en milisegundos desde 1970 |
| ID de mensaje | 8 | Número aleatorio; sirve para detectar duplicados |
| ID del remitente | 8 | Primeros 8 bytes del hash SHA-256 de su clave pública |
| Largo del contenido | 2 | Cantidad de bytes del contenido |
| Contenido | variable | Texto UTF-8 o datos cifrados, según el tipo |
| ID del destinatario | 8 | Solo si el flag de destinatario está activo |
| Firma | 64 | Firma Ed25519 de todo lo anterior salvo el TTL; solo si el flag de firma está activo |

El TTL queda fuera de la firma porque cada teléfono que reenvía lo baja en 1. Límite de contenido para la v0.1: 1.024 bytes.

Reglas de lectura y escritura:

- **Qué se firma:** los bytes del paquete tal como viajan, desde la versión hasta el campo anterior a la firma, sacando el byte del TTL (no se reemplaza por cero: se omite).
- **Qué se descarta:** una versión distinta de 1, un tipo que no está en la tabla, un flag desconocido, un contenido de más de 1.024 bytes o un largo que no coincide exactamente con los bytes recibidos.
- **Tamaño máximo de un paquete:** 30 + 1.024 + 8 + 64 = 1.126 bytes.

### Fragmentos

Un paquete que no entra en una escritura se manda como varios paquetes de tipo 0x06. La fragmentación es entre dos vecinos: el que recibe arma el paquete entero y, cuando haya mesh, lo vuelve a partir según el MTU de cada conexión.

- **Cabecera:** la normal de 30 bytes, con el flag de fragmento y sin los de destinatario ni firma. El TTL, el timestamp, el ID de mensaje y el ID del remitente se copian del paquete original.
- **Contenido:** número de fragmento (1 byte, desde 0), total de fragmentos (1 byte) y un pedazo de los bytes del paquete original.
- **Firma:** los fragmentos no se firman por separado. La firma va dentro del paquete original y se verifica al terminar de armarlo.
- **MTU mínimo:** 36, para que entre al menos 1 byte útil. Como el total entra en 1 byte, hay hasta 255 fragmentos; un paquete del tamaño máximo necesita un MTU de 40 o más.
- **Armado:** los fragmentos pueden llegar en cualquier orden. Los 30 segundos se cuentan desde el primero que llega. Se arman hasta 8 paquetes a la vez por vecino; si empieza otro, se descarta el más viejo.

## Enrutamiento

La v0.1 usa inundación controlada: cada teléfono reenvía lo que recibe a sus vecinos, con límites para no saturar la red. No hay tablas de rutas; es simple y funciona bien cuando hay mucha gente cerca.

Al recibir un paquete, cada teléfono hace esto:

1. Si el ID de mensaje ya está en su caché de vistos, lo descarta.
2. Guarda el ID en la caché (últimos 10.000 IDs o 10 minutos, lo que llegue primero).
3. Si tiene firma, la verifica; si es inválida, lo descarta.
4. Si el mensaje es para él o es público, lo muestra en la app.
5. Si el TTL es mayor que 0, lo baja en 1 y lo reenvía a todos sus vecinos menos al que se lo mandó.

Dos ajustes para recitales:

- **Demora aleatoria:** antes de reenviar, espera entre 10 y 100 ms al azar. Si en ese tiempo escucha a 3 vecinos reenviando el mismo mensaje, no lo reenvía. Esto reduce muchísimo el tráfico cuando hay multitud.
- **Guardar y reenviar:** los mensajes privados cuyo destinatario no está alcanzable se guardan hasta 10 minutos y se reenvían cuando aparece un vecino nuevo.

## Protección contra spam

La v0.1 combina tres medidas simples que no necesitan servidores ni cuentas. No eliminan el spam: lo hacen caro y lo limitan a una zona chica.

1. **Límite por vecino:** cada teléfono reenvía como máximo 10 mensajes públicos por minuto de cada vecino conectado; el resto se descarta. Funciona aunque el spammer invente identidades nuevas, porque su teléfono tiene pocas conexiones físicas.
2. **Menos alcance para lo público:** los mensajes públicos salen con TTL 4 y los privados con TTL 7. Un spammer solo afecta a la gente de su zona.
3. **Silenciar localmente:** cada persona puede silenciar una clave desde un mensaje. Es solo en su teléfono; no hay reportes globales.

Para más adelante, si esto no alcanza: prueba de trabajo, un cálculo de 1 o 2 segundos antes de enviar cada mensaje público.

Límite conocido: un atacante con varios teléfonos repartidos por el lugar puede seguir molestando. Ninguna app mesh sin servidores resuelve eso hoy.

## Identidad y cifrado

No hay cuentas: cada teléfono genera sus propias claves la primera vez que abre la app. La regla de oro es no inventar criptografía propia y usar solo bibliotecas probadas (libsodium en ambas plataformas, o CryptoKit en iOS).

- **Clave de firma (Ed25519):** identifica a la persona y firma cada mensaje, así nadie puede hacerse pasar por otro.
  - **Cómo se guarda en Android:** cifrada con AES-256-GCM, en el almacenamiento privado de la app. La clave de cifrado vive en Android Keystore y no se puede extraer. No se guarda la clave Ed25519 directamente en Keystore porque eso recién existe desde Android 13. Para firmar, la clave se descifra en la memoria de la app.
  - **Copias de seguridad:** la app no participa del backup de Google ni del traspaso a otro teléfono (`allowBackup="false"` y `dataExtractionRules` que excluye todo). La clave está además en la carpeta que Android nunca copia.
  - **Pérdida:** al desinstalar la app o borrar sus datos, la identidad se pierde. Si el archivo está dañado o falta la clave de Keystore, se crea una identidad nueva. Ante cualquier otro error de Keystore, la app no la reemplaza.
  - **"Firma válida" no es "verificado":** la app dice "firma válida" cuando la firma corresponde a la clave del remitente. "Verificado" se reserva para las personas confirmadas en persona por QR.
- **Clave de cifrado (X25519):** se usa para acordar una clave secreta con otra persona.
- **Apodo:** texto libre elegido por el usuario. No es único ni verificado; la identidad real es la clave.
- **Mensajes públicos:** van firmados pero sin cifrar, porque son para todos.
- **Mensajes privados:** se cifran de punta a punta con el patrón XX del Noise Protocol Framework, el mismo enfoque que usa bitchat. Los teléfonos intermedios los transportan sin poder leerlos.
- **Verificación en persona:** dos amigos pueden escanear un código QR del otro para confirmar que la clave es la correcta.

Limitación conocida: el ID del remitente viaja visible, así que alguien que escuche la red puede saber que la misma persona mandó varios mensajes, aunque no pueda leerlos. Como el perfil es permanente, esto también permite reconocer a la misma persona en distintos lugares y días. A cambio, los amigos guardados te encuentran siempre. Para quien quiera más privacidad, se puede ofrecer un modo invitado con una identidad temporal que se borra al cerrarlo.

## Tipos de mensaje

| Código | Tipo | Cifrado | Uso |
| --- | --- | --- | --- |
| 0x01 | Anuncio | No | "Estoy acá": perfil (apodo, estado, color, iniciales) y claves públicas; se manda al conectar y cada 60 s |
| 0x02 | Mensaje público | No | Canal abierto del evento |
| 0x03 | Inicio de sesión privada | Parcial | Pasos del handshake Noise XX entre dos personas |
| 0x04 | Mensaje privado | Sí | Chat uno a uno |
| 0x05 | Confirmación de entrega | Sí | Avisa que un mensaje privado llegó |
| 0x06 | Fragmento | Según el original | Pedazo de un paquete grande |
| 0x07 | Salida | No | "Me voy": los vecinos lo borran de su lista |

**Contenido del anuncio (0x01) en la fase 2:** solo los 32 bytes de la clave pública Ed25519. Va firmado con esa misma clave y sale con TTL 4, como los mensajes públicos. El que lo recibe comprueba que el ID del remitente sea el hash de esa clave. El perfil y la clave de cifrado se agregan en otra fase, y ahí cambia este formato.

**Contenido del mensaje público (0x02):** el texto en UTF-8. Tiene que venir firmado; si no tiene firma, o si todavía no llegó el anuncio con la clave de quien lo manda, se descarta.

## Perfil y personalización

La app intercambia solo texto: nada de audios, stickers, fotos ni videos. Cada persona tiene un perfil simple que viaja en el mensaje de anuncio, y puede personalizar cómo se ve la app en su propio teléfono.

**Perfil (lo ven los demás)**

| Campo | Límite | Notas |
| --- | --- | --- |
| Apodo | 24 caracteres | Obligatorio; no es único |
| Estado o bio | 80 caracteres | Opcional, por ejemplo "en el campo, cerca del escenario" |
| Color | 3 bytes (RGB) | Color con el que aparece su apodo en el chat |
| Iniciales o emoji | 1 emoji o 2 letras | Reemplaza a la foto de perfil |

El perfil viaja en el anuncio (0x01), así que tiene que ser chico: en total menos de 200 bytes. Se guarda solo en el teléfono, sin servidores, y queda firmado con la clave de la persona para que nadie pueda modificarlo en el camino.

El perfil es permanente y general, no de un evento: se crea una vez y sirve en cualquier lugar donde haya gente con la app, ya sea un recital, una facultad o un corte de luz. Las personas que guardás como contactos quedan en tu teléfono y la app te avisa cuando están cerca.

**Personalización (solo la ve cada uno)**

- **Fondo de pantalla:** una imagen de la galería o un color o degradado. Nunca se envía a nadie; es local, por eso no rompe la regla de solo texto.
- **Tema:** colores de las burbujas, tamaño de letra y modo claro u oscuro (oscuro por defecto).
- **Temas como archivos de datos:** un tema es un archivo de configuración sin código, así que no puede leer mensajes ni hacer daño. Más adelante se podrán compartir por QR.

## Plan del prototipo y pruebas

El prototipo arranca en Android (Kotlin) y el código lo escribe Claude Code a partir de este documento. Las pruebas con teléfonos reales las hace una persona, porque el Bluetooth no se puede probar en un emulador.

- [ ] **Fase 1, dos teléfonos:** se descubren, se conectan y se mandan texto sin cifrar.
  - Formato de la fase 1: el texto viaja como UTF-8 tal cual, en una sola escritura, sin cabecera ni fragmentación (eso llega en la fase 2).
  - El límite se cuenta en bytes, no en caracteres, y se calcula con el MTU negociado de verdad: MTU − 3 bytes, con el tope de 512. Si el texto no entra, la interfaz muestra un aviso y no lo manda.
  - Un solo vecino a la vez: al conectarse, el teléfono deja de anunciarse y de buscar; si la conexión se corta, vuelve a hacer las dos cosas. Los 4 a 6 vecinos llegan con la mesh (fase 3).
  - El Bluetooth se usa solo con la app en primer plano: al salir de la app se corta la conexión y al volver se busca de nuevo.
  - "Enviado" quiere decir que el teléfono entregó el mensaje a su Bluetooth, no que el otro lo recibió: *write without response* y *notify* no confirman la llegada.
- [ ] **Fase 2, formato y firma:** paquetes con la cabecera de este documento y firma Ed25519.
  - La app manda su anuncio al conectar y cada 60 segundos, y todo texto sale como mensaje público firmado.
  - Los mensajes todavía no se reenvían ni se deduplican (fase 3). Los tipos 0x03, 0x04, 0x05 y 0x07 se reconocen pero se ignoran.
  - No es compatible con la fase 1: los dos teléfonos tienen que tener la versión nueva.
- [ ] **Fase 3, mesh:** con 4 o 5 teléfonos en fila (A no ve a E), un mensaje de A llega a E saltando por el medio.
- [ ] **Fase 4, privados:** handshake Noise XX y mensajes cifrados de punta a punta.
- [ ] **Fase 5, iOS:** app en Swift que habla con la de Android usando el mismo protocolo.
- [ ] **Fase 6, prueba de campo:** un grupo de personas en un lugar con mucha gente.

Qué medir en cada fase: alcance por salto en metros, demora de entrega por salto, porcentaje de mensajes que llegan y consumo de batería por hora.

Antes de lanzar la fase 4 al público, conviene que alguien con experiencia en seguridad revise el cifrado.

## Qué hace cada uno en cada fase

| Fase | Claude Code construye | Claude Code verifica con tests | La persona prueba en teléfonos |
| --- | --- | --- | --- |
| 1 | Descubrimiento y conexión BLE, envío de texto | Armado y lectura de mensajes simples | Dos teléfonos se encuentran y se mandan texto; distancia máxima |
| 2 | Formato de paquete y firma Ed25519 | Codificar y decodificar paquetes; firmas válidas e inválidas | Mensajes firmados entre dos teléfonos |
| 3 | Reenvío mesh, deduplicación, TTL, límites de spam | Mesh simulada: entrega, duplicados, TTL, límite por vecino | Mensaje de A a E pasando por 3 teléfonos; demora por salto |
| 4 | Handshake Noise XX y mensajes privados | Cifrado y descifrado; un intermediario no puede leer | Chat privado a través de la mesh |
| 5 | App iOS en Swift | Los mismos tests de lógica, portados | Android e iOS se hablan |
| 6 | Ajustes según la prueba de campo | Tests de los cambios | Prueba con un grupo en un lugar con mucha gente |

## Preguntas abiertas

- ¿Cómo se elige el canal del evento? ¿Uno solo para todos los que están cerca, o varios con nombre?
- ¿7 saltos alcanza en un estadio o hace falta más? Se define con la prueba de la fase 3.
- ¿Los límites contra spam (10 por minuto por vecino, TTL 4) son los correctos? Se ajustan con la prueba de campo.
- ¿Se agrega un modo híbrido que use internet cuando hay señal?
- ¿Licencia de código abierto o código cerrado?
- Nombre de la app (nombre de trabajo: Blu).
- ¿Cómo publica iOS su ID de conexión? CoreBluetooth solo deja anunciar el nombre local y los UUID de servicio, no *service data*, así que el reparto actual no se puede usar tal cual en un iPhone. Hay que definirlo antes de la fase 5.
