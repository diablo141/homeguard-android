#!/usr/bin/env python3
"""
HomeGuard IoT - Puente (servidor) entre el Arduino Uno y la app Android.

    Arduino Uno --USB serie 115200--> este programa --WiFi + TLS 8443--> app HomeGuard (modo Control)

El Arduino Uno no tiene WiFi. Este programa corre en el notebook, lee por USB las líneas JSON
que manda el Uno (estado, configuración y eventos) y las reenvía a los teléfonos conectados.
Los comandos de la app (armar, desarmar, abrir/cerrar puerta y cambiar parámetros) se
traducen a comandos de texto para el Uno.

Hace el mismo papel que el "teléfono central" de la app: habla el mismo protocolo (una línea
JSON por mensaje dentro de TLS 1.2/1.3, con el certificado que la app tiene "pineado"), pide el
código de vinculación de 6 dígitos y solo acepta comandos de usuarios ADMIN.

Además guarda cada dato recibido en historial_homeguard.csv.

USO
    pip install -r requirements.txt
    python homeguard_puente.py --puerto COM3          (Windows; mira el puerto en el Arduino IDE)
    python homeguard_puente.py --puerto /dev/ttyACM0  (Linux)
    python homeguard_puente.py --simular              (sin Arduino: un Uno simulado, para probar la app)
    python homeguard_puente.py --listar               (muestra los puertos serie disponibles)

Opciones: --codigo 123456 fija el código de vinculación (si no, se genera uno al azar).
"""
import argparse
import csv
import json
import os
import queue
import secrets
import select
import socket
import ssl
import sys
import threading
import time
from datetime import datetime

AQUI = os.path.dirname(os.path.abspath(__file__))
PUERTO_TLS = 8443
TIPO_SERVICIO = "_homeguard._tcp.local."
BAUDIOS = 115200
LINEA_MAX = 4096

# Parámetros que la app puede cambiar: nombre -> (mínimo, máximo). Se validan aquí y otra vez en el Uno.
PARAMETROS = {
    "margen": (3, 60),
    "sirena": (0, 300),
    "ir": (0, 1),
    "pir": (0, 1),
    "envio": (1, 30),
}


def log(msg):
    print(f"[{datetime.now():%H:%M:%S}] {msg}", flush=True)


# --------------------------------------------------------------------------------------------
# Conexión con el Arduino (real por USB o simulado)
# --------------------------------------------------------------------------------------------
class ArduinoSerie:
    """Arduino real por el puerto serie. Se reconecta solo si se desconecta el cable."""

    def __init__(self, puerto, al_recibir):
        self.puerto = puerto
        self.al_recibir = al_recibir
        self.ser = None
        self.conectado = False
        self.lock = threading.Lock()

    def iniciar(self):
        threading.Thread(target=self._bucle, daemon=True).start()

    def _bucle(self):
        import serial  # pyserial

        while True:
            try:
                ser = serial.Serial()
                ser.port = self.puerto
                ser.baudrate = BAUDIOS
                ser.timeout = 1
                ser.open()
                self.ser = ser
                log(f"Arduino conectado en {self.puerto}. Esperando datos...")
                time.sleep(2)  # al abrir el puerto el Uno se reinicia
                self.enviar("GET")
                while True:
                    crudo = ser.readline()
                    if not crudo:
                        continue
                    linea = crudo.decode("utf-8", "replace").strip()
                    if not linea.startswith("{"):
                        continue
                    try:
                        msg = json.loads(linea)
                    except ValueError:
                        continue
                    if not self.conectado:
                        self.conectado = True
                    self.al_recibir(msg)
            except Exception as e:  # noqa: BLE001 - cualquier fallo del puerto: reintentar
                if self.conectado or self.ser is None:
                    log(f"Sin conexión con el Arduino en {self.puerto}: {e}. Reintento en 3 s")
                self.conectado = False
                self.al_recibir({"t": "_desconectado"})
                try:
                    if self.ser:
                        self.ser.close()
                except Exception:  # noqa: BLE001
                    pass
                self.ser = None
                time.sleep(3)

    def enviar(self, comando):
        with self.lock:
            if self.ser is None:
                return False
            try:
                self.ser.write((comando + "\n").encode("ascii"))
                return True
            except Exception:  # noqa: BLE001
                return False


class ArduinoSimulado:
    """Un Uno de mentira con la misma lógica y el mismo protocolo que homeguard_uno_e4.ino.
    Sirve para probar la app sin la placa. En la consola: i = sensor IR, p = PIR, x = pánico,
    a = botón puerta, q = salir."""

    def __init__(self, al_recibir):
        self.al_recibir = al_recibir
        self.conectado = True
        self.inicio = time.time()
        self.cfg = {"margen": 8, "sirena": 30, "ir": 1, "pir": 1, "envio": 2}
        self.clave = "1234"
        self.modo = "DESARMADO"
        self.puerta = True
        self.ir = False
        self.pir = False
        self.causa = ""
        self.det = 0
        self.t_armado = 0
        self.t_alarma = 0
        self.ultimo = 0
        self.lock = threading.Lock()

    def iniciar(self):
        threading.Thread(target=self._bucle, daemon=True).start()
        self._ev("INICIO", "Arduino simulado encendido")
        self._cfg()

    def _out(self, m):
        self.al_recibir(m)

    def _ev(self, tipo, det):
        self._out({"t": "ev", "type": tipo, "detail": det})

    def _cfg(self):
        self._out({"t": "cfg", **self.cfg})

    def _estado(self):
        ahora = time.time()
        modo = self.modo
        salida = 0
        if modo == "ARMADO" and ahora - self.t_armado < self.cfg["margen"]:
            modo = "SALIENDO"
            salida = int(self.cfg["margen"] - (ahora - self.t_armado)) + 1
        sirena = modo == "ALARMA" and (self.cfg["sirena"] == 0 or ahora - self.t_alarma < self.cfg["sirena"])
        self._out({"t": "st", "mode": modo, "door": int(self.puerta), "ir": int(self.ir), "pir": int(self.pir),
                   "exit": salida, "cause": self.causa if modo == "ALARMA" else "", "det": self.det,
                   "pirwarm": 0, "siren": int(sirena), "up": int(ahora - self.inicio)})

    def _bucle(self):
        while True:
            with self.lock:
                ahora = time.time()
                if self.modo == "ARMADO" and ahora - self.t_armado >= self.cfg["margen"]:
                    if self.cfg["ir"] and self.ir:
                        self._alarma("IR")
                    elif self.cfg["pir"] and self.pir:
                        self._alarma("PIR")
                if ahora - self.ultimo >= self.cfg["envio"]:
                    self._estado()
                    self.ultimo = ahora
            time.sleep(0.2)

    def _alarma(self, causa):
        if self.modo == "ALARMA":
            return
        self.modo, self.causa, self.t_alarma = "ALARMA", causa, time.time()
        self.det += 1
        self._ev("ALARMA", causa)
        self._estado()

    def sensor(self, cual):
        """Simula un pulso del sensor (1,5 s activo)."""
        with self.lock:
            setattr(self, cual, True)
            self._estado()

        def bajar():
            time.sleep(1.5)
            with self.lock:
                setattr(self, cual, False)
                self._estado()

        threading.Thread(target=bajar, daemon=True).start()

    def panico(self):
        with self.lock:
            self._alarma("PANICO")

    def enviar(self, comando):
        with self.lock:
            c = comando.strip()
            if c == "ARM":
                if self.modo != "DESARMADO":
                    return self._out({"t": "err", "reason": "Ya esta armada"}) or True
                self.modo, self.t_armado = "ARMADO", time.time()
                self._ev("ARMADO", "app")
            elif c == "DISARM":
                if self.modo == "DESARMADO":
                    return self._out({"t": "err", "reason": "Ya esta desarmada"}) or True
                self.modo = "DESARMADO"
                self._ev("DESARMADO", "app")
            elif c.startswith("DOOR"):
                self.puerta = (not self.puerta) if c == "DOOR" else c.endswith("1")
                self._ev("PUERTA_ABIERTA" if self.puerta else "PUERTA_CERRADA", "app")
            elif c == "GET":
                self._cfg()
            elif c.startswith("CFG ") and "=" in c:
                k, v = c[4:].split("=", 1)
                if k == "clave":
                    if len(v) != 4 or not v.isdigit():
                        return self._out({"t": "err", "reason": "clave: 4 digitos"}) or True
                    self.clave = v
                    self._ev("CONFIG", "Clave cambiada")
                elif k in PARAMETROS:
                    lo, hi = PARAMETROS[k]
                    if not v.lstrip("-").isdigit() or not lo <= int(v) <= hi:
                        return self._out({"t": "err", "reason": f"{k}: {lo} a {hi}"}) or True
                    self.cfg[k] = int(v)
                    self._ev("CONFIG", f"{k}={v}")
                else:
                    return self._out({"t": "err", "reason": "Parametro desconocido"}) or True
                self._out({"t": "ok", "cmd": "CFG"})
                self._cfg()
            else:
                self._out({"t": "err", "reason": "Comando desconocido"})
                return True
            self._estado()
            return True


# --------------------------------------------------------------------------------------------
# Servidor TLS para la app
# --------------------------------------------------------------------------------------------
class Sesion:
    """Una app conectada. Todo el tráfico TLS de la sesión (leer y escribir) se hace en un solo hilo,
    porque un socket TLS no se puede usar desde dos hilos a la vez: los demás hilos solo dejan los
    mensajes en la cola de salida."""

    def __init__(self, sock, ip):
        self.sock = sock
        self.ip = ip
        self.usuario = None
        self.rol = None
        self.salida = queue.Queue()
        self.abierta = True

    def enviar(self, obj):
        if self.abierta:
            self.salida.put((json.dumps(obj, ensure_ascii=False) + "\n").encode("utf-8"))

    def vaciar_salida(self):
        while True:
            try:
                datos = self.salida.get_nowait()
            except queue.Empty:
                return
            self.sock.setblocking(True)
            self.sock.settimeout(10)
            self.sock.sendall(datos)

    def cerrar(self):
        self.abierta = False
        try:
            self.vaciar_salida()
        except OSError:
            pass
        try:
            self.sock.close()
        except OSError:
            pass


class LectorLineas:
    """Lee líneas JSON del socket TLS y, mientras espera, envía lo que haya en la cola de la sesión."""

    def __init__(self, sock):
        self.sock = sock
        self.buf = b""

    def leer_mensaje(self, sesion, espera):
        limite = time.time() + espera
        while time.time() < limite:
            while b"\n" in self.buf:
                linea, self.buf = self.buf.split(b"\n", 1)
                m = self._parsear(linea)
                if m is not None:
                    return m
            if len(self.buf) > LINEA_MAX:
                self.buf = b""
            sesion.vaciar_salida()
            if not self.sock.pending():
                listos, _, _ = select.select([self.sock], [], [], 0.1)
                if not listos:
                    continue
            self.sock.setblocking(False)
            try:
                datos = self.sock.recv(4096)
            except (ssl.SSLWantReadError, BlockingIOError):
                continue
            finally:
                self.sock.setblocking(True)
            if not datos:
                return None
            self.buf += datos
            limite = time.time() + espera
        return None

    @staticmethod
    def _parsear(linea):
        linea = linea.strip()
        if not linea or len(linea) > LINEA_MAX:
            return None
        try:
            m = json.loads(linea.decode("utf-8", "replace"))
        except ValueError:
            return None
        return m if isinstance(m, dict) and "t" in m else None


class Puente:
    def __init__(self, codigo, nombre, archivo_csv):
        self.codigo = codigo
        self.nombre = nombre
        self.sesiones = []
        self.lock = threading.Lock()
        self.fallos = {}  # ip -> (intentos, bloqueado_hasta)
        self.estado = None  # último "st" del Uno
        self.ts_estado = 0
        self.config = None
        self.arduino = None
        self.ultimo_solicitante = None
        self.csv = archivo_csv
        self.cola_csv = queue.Queue()
        threading.Thread(target=self._escribir_csv, daemon=True).start()

    # ---- mensajes del Arduino ----
    def desde_arduino(self, m):
        t = m.get("t")
        ahora = int(time.time() * 1000)
        if t == "st":
            cambio = self.estado is None or any(self.estado.get(k) != m.get(k) for k in ("mode", "door", "ir", "pir", "cause"))
            self.estado, self.ts_estado = m, ahora
            self.difundir(self.estado_app())
            if cambio:
                log(f"Estado: {m.get('mode')}  puerta={'abierta' if m.get('door') else 'cerrada'}  "
                    f"IR={m.get('ir')} PIR={m.get('pir')} {m.get('cause') or ''}")
            self.cola_csv.put(m)
        elif t == "cfg":
            self.config = {k: m.get(k) for k in PARAMETROS}
            self.difundir(self.config_app())
            log(f"Configuración del Uno: {self.config}")
        elif t == "ev":
            log(f"Evento: {m.get('type')} {m.get('detail', '')}")
            self.difundir({"t": "event", "type": m.get("type", "?"), "detail": m.get("detail", ""), "ts": ahora})
        elif t == "err":
            log(f"El Uno rechazó el comando: {m.get('reason')}")
            s = self.ultimo_solicitante
            if s:
                s.enviar({"t": "error", "reason": f"Arduino: {m.get('reason')}"})
        elif t == "_desconectado":
            if self.estado is not None:
                self.estado = None
                self.difundir(self.estado_app())

    def estado_app(self):
        """Mensaje "state" con el formato de la app (Protocol.kt) más los datos extra del Uno."""
        e = self.estado
        if e is None:
            return {"t": "state", "uno": False, "mode": "DESARMADO", "door": False, "ir": False, "pir": False,
                    "exit": 0, "cause": None, "ts": self.ts_estado}
        return {
            "t": "state", "uno": True,
            "mode": e.get("mode", "DESARMADO"),
            "door": bool(e.get("door")),
            "ir": bool(e.get("ir")),
            "pir": bool(e.get("pir")),
            "exit": int(e.get("exit", 0)),
            "cause": e.get("cause") or None,
            "det": int(e.get("det", 0)),
            "pirwarm": int(e.get("pirwarm", 0)),
            "siren": bool(e.get("siren")),
            "up": int(e.get("up", 0)),
            "ts": self.ts_estado,
        }

    def config_app(self):
        return {"t": "config", **(self.config or {})}

    def _escribir_csv(self):
        nuevo = not os.path.exists(self.csv)
        with open(self.csv, "a", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            if nuevo:
                w.writerow(["fecha_hora", "modo", "puerta_abierta", "ir", "pir", "causa", "detecciones", "encendido_s"])
            ultimo = None
            while True:
                m = self.cola_csv.get()
                fila = [m.get("mode"), m.get("door"), m.get("ir"), m.get("pir"), m.get("cause"), m.get("det")]
                if fila == ultimo:  # solo los cambios, para no llenar el archivo
                    continue
                ultimo = fila
                w.writerow([datetime.now().isoformat(timespec="seconds"), *fila, m.get("up")])
                f.flush()

    # ---- red ----
    def difundir(self, obj):
        with self.lock:
            sesiones = [s for s in self.sesiones if s.usuario]
        for s in sesiones:
            s.enviar(obj)

    def atender(self, sock, ip):
        sesion = Sesion(sock, ip)
        lector = LectorLineas(sock)
        try:
            intentos, hasta = self.fallos.get(ip, (0, 0))
            hola = lector.leer_mensaje(sesion, espera=15)
            if intentos >= 3 and hasta > time.time():
                sesion.enviar({"t": "denied", "reason": "Demasiados intentos. Espera 60 s"})
                return
            if not hola or hola.get("t") != "hello" or not secrets.compare_digest(str(hola.get("code", "")), self.codigo):
                self.fallos[ip] = (intentos + 1, time.time() + 60)
                sesion.enviar({"t": "denied", "reason": "Código de vinculación incorrecto"})
                log(f"{ip}: código incorrecto")
                return
            self.fallos.pop(ip, None)
            sesion.usuario = str(hola.get("user") or "desconocido")[:20]
            sesion.rol = "ADMIN" if hola.get("role") == "ADMIN" else "INVITADO"
            sesion.enviar({"t": "welcome", "central": self.nombre, "uno": True})
            sesion.enviar(self.estado_app())
            if self.config:
                sesion.enviar(self.config_app())
            with self.lock:
                self.sesiones.append(sesion)
            log(f"App conectada: {sesion.usuario} ({sesion.rol}) desde {ip}")
            while True:
                m = lector.leer_mensaje(sesion, espera=30)  # la app manda ping cada 10 s
                if m is None:
                    break
                if m.get("t") == "ping":
                    sesion.enviar({"t": "pong"})
                elif m.get("t") in ("cmd", "config"):
                    self._comando(sesion, m)
        except (OSError, ssl.SSLError) as e:
            log(f"{ip}: conexión terminada ({e.__class__.__name__})")
        finally:
            with self.lock:
                if sesion in self.sesiones:
                    self.sesiones.remove(sesion)
                    log(f"App desconectada: {sesion.usuario}")
            sesion.cerrar()

    def _comando(self, sesion, m):
        if sesion.rol != "ADMIN":
            sesion.enviar({"t": "error", "reason": "Tu usuario es INVITADO: solo puede monitorear"})
            return
        if not self.arduino or not self.arduino.conectado:
            sesion.enviar({"t": "error", "reason": "El Arduino no está conectado al puente"})
            return
        if m["t"] == "cmd":
            cmd = m.get("cmd")
            texto = {"ARM": "ARM", "DISARM": "DISARM", "DOOR": "DOOR", "DOOR_OPEN": "DOOR 1", "DOOR_CLOSE": "DOOR 0"}.get(cmd)
            if not texto:
                sesion.enviar({"t": "error", "reason": f"Comando desconocido: {cmd}"})
                return
        else:  # {"t":"config","key":"margen","value":15}
            k, v = str(m.get("key", "")), str(m.get("value", "")).strip()
            if k == "clave":
                if len(v) != 4 or not v.isdigit():
                    sesion.enviar({"t": "error", "reason": "La clave debe tener 4 dígitos"})
                    return
            elif k in PARAMETROS:
                lo, hi = PARAMETROS[k]
                if not v.isdigit() or not lo <= int(v) <= hi:
                    sesion.enviar({"t": "error", "reason": f"{k} debe estar entre {lo} y {hi}"})
                    return
            elif k != "reset":
                sesion.enviar({"t": "error", "reason": f"Parámetro desconocido: {k}"})
                return
            texto = f"CFG {k}={'1' if k == 'reset' else v}"
        self.ultimo_solicitante = sesion
        log(f"{sesion.usuario} -> Arduino: {texto if not texto.startswith('CFG clave') else 'CFG clave=****'}")
        if not self.arduino.enviar(texto):
            sesion.enviar({"t": "error", "reason": "No se pudo enviar al Arduino"})


def ips_locales():
    ips = set()
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ips.add(info[4][0])
    except OSError:
        pass
    try:  # la IP de la interfaz con salida a la red
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("10.255.255.255", 1))
        ips.add(s.getsockname()[0])
        s.close()
    except OSError:
        pass
    return sorted(ip for ip in ips if not ip.startswith("127."))


def anunciar_mdns(nombre, ips):
    """Anuncia el servicio para que la app lo encuentre sola. Es opcional (pip install zeroconf)."""
    try:
        from zeroconf import ServiceInfo, Zeroconf
    except ImportError:
        log("zeroconf no instalado: en la app escribe la IP a mano")
        return None
    try:
        zc = Zeroconf()
        info = ServiceInfo(TIPO_SERVICIO, f"{nombre}.{TIPO_SERVICIO}", port=PUERTO_TLS,
                           addresses=[socket.inet_aton(ip) for ip in ips], server="homeguard-puente.local.")
        zc.register_service(info)
        log("Anunciado en la red (mDNS): la app lo verá en 'Centrales en esta red'")
        return zc
    except Exception as e:  # noqa: BLE001
        log(f"No se pudo anunciar por mDNS ({e}); escribe la IP a mano en la app")
        return None


def main():
    ap = argparse.ArgumentParser(description="Puente HomeGuard: Arduino Uno (USB) <-> app Android (WiFi + TLS)")
    ap.add_argument("--puerto", help="puerto serie del Arduino, p. ej. COM3 o /dev/ttyACM0")
    ap.add_argument("--simular", action="store_true", help="usar un Arduino simulado (sin placa)")
    ap.add_argument("--listar", action="store_true", help="mostrar los puertos serie y salir")
    ap.add_argument("--codigo", help="código de vinculación fijo de 6 dígitos")
    ap.add_argument("--nombre", default="HomeGuard Arduino Uno", help="nombre que verá la app")
    ap.add_argument("--csv", default=os.path.join(AQUI, "historial_homeguard.csv"))
    a = ap.parse_args()

    if a.listar:
        from serial.tools import list_ports
        for p in list_ports.comports():
            print(f"{p.device}\t{p.description}")
        return
    if not a.simular and not a.puerto:
        ap.error("indica --puerto COMx o usa --simular")
    codigo = a.codigo or f"{secrets.randbelow(1_000_000):06d}"
    if len(codigo) != 6 or not codigo.isdigit():
        ap.error("--codigo debe tener 6 dígitos")

    puente = Puente(codigo, a.nombre, a.csv)
    if a.simular:
        puente.arduino = ArduinoSimulado(puente.desde_arduino)
    else:
        puente.arduino = ArduinoSerie(a.puerto, puente.desde_arduino)

    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(os.path.join(AQUI, "homeguard_cert.pem"), os.path.join(AQUI, "homeguard_key.pem"))

    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", PUERTO_TLS))
    srv.listen(10)

    ips = ips_locales()
    print("=" * 60)
    print(f"  Puente HomeGuard listo ({'Arduino SIMULADO' if a.simular else 'Arduino en ' + a.puerto})")
    print(f"  IP para la app:      {', '.join(ips) or '(sin red)'}  puerto {PUERTO_TLS}")
    print(f"  Código de vinculación: {codigo}")
    print(f"  Historial: {a.csv}")
    if a.simular:
        print("  Teclas: i = sensor IR, p = PIR, x = pánico, a = botón puerta, q = salir")
    print("=" * 60, flush=True)

    zc = anunciar_mdns(a.nombre, ips)
    puente.arduino.iniciar()

    def aceptar():
        while True:
            try:
                cli, (ip, _) = srv.accept()
            except OSError:
                break

            def manejar(c=cli, ip=ip):
                try:
                    tls = ctx.wrap_socket(c, server_side=True)
                except (ssl.SSLError, OSError) as e:
                    log(f"{ip}: falló el TLS ({e})")
                    c.close()
                    return
                puente.atender(tls, ip)

            threading.Thread(target=manejar, daemon=True).start()

    threading.Thread(target=aceptar, daemon=True).start()

    try:
        if a.simular and sys.stdin.isatty():
            for linea in sys.stdin:
                c = linea.strip().lower()
                if c == "q":
                    break
                if c == "i":
                    puente.arduino.sensor("ir")
                elif c == "p":
                    puente.arduino.sensor("pir")
                elif c == "x":
                    puente.arduino.panico()
                elif c == "a":
                    puente.arduino.enviar("DOOR")
        else:
            while True:
                time.sleep(3600)
    except KeyboardInterrupt:
        pass
    finally:
        log("Cerrando el puente")
        if zc:
            zc.close()
        srv.close()


if __name__ == "__main__":
    main()
