/*
 * HOMEGUARD IoT - ALARMA DEL HOGAR CON ARDUINO UNO R3
 * Versión para la Evaluación 4 (TI3042): conectada a la app por medio del
 * puente Python (puente/homeguard_puente.py) que corre en el notebook.
 *
 * ARQUITECTURA
 *   Arduino Uno  --USB (serie 115200)-->  notebook con homeguard_puente.py
 *   notebook     --WiFi + TLS (puerto 8443)-->  app HomeGuard (modo Control)
 *
 * QUÉ HACE EL ARDUINO
 *   - Clave + # en el teclado: arma o desarma la alarma (clave por defecto 1234).
 *   - BOTÓN PUERTA o tecla A: abre o cierra la puerta (servo SG90 = cerradura).
 *   - BOTÓN PÁNICO: dispara la alarma al instante.
 *   - Armado y pasado el margen de salida, el sensor IR (D6) o el PIR (D7)
 *     disparan la alarma. La sirena suena el tiempo configurado.
 *   - Cada "envio" segundos (y cada vez que algo cambia) manda el estado por
 *     el puerto serie en una línea JSON. El puente lo reenvía a la app.
 *   - Recibe comandos de la app (armar, desarmar, puerta) y PARÁMETROS DE
 *     CONFIGURACIÓN, los aplica al momento y los guarda en la EEPROM, así se
 *     conservan aunque se reinicie o se desconecte la placa.
 *
 * PROTOCOLO SERIE (una línea por mensaje, 115200 baudios)
 *   Puente -> Arduino (texto):
 *     ARM | DISARM | DOOR | DOOR 1 | DOOR 0 | GET
 *     CFG margen=15     margen de salida en segundos (3..60)
 *     CFG sirena=10     segundos que suena la sirena (0 = hasta desarmar, máx. 300)
 *     CFG ir=0          1 = usar sensor IR, 0 = ignorarlo
 *     CFG pir=1         1 = usar PIR, 0 = ignorarlo
 *     CFG envio=2       intervalo de envío del estado en segundos (1..30)
 *     CFG clave=4321    nueva clave de 4 dígitos para el teclado
 *     CFG reset=1       vuelve a los valores de fábrica
 *   Arduino -> Puente (JSON):
 *     {"t":"st","mode":"ARMADO","door":0,"ir":0,"pir":0,"exit":0,"cause":"",
 *      "det":3,"pirwarm":0,"siren":0,"up":125}
 *     {"t":"cfg","margen":8,"sirena":30,"ir":1,"pir":1,"envio":2}
 *     {"t":"ev","type":"ALARMA","detail":"IR"}
 *     {"t":"ok","cmd":"CFG"}  o  {"t":"err","reason":"..."}
 *
 * CABLEADO (igual que la versión local que ya funcionó en la placa)
 *   LED rojo D2, LED verde D3, LED azul D4 (cada uno con 220 ohm a GND)
 *   SERVO SG90: naranja -> D5, rojo -> 5V, marrón -> GND
 *   SENSOR IR (FC-51 / MH): OUT -> D6 (activo en LOW), VCC 5V, GND
 *   PIR HC-SR501: OUT -> D7 (activo en HIGH), VCC 5V, GND. Jumper en L.
 *   Buzzer D8
 *   Teclado 4x4: filas D9-D12, columnas D13, A1, A2, A3
 *   LCD I2C (0x27): SDA -> A4, SCL -> A5
 *   Botones PÁNICO y PUERTA en A0 (escalera de resistencias):
 *     5V --[10k]--+-- A0 ;  PÁNICO directo a GND ;  PUERTA con 10k a GND
 *   D0/D1: los usa el cable USB para hablar con el notebook (no conectar nada).
 */
#include <Wire.h>
#include <EEPROM.h>
#include <Keypad.h>
#include <LiquidCrystal_I2C.h>
#include <Servo.h>

LiquidCrystal_I2C lcd(0x27, 16, 2);   // en Tinkercad la dirección es 0x20
Servo servoPuerta;

// ---------------- Teclado ----------------
const byte FILAS = 4;
const byte COLUMNAS = 4;
char teclas[FILAS][COLUMNAS] = {
  {'1','2','3','A'},
  {'4','5','6','B'},
  {'7','8','9','C'},
  {'*','0','#','D'}
};
byte pinesFilas[FILAS]       = {9, 10, 11, 12};
byte pinesColumnas[COLUMNAS] = {13, A1, A2, A3};
Keypad teclado = Keypad(makeKeymap(teclas), pinesFilas, pinesColumnas, FILAS, COLUMNAS);

// ---------------- Pines ----------------
const int LED_ROJO      = 2;
const int LED_VERDE     = 3;
const int LED_AZUL      = 4;
const int PIN_SERVO     = 5;
const int PIN_SENSOR_IR = 6;
const int PIN_PIR       = 7;
const int BUZZER        = 8;
const int PIN_BOTONES   = A0;

const int ANGULO_ABIERTO = 0;    // si la puerta queda al revés, intercambia
const int ANGULO_CERRADO = 90;

// ---------------- Tiempos fijos ----------------
const unsigned long ANTIRREBOTE_MS       = 50;
const unsigned long PAUSA_SERVO_MS       = 1500;  // ignora sensores tras mover el servo
const unsigned long IR_CONFIRMA_MS       = 100;
const unsigned long PIR_CALENTAMIENTO_MS = 60000; // el HC-SR501 necesita 60 s al encender
const unsigned long PIR_CONFIRMA_MS      = 500;
const unsigned long PIR_BAJO_ESTABLE_MS  = 2000;

// ---------------- Parámetros configurables (EEPROM) ----------------
// Se cambian desde la app. Rango y valor por defecto:
//   margenSeg  3..60   (8)   tiempo para salir después de armar
//   sirenaSeg  0..300  (30)  0 = la sirena suena hasta desarmar
//   usarIr     0/1     (1)
//   usarPir    0/1     (1)
//   envioSeg   1..30   (2)   cada cuánto se envía el estado
//   clave      4 dígitos ("1234")
const byte EEPROM_MARCA = 0xA7;   // indica que la EEPROM ya tiene parámetros válidos
struct Config {
  byte marca;
  byte margenSeg;
  int  sirenaSeg;
  byte usarIr;
  byte usarPir;
  byte envioSeg;
  char clave[5];
};
Config cfg;

// ---------------- Estado ----------------
enum EstadoSistema { DESARMADO, ARMADO, ALARMA };
EstadoSistema estadoActual = DESARMADO;
enum Boton { NINGUNO, BOTON_PANICO, BOTON_PUERTA };

char claveIngresada[5] = "";
byte largoClave = 0;
unsigned long tiempoArmado = 0;
unsigned long tiempoAlarma = 0;
bool sirenaApagadaAvisada = false;
char causaAlarma[8] = "";
bool puertaAbierta = true;
bool pantallaPendiente = true;
bool estadoPendiente = true;       // enviar el estado ya (algo cambió)
unsigned long tUltimoServo = 0;
unsigned long tUltimoEnvio = 0;
unsigned int detecciones = 0;      // alarmas disparadas desde que se encendió

unsigned long tIrDetecta = 0;
bool irCrudo = false;
unsigned long tPirAlto = 0;
bool pirCrudo = false;
bool pirVigilando = false;
unsigned long tPirBajo = 0;
int ultimoSegundoPantalla = -1;

Boton botonAnterior = NINGUNO;
Boton botonEstable = NINGUNO;
unsigned long tCambioBotones = 0;

char lineaSerie[40];
byte largoLinea = 0;

// ---------------- Prototipos ----------------
void cargarConfig();
void guardarConfig();
void configFabrica();
void leerSerie();
void procesarComando(char* linea);
bool aplicarParametro(const char* nombre, const char* valor);
void enviarEstado();
void enviarConfig();
void enviarEvento(const char* tipo, const char* detalle);
void leerTeclado();
Boton leerBotones();
void armar(const char* quien);
void desarmar(const char* quien);
void moverPuerta(bool abrir, const char* quien);
void dispararAlarma(const char* causa);
void pitido(int frecuencia, int duracion);
void luces(int rojo, int verde, int azul);
bool sensorIrDetecta();
bool pirDetecta();
bool pirCalentando();
bool enMargenSalida();
bool sirenaSonando();
int segundosMargen();
void actualizarPantalla();

void setup() {
  pinMode(LED_ROJO, OUTPUT);
  pinMode(LED_VERDE, OUTPUT);
  pinMode(LED_AZUL, OUTPUT);
  pinMode(BUZZER, OUTPUT);
  pinMode(PIN_SENSOR_IR, INPUT);
  pinMode(PIN_PIR, INPUT);
  pinMode(PIN_BOTONES, INPUT);

  servoPuerta.attach(PIN_SERVO);
  servoPuerta.write(ANGULO_ABIERTO);

  Serial.begin(115200);
  cargarConfig();

  lcd.init();
  lcd.backlight();
  lcd.setCursor(0, 0);
  lcd.print(F("HOMEGUARD IoT"));
  lcd.setCursor(0, 1);
  lcd.print(F("INICIANDO..."));
  delay(1000);

  enviarEvento("INICIO", "Arduino encendido");
  enviarConfig();
}

void loop() {
  leerSerie();
  leerTeclado();

  Boton b = leerBotones();
  if (b == BOTON_PANICO) dispararAlarma("PANICO");
  else if (b == BOTON_PUERTA) moverPuerta(!puertaAbierta, "boton");

  bool ir = sensorIrDetecta();
  bool pir = pirDetecta();

  if (estadoActual == DESARMADO) {
    luces(LOW, LOW, HIGH);
    noTone(BUZZER);

  } else if (estadoActual == ARMADO) {
    luces(LOW, HIGH, LOW);
    if (!enMargenSalida()) {
      // El PIR puede seguir en HIGH un rato por el movimiento al salir:
      // solo vigila cuando lo ve en LOW 2 s seguidos.
      if (cfg.usarPir && !pirVigilando) {
        if (!pirCrudo && !pirCalentando()) {
          if (tPirBajo == 0) tPirBajo = millis();
          if (millis() - tPirBajo >= PIR_BAJO_ESTABLE_MS) {
            pirVigilando = true;
            pantallaPendiente = true;
            estadoPendiente = true;
          }
        } else {
          tPirBajo = 0;
        }
      }
      if (cfg.usarIr && ir) dispararAlarma("IR");
      else if (cfg.usarPir && pirVigilando && pir) dispararAlarma("PIR");
    }

  } else if (estadoActual == ALARMA) {
    if (sirenaSonando()) {
      luces(HIGH, LOW, LOW);
      tone(BUZZER, 1000);
    } else {
      // Se acabó el tiempo de sirena: queda en ALARMA en silencio, LED rojo parpadeando
      noTone(BUZZER);
      luces((millis() / 500) % 2, LOW, LOW);
      if (!sirenaApagadaAvisada) {      // avisa una sola vez a la LCD y a la app
        sirenaApagadaAvisada = true;
        pantallaPendiente = true;
        estadoPendiente = true;
        enviarEvento("SIRENA", "Silenciada por tiempo");
      }
    }
  }

  // Refresca la LCD una vez por segundo mientras haya cuenta regresiva
  int seg = -1;
  if (estadoActual == ARMADO && enMargenSalida()) seg = segundosMargen();
  else if (cfg.usarPir && pirCalentando()) seg = (PIR_CALENTAMIENTO_MS - millis()) / 1000 + 1;
  if (seg != ultimoSegundoPantalla) {
    ultimoSegundoPantalla = seg;
    pantallaPendiente = true;
    estadoPendiente = true;     // la app también ve la cuenta regresiva
  }

  if (pantallaPendiente) {
    actualizarPantalla();
    pantallaPendiente = false;
  }

  // Envío periódico del estado (o inmediato si algo cambió)
  if (estadoPendiente || millis() - tUltimoEnvio >= (unsigned long)cfg.envioSeg * 1000UL) {
    enviarEstado();
    estadoPendiente = false;
    tUltimoEnvio = millis();
  }
  delay(10);
}

// =============== EEPROM ===============
void configFabrica() {
  cfg.marca = EEPROM_MARCA;
  cfg.margenSeg = 8;
  cfg.sirenaSeg = 30;
  cfg.usarIr = 1;
  cfg.usarPir = 1;
  cfg.envioSeg = 2;
  strcpy(cfg.clave, "1234");
}

void cargarConfig() {
  EEPROM.get(0, cfg);
  // Si la EEPROM está vacía o con datos fuera de rango, usa los de fábrica
  if (cfg.marca != EEPROM_MARCA || cfg.margenSeg < 3 || cfg.margenSeg > 60 ||
      cfg.sirenaSeg < 0 || cfg.sirenaSeg > 300 || cfg.envioSeg < 1 || cfg.envioSeg > 30 ||
      cfg.usarIr > 1 || cfg.usarPir > 1 || strlen(cfg.clave) != 4) {
    configFabrica();
    guardarConfig();
  }
}

void guardarConfig() {
  EEPROM.put(0, cfg);   // put solo escribe los bytes que cambian
}

// =============== Puerto serie (comandos del puente) ===============
void leerSerie() {
  while (Serial.available()) {
    char c = Serial.read();
    if (c == '\r') continue;
    if (c == '\n') {
      lineaSerie[largoLinea] = '\0';
      if (largoLinea > 0) procesarComando(lineaSerie);
      largoLinea = 0;
    } else if (largoLinea < sizeof(lineaSerie) - 1) {
      lineaSerie[largoLinea++] = c;
    }
  }
}

void responderOk(const char* cmd) {
  Serial.print(F("{\"t\":\"ok\",\"cmd\":\""));
  Serial.print(cmd);
  Serial.println(F("\"}"));
}

void responderError(const __FlashStringHelper* motivo) {
  Serial.print(F("{\"t\":\"err\",\"reason\":\""));
  Serial.print(motivo);
  Serial.println(F("\"}"));
}

void procesarComando(char* linea) {
  if (strcmp(linea, "ARM") == 0) {
    if (estadoActual != DESARMADO) { responderError(F("Ya esta armada")); return; }
    armar("app"); responderOk("ARM");
  } else if (strcmp(linea, "DISARM") == 0) {
    if (estadoActual == DESARMADO) { responderError(F("Ya esta desarmada")); return; }
    desarmar("app"); responderOk("DISARM");
  } else if (strcmp(linea, "DOOR") == 0) {
    moverPuerta(!puertaAbierta, "app"); responderOk("DOOR");
  } else if (strcmp(linea, "DOOR 1") == 0) {
    moverPuerta(true, "app"); responderOk("DOOR");
  } else if (strcmp(linea, "DOOR 0") == 0) {
    moverPuerta(false, "app"); responderOk("DOOR");
  } else if (strcmp(linea, "GET") == 0) {
    enviarConfig();
    estadoPendiente = true;
  } else if (strncmp(linea, "CFG ", 4) == 0) {
    // Formato: CFG nombre=valor
    char* igual = strchr(linea + 4, '=');
    if (!igual) { responderError(F("Falta =")); return; }
    *igual = '\0';
    if (aplicarParametro(linea + 4, igual + 1)) {
      guardarConfig();
      responderOk("CFG");
      enviarConfig();
      pantallaPendiente = true;
      estadoPendiente = true;
    }
  } else {
    responderError(F("Comando desconocido"));
  }
}

// Valida y aplica un parámetro. Devuelve false (y responde el error) si no es válido.
bool aplicarParametro(const char* nombre, const char* valor) {
  long v = atol(valor);
  char detalle[24];
  if (strcmp(nombre, "margen") == 0) {
    if (v < 3 || v > 60) { responderError(F("margen: 3 a 60 s")); return false; }
    cfg.margenSeg = v;
  } else if (strcmp(nombre, "sirena") == 0) {
    if (v < 0 || v > 300) { responderError(F("sirena: 0 a 300 s")); return false; }
    cfg.sirenaSeg = v;
  } else if (strcmp(nombre, "ir") == 0) {
    if (v != 0 && v != 1) { responderError(F("ir: 0 o 1")); return false; }
    cfg.usarIr = v;
  } else if (strcmp(nombre, "pir") == 0) {
    if (v != 0 && v != 1) { responderError(F("pir: 0 o 1")); return false; }
    cfg.usarPir = v;
    pirVigilando = false;
    tPirBajo = 0;
  } else if (strcmp(nombre, "envio") == 0) {
    if (v < 1 || v > 30) { responderError(F("envio: 1 a 30 s")); return false; }
    cfg.envioSeg = v;
  } else if (strcmp(nombre, "clave") == 0) {
    if (strlen(valor) != 4) { responderError(F("clave: 4 digitos")); return false; }
    for (byte i = 0; i < 4; i++) {
      if (valor[i] < '0' || valor[i] > '9') { responderError(F("clave: 4 digitos")); return false; }
    }
    strcpy(cfg.clave, valor);
    enviarEvento("CONFIG", "Clave cambiada");   // nunca se envía la clave
    return true;
  } else if (strcmp(nombre, "reset") == 0) {
    configFabrica();
    enviarEvento("CONFIG", "Valores de fabrica");
    return true;
  } else {
    responderError(F("Parametro desconocido"));
    return false;
  }
  snprintf(detalle, sizeof(detalle), "%s=%ld", nombre, v);
  enviarEvento("CONFIG", detalle);
  return true;
}

// =============== Mensajes hacia el puente ===============
const char* nombreModo() {
  if (estadoActual == ALARMA) return "ALARMA";
  if (estadoActual == ARMADO) return enMargenSalida() ? "SALIENDO" : "ARMADO";
  return "DESARMADO";
}

void enviarEstado() {
  int calentando = (cfg.usarPir && pirCalentando()) ? (PIR_CALENTAMIENTO_MS - millis()) / 1000 + 1 : 0;
  Serial.print(F("{\"t\":\"st\",\"mode\":\""));
  Serial.print(nombreModo());
  Serial.print(F("\",\"door\":"));    Serial.print(puertaAbierta ? 1 : 0);
  Serial.print(F(",\"ir\":"));        Serial.print(irCrudo ? 1 : 0);
  Serial.print(F(",\"pir\":"));       Serial.print(pirCrudo ? 1 : 0);
  Serial.print(F(",\"exit\":"));      Serial.print(estadoActual == ARMADO && enMargenSalida() ? segundosMargen() : 0);
  Serial.print(F(",\"cause\":\""));   Serial.print(estadoActual == ALARMA ? causaAlarma : "");
  Serial.print(F("\",\"det\":"));     Serial.print(detecciones);
  Serial.print(F(",\"pirwarm\":"));   Serial.print(calentando);
  Serial.print(F(",\"siren\":"));     Serial.print(estadoActual == ALARMA && sirenaSonando() ? 1 : 0);
  Serial.print(F(",\"up\":"));        Serial.print(millis() / 1000);
  Serial.println(F("}"));
}

void enviarConfig() {
  Serial.print(F("{\"t\":\"cfg\",\"margen\":")); Serial.print(cfg.margenSeg);
  Serial.print(F(",\"sirena\":"));                Serial.print(cfg.sirenaSeg);
  Serial.print(F(",\"ir\":"));                    Serial.print(cfg.usarIr);
  Serial.print(F(",\"pir\":"));                   Serial.print(cfg.usarPir);
  Serial.print(F(",\"envio\":"));                 Serial.print(cfg.envioSeg);
  Serial.println(F("}"));
}

void enviarEvento(const char* tipo, const char* detalle) {
  Serial.print(F("{\"t\":\"ev\",\"type\":\""));
  Serial.print(tipo);
  Serial.print(F("\",\"detail\":\""));
  Serial.print(detalle);
  Serial.println(F("\"}"));
}

// =============== Teclado y botones ===============
void leerTeclado() {
  char tecla = teclado.getKey();
  if (!tecla) return;

  if (tecla >= '0' && tecla <= '9') {
    if (largoClave < 4) {
      claveIngresada[largoClave++] = tecla;
      claveIngresada[largoClave] = '\0';
      pitido(2000, 40);
    }
  } else if (tecla == 'A') {
    moverPuerta(!puertaAbierta, "teclado");
  } else if (tecla == '*') {
    largoClave = 0;
    claveIngresada[0] = '\0';
  } else if (tecla == '#') {
    if (strcmp(claveIngresada, cfg.clave) == 0) {
      if (estadoActual == DESARMADO) armar("teclado");
      else desarmar("teclado");
    } else {
      lcd.setCursor(0, 1);
      lcd.print(F("CLAVE INCORRECTA"));
      enviarEvento("CLAVE", "Clave incorrecta en el teclado");
      pitido(400, 400);
      delay(1200);
    }
    largoClave = 0;
    claveIngresada[0] = '\0';
  }
  pantallaPendiente = true;
}

Boton leerBotones() {
  int v = analogRead(PIN_BOTONES);
  Boton ahora = NINGUNO;
  if (v < 200) ahora = BOTON_PANICO;                  // ~0
  else if (v > 350 && v < 700) ahora = BOTON_PUERTA;  // ~512

  if (ahora != botonAnterior) {
    botonAnterior = ahora;
    tCambioBotones = millis();
  }
  if (millis() - tCambioBotones >= ANTIRREBOTE_MS && ahora != botonEstable) {
    botonEstable = ahora;
    return botonEstable;
  }
  return NINGUNO;
}

// =============== Acciones ===============
void armar(const char* quien) {
  estadoActual = ARMADO;
  tiempoArmado = millis();
  pirVigilando = false;
  tPirBajo = 0;
  pitido(1500, 200);
  enviarEvento("ARMADO", quien);
  pantallaPendiente = true;
  estadoPendiente = true;
}

void desarmar(const char* quien) {
  estadoActual = DESARMADO;
  noTone(BUZZER);
  pitido(800, 200);
  enviarEvento("DESARMADO", quien);
  pantallaPendiente = true;
  estadoPendiente = true;
}

void moverPuerta(bool abrir, const char* quien) {
  puertaAbierta = abrir;
  servoPuerta.write(abrir ? ANGULO_ABIERTO : ANGULO_CERRADO);
  tUltimoServo = millis();
  pitido(1200, 80);
  enviarEvento(abrir ? "PUERTA_ABIERTA" : "PUERTA_CERRADA", quien);
  pantallaPendiente = true;
  estadoPendiente = true;
}

void dispararAlarma(const char* causa) {
  if (estadoActual == ALARMA) return;
  strncpy(causaAlarma, causa, sizeof(causaAlarma) - 1);
  estadoActual = ALARMA;
  tiempoAlarma = millis();
  sirenaApagadaAvisada = false;
  detecciones++;
  enviarEvento("ALARMA", causa);
  pantallaPendiente = true;
  estadoPendiente = true;
}

void pitido(int frecuencia, int duracion) {
  if (estadoActual != ALARMA) tone(BUZZER, frecuencia, duracion);
}

void luces(int rojo, int verde, int azul) {
  digitalWrite(LED_ROJO, rojo);
  digitalWrite(LED_VERDE, verde);
  digitalWrite(LED_AZUL, azul);
}

// =============== Sensores y tiempos ===============
bool recienMovioServo() {
  return millis() - tUltimoServo < PAUSA_SERVO_MS;
}

bool enMargenSalida() {
  return millis() - tiempoArmado < (unsigned long)cfg.margenSeg * 1000UL;
}

int segundosMargen() {
  return ((unsigned long)cfg.margenSeg * 1000UL - (millis() - tiempoArmado)) / 1000 + 1;
}

bool sirenaSonando() {
  if (cfg.sirenaSeg == 0) return true;   // 0 = hasta desarmar
  return millis() - tiempoAlarma < (unsigned long)cfg.sirenaSeg * 1000UL;
}

bool pirCalentando() {
  return millis() < PIR_CALENTAMIENTO_MS;
}

// IR: true si lleva más de IR_CONFIRMA_MS en LOW sin cortarse.
bool sensorIrDetecta() {
  bool detecta = (digitalRead(PIN_SENSOR_IR) == LOW);
  if (detecta != irCrudo) {
    irCrudo = detecta;
    pantallaPendiente = true;
    estadoPendiente = true;
  }
  if (!detecta || recienMovioServo()) {
    tIrDetecta = 0;
    return false;
  }
  if (tIrDetecta == 0) tIrDetecta = millis();
  return (millis() - tIrDetecta >= IR_CONFIRMA_MS);
}

// PIR: true si lleva más de PIR_CONFIRMA_MS en HIGH, fuera del calentamiento
// y de la pausa del servo.
bool pirDetecta() {
  bool alto = (digitalRead(PIN_PIR) == HIGH);
  if (alto != pirCrudo) {
    pirCrudo = alto;
    pantallaPendiente = true;
    estadoPendiente = true;
  }
  if (!cfg.usarPir || !alto || pirCalentando() || recienMovioServo()) {
    tPirAlto = 0;
    return false;
  }
  if (tPirAlto == 0) tPirAlto = millis();
  return (millis() - tPirAlto >= PIR_CONFIRMA_MS);
}

// =============== LCD ===============
// Fila 0: estado.  Fila 1: "PIN:****  IP P:ABR"
void actualizarPantalla() {
  lcd.clear();
  lcd.setCursor(0, 0);
  if (estadoActual == ALARMA) {
    lcd.print(sirenaSonando() ? F("!INTRUSO! ") : F("ALARMA(sil) "));
    lcd.print(causaAlarma);
  } else if (estadoActual == ARMADO && enMargenSalida()) {
    lcd.print(F("SALIENDO... "));
    lcd.print(segundosMargen());
    lcd.print(F("s"));
  } else if (cfg.usarPir && pirCalentando()) {
    lcd.print(estadoActual == ARMADO ? F("ARM ") : F("DES "));
    lcd.print(F("PIR CALEN "));
    lcd.print(ultimoSegundoPantalla);
  } else if (estadoActual == DESARMADO) {
    lcd.print(F("SIST: DESARMADO"));
  } else if (cfg.usarPir && !pirVigilando) {
    lcd.print(F("ARMADO ESP. PIR"));
  } else {
    lcd.print(F("SIST: ARMADO"));
  }

  lcd.setCursor(0, 1);
  lcd.print(F("PIN:"));
  for (byte i = 0; i < largoClave; i++) lcd.print('*');
  lcd.setCursor(9, 1);
  lcd.print(irCrudo ? (cfg.usarIr ? 'I' : 'i') : ' ');    // minúscula = sensor desactivado
  lcd.print(pirCrudo ? (cfg.usarPir ? 'P' : 'p') : ' ');
  lcd.setCursor(11, 1);
  lcd.print(puertaAbierta ? F("P:ABR") : F("P:CER"));
}
