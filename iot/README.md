# HomeGuard IoT con Arduino Uno R3 (Evaluación 4)

```
[Arduino Uno R3] --USB serie 115200--> [Notebook: homeguard_puente.py] --WiFi + TLS 8443--> [App HomeGuard: Control remoto]
 sensores IR/PIR, servo, buzzer,         servidor/puente en Python:            datos con hora, abrir/cerrar
 teclado, LCD, EEPROM                     reenvía datos y comandos, CSV        la cerradura, cambiar parámetros
```

El Uno no tiene WiFi, así que el notebook hace de servidor: lee por USB lo que manda el Uno y lo pasa a la app por
la red con TLS (mismo protocolo y certificado que el modo Central de la app). Los comandos de la app vuelven al Uno por el mismo cable.

## 1. Cargar el sketch en el Uno

1. Abre `arduino/homeguard_uno_e4/homeguard_uno_e4.ino` en el Arduino IDE.
2. Librerías (Gestor de librerías): **Keypad** (Mark Stanley) y **LiquidCrystal I2C** (Frank de Brabander). Servo, Wire y EEPROM vienen con el IDE.
3. Placa **Arduino Uno**, elige el puerto COM y súbelo. El cableado es el mismo de la versión local (comentario al inicio del sketch).
4. Prueba rápida: Monitor Serie a **115200** baudios. Cada 2 s aparece una línea `{"t":"st",...}`. Elige "Nueva línea" abajo, escribe `ARM` y Enter: se arma.
   **Cierra el Monitor Serie** antes del paso 2 (si no, el puerto queda ocupado).

## 2. Iniciar el puente en el notebook (Windows)

1. Instala Python 3 desde python.org (marca *Add Python to PATH*).
2. En una terminal dentro de la carpeta `iot/puente`:
   ```
   pip install -r requirements.txt
   python homeguard_puente.py --listar
   python homeguard_puente.py --puerto COM3 --codigo 123456
   ```
   Cambia COM3 por el puerto del Uno. La pantalla muestra **la IP del notebook** y el **código de vinculación**.
3. Si Windows pregunta por el firewall, marca **redes privadas y públicas** y pulsa *Permitir*. Si no lo preguntó y la app no conecta:
   Panel de control → Firewall → *Permitir una aplicación* → Python → marca Privada y Pública.
4. Sin placa (para probar la app): `python homeguard_puente.py --simular --codigo 123456`. Teclas: `i` IR, `p` PIR, `x` pánico, `a` puerta.

Al abrir el puerto el Uno se reinicia: el PIR vuelve a tardar 60 s en estabilizarse (la app lo muestra).

## 3. Conectar la app

1. Teléfono y notebook en la **misma red WiFi de 2,4 GHz**. Lo más seguro: activa el **hotspot del teléfono** y conecta el notebook a él.
2. App → inicia sesión → **Control remoto** → toca *HomeGuard Arduino Uno* si aparece, o escribe la IP del notebook → código `123456` → **Conectar**.

## Guion de la demo (5 min)

1. **Datos:** la tarjeta *Datos del Arduino Uno* muestra IR, PIR, alarmas, sirena y la **hora del último dato** (se actualiza cada 2 s). Pasa la mano frente al IR: cambia a "1 = obstáculo".
2. **Actuador:** *Abrir* / *Cerrar* en *Cerradura de la puerta*: el servo se mueve y la app muestra ABIERTA (0°) / CERRADA (90°).
3. **Configuración remota:** cambia *Margen de salida* de 8 a 20 s → *Aplicar*. Pulsa **Armar**: la LCD y la app cuentan 20 s. Otra: *Duración de la sirena* = 5 s y dispara la alarma: se calla a los 5 s.
   Desconecta y reconecta el USB: el valor sigue (EEPROM).
4. **Alarma:** armado, tapa el IR → la app pasa a ¡ALARMA! y llega la notificación. *Desarmar* desde la app.

## Parámetros configurables

| Parámetro | Clave | Rango | Por defecto | Efecto |
|---|---|---|---|---|
| Margen de salida | `margen` | 3–60 s | 8 s | Tiempo para salir después de armar antes de que vigilen los sensores |
| Duración de la sirena | `sirena` | 0–300 s (0 = hasta desarmar) | 30 s | Cuánto suena el buzzer en alarma; después sigue en ALARMA en silencio |
| Usar sensor IR | `ir` | 0/1 | 1 | Si es 0, el IR no dispara la alarma |
| Usar sensor PIR | `pir` | 0/1 | 1 | Si es 0, el PIR no dispara la alarma |
| Intervalo de envío | `envio` | 1–30 s | 2 s | Cada cuánto el Uno manda su estado |
| Clave del teclado | `clave` | 4 dígitos | 1234 | Clave para armar/desarmar en el teclado (nunca se envía de vuelta) |

Todos se guardan en la EEPROM del Uno y se validan tres veces (app, puente y Uno).

## Protocolo serie (Uno ↔ puente)

- Puente → Uno (texto): `ARM`, `DISARM`, `DOOR 1`, `DOOR 0`, `DOOR`, `GET`, `CFG margen=15`, `CFG clave=4321`, `CFG reset=1`.
- Uno → puente (JSON por línea): `{"t":"st",...}` estado, `{"t":"cfg",...}` parámetros, `{"t":"ev",...}` eventos, `{"t":"ok"}` / `{"t":"err"}`.

El puente guarda cada cambio de estado en `historial_homeguard.csv`.

## Seguridad

TLS 1.2/1.3 con certificado fijado (pinning) en la app, código de vinculación de 6 dígitos (3 errores = bloqueo 60 s) y
solo usuarios ADMIN pueden mandar comandos. El certificado y la clave de `puente/` son los de demostración que ya trae
la app; en un producto real cada central generaría los suyos. No hay claves WiFi ni API keys en el código.
