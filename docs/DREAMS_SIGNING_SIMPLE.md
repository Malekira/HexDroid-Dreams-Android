# Firma permanente de DreamsIRC Android

Las APK descargables deben usar siempre el mismo certificado. El flujo de
compilación se detiene si falta la firma; no publica una APK con una clave
temporal de desarrollo.

## Único paso de configuración en GitHub

Abrí [Secrets de Actions del proyecto](https://github.com/Malekira/HexDroid-Dreams-Android/settings/secrets/actions/new)
con tu sesión de propietario y creá un **Repository secret**:

- **Name:** `DREAMS_SIGNING_PASSWORD`
- **Secret:** una contraseña nueva y aleatoria de 20 a 128 caracteres ASCII,
  generada y guardada en tu gestor de contraseñas, sin saltos de línea.

No pegues la contraseña en el chat ni la guardes como una variable pública.
Guardala por separado: será necesaria para recuperar la firma.

Cuando esté guardada, avisá «Listo». Se puede reintentar la ejecución pendiente
desde Actions; no hace falta instalar herramientas ni crear un token personal.

## Qué comprueba la compilación

1. Crea el almacén PKCS12 solo la primera vez y lo guarda cifrado en un borrador
   privado de Releases: **Firma privada de Dreams — NO PUBLICAR**.
2. Registra la huella pública en el tag `dreams-signing-identity`.
3. Descarga de nuevo la copia guardada y comprueba que es la misma clave.
4. Usa esa identidad tanto para las pruebas Android como para la APK optimizada.
5. Verifica la firma, el paquete y la versión antes de habilitar la descarga.
   El ZIP descargable incluye `SIGNATURE.txt` con el certificado público.

Si falta una copia ya registrada, cambia la huella, la contraseña es incorrecta
o el borrador se publica, el proceso se detiene. No reemplaza la firma.

Descargá una copia privada de `dreams-release.p12` desde el enlace que aparece
en el resumen de Actions. Guardá el archivo y la contraseña en lugares
recuperables por separado. No publiques el borrador ni borres el tag de identidad.
La clave no se guarda en Git ni en artifacts o cachés públicos.

## Pasar desde las APK con firma temporal

El identificador sigue siendo `com.malekira.hexdroid.personal.debug`. Si Android
rechaza actualizar la instalación anterior por su firma distinta, hace falta una
única reinstalación para pasar a la clave permanente.

**No desinstales antes de tener la nueva APK y tus copias verificadas.**

1. Desde Redes → ⋮ → Preferencias de la aplicación → Copia de seguridad y restauración, exportá una copia incluyendo el historial. Conservá también tus
   scripts y los demás archivos que necesites trasladar. Guardá las copias fuera
   del almacenamiento privado de la app y conservá sus contraseñas.
2. Solo cuando la APK permanente esté disponible, desinstalá la versión temporal
   si Android impide actualizarla e instalá la nueva.
3. Restaurá tus copias y comprobá tus redes, contactos, ignorados, scripts e
   historial. Podés necesitar volver a vincular la cuenta web del avatar.
4. Las siguientes APK de esta línea usarán la misma firma y se instalarán como
   actualizaciones normales, conservando los datos.

## Validación de la firma

`tools/test_dreams_signing_vault.py` prueba creación, recuperación, reutilización,
rechazo de sustituciones y protección del borrador con claves desechables.
Con `--apk`, `--apksigner` y `--adb` comprueba en un emulador que dos APK con
la misma clave se actualizan conservando datos y que Android rechaza otra clave.
Nunca desinstala aplicaciones en un dispositivo físico: verifica que sea un emulador.

La rama de preparación es `fix/dreamsirc-1.0.31-stable-signing`. La publicación
de la APK depende de que estas pruebas y la configuración de firma aprueben.
