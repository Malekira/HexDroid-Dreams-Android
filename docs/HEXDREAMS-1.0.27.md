# HexDreams IRC 1.0.27

## Corrección de avatares

- GECOS Base64: priorizar la URL del primer campo del formato web actual; conservar el cuarto campo como compatibilidad antigua. No usar el bloque codificado como nombre real.
- URL vigente de la cuenta propia: consumir el campo público avatar del mensaje de servicio Nick, únicamente en ChatZona y cuando la cuenta coincide con la autenticación confirmada por IRC. No autenticar usando el contenido decodificado del token.
- Metadatos avatar/avatar-url siguen teniendo prioridad y sus retiradas explícitas impiden recuperar fuentes anteriores.
- Negociar batch y standard-replies al usar draft/metadata-2; esperar sus confirmaciones antes de consultar. Admitir metadatos de usuario en el soju modificado de ChatZona y conservar el comportamiento de soju estándar.
- No adivinar hashes ni transformar la URL antigua nick.png en una URL actual mediante parámetros.
- Credenciales del servicio ocultas en registros raw; conservar únicamente cuenta, URL pública y caducidad en memoria de la conexión.
- En ChatZona no republicar automáticamente una elección local antigua al reconectar; conservarla como respaldo local para no adelantarse a la respuesta actual del servicio.
- Descartar datos de conexiones anteriores. Conservar la asociación de cuenta al cambiar el nick. Usuarios sin autenticar no reciben foto.
- Se conserva la descarga y decodificación en segundo plano, con límites, validación de imágenes, proporción y preferencias existentes.

## Pedidos anteriores conservados en esta base

- Tab: usuarios de la sala actual y después contactos de esa red.
- Autocompletado en comandos y estilo IRC multicolor.
- Notify persistente, avisos y exportación; metadatos y Acerca de en el menú.
- Moderación mediante el servicio Chan configurable por sala aun sin llevar +o.
- Interfaz compacta sin pestañas superiores y versión Lite sin transferencias.
- Cuenta opcional y modos de ChatZona; SSL por defecto.

## Fuentes verificadas

Código público verificado durante esta actualización:

- https://chat.chateagratis.net/
- https://chat.chateagratis.net/v2/static/plugins/chateagratis-ui.js
- https://chat.chateagratis.net/v2/static/plugins/avatars.js
- https://chat.chateagratis.net/v2/static/plugins/avatar-legacy.js
- https://chat.chateagratis.net/v2/static/config.json

La entrega de la URL por Nick depende del servidor y del mecanismo de login; no se usa un endpoint HTTP inventado ni se solicitan credenciales en el chat.
