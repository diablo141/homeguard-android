# HomeGuard IoT — App Android (Kotlin)

Aplicación móvil de seguridad del hogar para la asignatura **Aplicaciones Móviles para IoT (TI3042), Unidad 2**.
**Evaluación 4 (Arduino Uno + puente Python):** ver [iot/README.md](iot/README.md).

Un mismo APK se instala en **dos o más teléfonos Android** que se comunican por **Wi-Fi con TLS**:

- **Central de la casa:** el teléfono hace de dispositivo IoT (como el Arduino Uno del proyecto). Tiene la alarma
  (Desarmado, Saliendo, Armado, Alarma), los sensores IR y PIR, la puerta con servo, el botón de pánico y la sirena.
- **Control remoto:** el teléfono del dueño. Encuentra la central en la red, se vincula con un código, ve el estado en
  tiempo real, recibe la notificación de alarma y puede armar, desarmar y abrir la puerta.

## Descargar el APK

Cada cambio en `main` se compila solo con GitHub Actions. El APK queda en **Releases → HomeGuard (última compilación)**
y también en la pestaña **Actions** como artefacto `HomeGuard-apk`.

## Cómo hacer la demo (2 teléfonos)

1. Instala el APK en los dos teléfonos y conéctalos a la **misma red Wi-Fi**. Si la red de la sede bloquea la
   comunicación entre equipos, activa el **punto de acceso** en el teléfono central y conecta el otro a esa red.
2. En cada teléfono, la primera vez se crea la cuenta **administrador** (usuario y contraseña).
3. Teléfono A → **Central de la casa**. Muestra un código de 6 dígitos y su IP.
4. Teléfono B → **Control remoto**. Toca la central encontrada (o escribe la IP), escribe el código y **Conectar**.
5. En B: **Armar**. En A cuenta el margen de salida de 8 s y queda Armado.
6. En A: **Obstáculo IR**, **Movimiento PIR** o activa "Usar sensores reales" y tapa el sensor de proximidad.
   La central suena y vibra; B recibe la notificación **¡Alarma!**.
7. En B: **Desarmar**. Revisa **Historial** en ambos teléfonos: todo quedó guardado en SQLite.
8. Para mostrar el control de acceso: crea un usuario **INVITADO** en *Usuarios*, entra con él en B y verás que solo
   puede monitorear (la central también rechaza sus comandos).

## Demo sin teléfonos: dos emuladores en Windows

Si no tienes teléfonos Android, la misma demo se hace en el PC con **dos emuladores de Android Studio**. Cada
emulador tiene su propia red privada y no se ven entre sí, así que el puerto de la central se pasa por el PC con
`adb forward`, y el otro emulador entra al PC con la dirección especial **10.0.2.2**.

Necesitas unos 8 GB de RAM libres (cada emulador usa unos 2 GB).

**1. Instalar Android Studio** desde developer.android.com/studio con las opciones por defecto.

**2. Crear los dos emuladores.** En Android Studio: *More Actions → Virtual Device Manager → + (Create device)*.
Elige **Pixel 6**, imagen del sistema **API 34 (x86_64)**, nombre `Central`. Repite y crea otro llamado `Control`.
Si el PC es lento, en *Show Advanced Settings* deja la RAM en 2048 MB.

**3. Encender los dos** con el botón ▶ de cada uno en el Device Manager. El primero que enciendes es
`emulator-5554` y el segundo `emulator-5556`. Para comprobarlo, en PowerShell:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" devices
```

**4. Instalar la app** en los dos: arrastra `HomeGuard.apk` (de Releases) encima de cada ventana del emulador.
También sirve abrir este proyecto en Android Studio y pulsar *Run* eligiendo cada emulador.

**5. Central.** En `emulator-5554` crea el usuario administrador y entra a **Central de la casa**. Anota el código de
6 dígitos. Luego, en PowerShell en el PC:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" -s emulator-5554 forward tcp:8443 tcp:8443
```

**6. Control.** En `emulator-5556` crea su usuario y entra a **Control remoto**. La IP ya aparece como `10.0.2.2`
(la app detecta que es un emulador). Escribe el código y pulsa **Conectar**.

**7. Probar los sensores** en el emulador de la central, además de los botones del simulador:
en la barra lateral del emulador, *⋯ (Extended controls) → Virtual sensors*.
- *Additional sensors → Proximity* en 0 = obstáculo en el sensor **IR**.
- *Device Pose*, mover el teléfono = movimiento en el **PIR**.
Activa antes en la app "Usar sensores reales del teléfono".

Si apagas o reinicias el emulador de la central, vuelve a ejecutar el `adb forward` del paso 5. Si la central quedó en
`emulator-5556`, usa ese nombre en el comando. Los dos emuladores tienen bases de datos separadas, igual que dos
teléfonos, así que cada uno tiene sus propios usuarios e historial.

## Criterios de la guía y dónde se cumplen

| Criterio (guía U2) | Cómo lo cumple la app |
| --- | --- |
| 2.1.1 Herramientas y estándar de diseño Android | Android Studio, **Kotlin**, **Jetpack Compose + Material 3**, Navigation Compose, Room. minSdk 26, targetSdk 35. |
| 2.1.2 App Android con conexión inalámbrica pertinente | **Wi-Fi local** con sockets **TLS** y descubrimiento **mDNS/NSD** (`_homeguard._tcp`). Ver justificación abajo. |
| 2.1.3 Estándar ISO de seguridad IoT (ISO/IEC 27400) | Ver tabla de seguridad abajo. |
| 2.1.4 Interconexión entre aplicaciones móviles | Central y Control en teléfonos distintos; varios controles a la vez; estado y eventos en tiempo real. |
| Login con usuario y contraseña | **SQLite (Room)**, hash **PBKDF2-SHA256** con sal, bloqueo por intentos, roles ADMIN/INVITADO. |
| Almacenamiento y consulta de datos de sensores | Tabla `events` en SQLite; pantalla **Historial** con filtros por tipo y periodo y resumen por tipo. |
| Pruebas | Pruebas unitarias de la alarma, contraseñas y protocolo (`app/src/test`), se ejecutan en cada compilación. |

### Por qué Wi-Fi y no Bluetooth

| | Wi-Fi local (elegido) | Bluetooth |
| --- | --- | --- |
| Distancia | Toda la casa (decenas de metros, toda la red) | ~10 m, se corta entre paredes |
| Varios controles a la vez | Sí, la central acepta varios | Complicado (conexiones punto a punto) |
| Consumo | Mayor, pero la central está enchufada | Menor |
| Estabilidad | Alta; reconexión simple por IP | Emparejamientos que fallan seguido |
| Seguridad | TLS 1.2/1.3 estándar | Depende del emparejamiento |

### Por qué SQLite para el login y los datos

Funciona **sin internet** (la alarma no puede depender de la nube), no tiene costo, viene en Android y con Room las
consultas se revisan al compilar. Firebase o una API MySQL agregarían dependencia de internet y un servidor externo.
Las credenciales nunca se guardan en texto plano.

## Seguridad (ISO/IEC 27400:2022, controles para IoT)

| Control | Implementación | Código |
| --- | --- | --- |
| Cifrado de credenciales | PBKDF2-HMAC-SHA256, 120 000 iteraciones, sal aleatoria de 16 bytes, comparación en tiempo constante | `security/PasswordHasher.kt` |
| Política de contraseñas | Mínimo 8 caracteres, letras y números | `PasswordHasher.weakness` |
| Protección contra fuerza bruta | 5 intentos fallidos bloquean la cuenta 60 s; 3 códigos erróneos bloquean la IP en la central 60 s | `AuthRepository.kt`, `CentralServer.kt` |
| Control de acceso por roles | ADMIN controla la alarma y los usuarios; INVITADO solo monitorea. Se revisa en la app y en la central | `AuthRepository.kt`, `CentralServer.kt` |
| Conexión segura | TLS 1.3/1.2 entre teléfonos con *certificate pinning* (el control solo acepta el certificado HomeGuard) | `security/TlsConfig.kt` |
| Vinculación de dispositivos | Código de 6 dígitos aleatorio (SecureRandom), cambiable desde la central | `CentralController.kt` |
| Sin tráfico en claro | `cleartextTrafficPermitted=false` | `res/xml/network_security_config.xml` |
| Sesión | Expira tras 5 min sin uso | `AuthRepository.touch` |
| Protección de datos en el teléfono | Sin respaldo en la nube (`allowBackup=false`), `FLAG_SECURE` bloquea capturas | `AndroidManifest.xml`, `MainActivity.kt` |
| Auditoría | Inicio de sesión de controles, cambios de usuarios y códigos quedan en el historial | tabla `events` |
| Validación de entradas | Mensajes de máximo 4 KB, JSON validado, comandos en lista blanca | `net/Protocol.kt` |
| Permisos mínimos | Solo red, multicast, vibración y notificaciones | `AndroidManifest.xml` |

**Limitación conocida:** el certificado TLS va dentro del APK (prototipo académico). En producción cada central
generaría su propio par de claves en Android Keystore.

## Pantallas y navegación

```
Login ──► Inicio (elige el papel)
            ├── Central de la casa ── Historial
            ├── Control remoto ────── Historial
            ├── Historial
            └── Usuarios (solo ADMIN)
```

## Protocolo entre teléfonos

Una línea JSON por mensaje dentro del socket TLS (puerto 8443). Detalle en `net/Protocol.kt`.

```
Control → Central  {"t":"hello","code":"483920","user":"pablo","role":"ADMIN"}
Central → Control  {"t":"welcome","central":"HomeGuard de pablo"}
Central → Control  {"t":"state","mode":"ARMADO","door":false,"ir":false,"pir":false,"exit":0,"cause":null,"ts":...}
Control → Central  {"t":"cmd","cmd":"ARM" | "DISARM" | "DOOR"}
Central → Control  {"t":"event","type":"ALARMA","detail":"¡Intruso! Sensor IR","ts":...}
```

## Estructura

```
app/src/main/java/cl/homeguard/app/
  central/   AlarmEngine (máquina de estados), CentralController, PhoneSensors
  control/   ControlController
  data/      Room: usuarios y eventos
  net/       Protocolo, servidor y cliente TLS, descubrimiento NSD
  security/  Hash de contraseñas, autenticación, TLS
  ui/        Pantallas en Compose
```

## Compilar en el PC

Abre la carpeta en **Android Studio** (Ladybug o más nuevo) y presiona *Run*. O por consola: `./gradlew assembleDebug`.
