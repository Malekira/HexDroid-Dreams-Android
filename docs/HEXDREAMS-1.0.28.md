# HexDreams IRC 1.0.28 — cuenta web y foto propia

Orden directa: «Genial, implementa eso». Adaptación Android del flujo de Windows:
https://github.com/Malekira/HexDroid-Dreams-Windows/blob/8dfb7ca4f85eee47f82070999e3ee3fe588d3827/src/services/photo-account.js

## Uso

Menú rápido → Metadatos → Foto de tu cuenta:

1. Estar conectado y autenticado en IRC.
2. Conectar cuenta web: abrir el login oficial y usar la misma cuenta.
3. Recuperar y publicar la URL de foto que devuelve el perfil.
4. Cambiar foto: elegir una imagen, ajustar zoom y encuadre y guardar.
5. Actualizar foto para volver a consultar el perfil; Desvincular elimina la sesión web local, sin borrar la foto pública ni cerrar IRC.

No requiere transferencias de archivos por IRC, permisos sobre toda la galería, ni bibliotecas nuevas.

## Flujo

- OAuth oficial con nonce aleatorio y callback HTTPS exacto; validar state, origen, ruta y parámetros.
- Activity privada en proceso separado sin motor IRC, sin interfaces JavaScript ni acceso a archivos/contenido, sin permisos web, sin descargas y sin excepciones SSL.
- Android 9+ usa un directorio WebView aislado para el login y limpia sus cookies/cache/almacenamiento al cerrar. Android 8 conserva el aislamiento de origen de WebView y no borra las cookies de otros WebViews.
- Token cifrado mediante SecretStore/Android Keystore, separado por red, host y cuenta, fuera del JSON de configuración y de sus exportaciones.
- GET /api/get-account con Bearer; comprobar cuenta contra la confirmada por IRC, nunca contra el nick visible.
- POST /api/upload-resource y POST /api/update-user?columns=avatar como Windows. El nombre enviado en fullFilePath es un parámetro del servicio, no una URL de recuperación.
- Usar la URL devuelta y volver a leer get-account tras guardar para respetar la versión/canonicalización del servidor. No adivinar hashes ni usar el alias nick.png como foto vigente.
- Publicar avatar mediante METADATA si está soportado. Actualizar el estado local, respetar retirada de avatar e invalidar caché y respuestas viejas.
- Refrescar una vez por conexión/cuenta al autenticar IRC si ya hay sesión web vinculada y las preferencias permiten carga automática.
- Cancelar/descartar operaciones ante cambio de cuenta, host o cliente; mantener la foto al cambiar solo el nick.
- HTTPS con certificados verificados, sin redirecciones de credenciales y DNS público. Desactivar el acceso web en perfiles con proxy.
- Imágenes originales hasta 5 MiB y 32 millones de píxeles; validar contenido antes de decodificar, aplicar orientación EXIF y acotar memoria. Recorte cuadrado explícito con vista previa y PNG de 512×512, sin deformación. Carga, recorte, cifrado y red fuera de Main.
- No alterar /login, recuperación de nick ni la autenticación IRC existentes. Mantener NOTICE de verificación y funcionalidades anteriores.

## Validación

Pruebas de callback/OAuth, aislamiento, recorte, EXIF, almacenamiento cifrado, cuenta incorrecta, caducidad, respuesta tardía, API y URL canónica, retirada, reconexión, preferencias, controles y publicación real contra un servidor IRC de pruebas.

Las pruebas no inician sesión con cuentas reales ni consultan el servicio remoto desde CI. El login real y la foto de la cuenta del usuario requieren una comprobación interactiva en su dispositivo. Si expira la sesión web, se solicita reconectar la cuenta; la conexión IRC continúa.
