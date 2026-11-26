# TCL Home Binding per openHAB (non ufficiale)

Legge e comanda i condizionatori TCL tramite il cloud **TCL Home**, lo stesso usato dall'app.
È un port in Java dell'integrazione Home Assistant
[nemesa/ha-tcl-home-unofficial-integration](https://github.com/nemesa/ha-tcl-home-unofficial-integration).

## Come funziona

1. Login sull'account TCL (le stesse credenziali dell'app)
2. Recupero degli URL cloud e della regione AWS
3. `refresh_tokens` → `saasToken` + `cognitoToken`
4. AWS Cognito → credenziali AWS temporanee
5. AWS IoT **Device Shadow**: lettura dello stato (`GetThingShadow`) e comandi (`publish` su
   `$aws/things/{id}/shadow/update` con `{"state":{"desired":{...}}}`)

Non serve l'SDK AWS: la firma SigV4 è implementata nel binding. Tutti i token restano in memoria e vengono rinnovati
quando scadono.

> Come per l'integrazione HA, conviene creare un **secondo account TCL** e condividergli il condizionatore dall'app,
> nel caso TCL decida di bloccare gli account usati da client non ufficiali.

## Compatibilità

openHAB **4.x e 5.x** (Java 17+).

## Compilazione

Con Java 17 e Maven:

```bash
mvn package
```

Oppure con Docker, senza installare niente:

```bash
docker run --rm -v "$PWD":/src -v tclhome-m2:/root/.m2 -w /src maven:3.9.9-eclipse-temurin-17 mvn -B package
```

Il risultato è `target/org.openhab.binding.tclhome-1.0.0.jar`.

## Installazione

Copia il jar nella cartella `addons` di openHAB:

| Installazione      | Cartella                     |
|--------------------|------------------------------|
| openHABian / apt   | `/usr/share/openhab/addons/` |
| Docker             | `/openhab/addons/`           |

Il bundle si avvia da solo. Puoi controllarlo dalla console Karaf con `bundle:list | grep -i tcl`.

## Configurazione

### Da UI

1. **Impostazioni → Things → +** → *TCL Home Binding* → **TCL Home Account**: inserisci username e password
2. Quando l'account è ONLINE, i condizionatori compaiono nell'**Inbox**: aggiungili da lì

### Da file

`things/tcl.things`
```java
Bridge tclhome:account:home "TCL Home" [ username="tuo@email.it", password="xxx", refreshInterval=60 ] {
    Thing splitac salotto "Clima Salotto" [ deviceId="ID_DEL_DISPOSITIVO" ]
}
```

Per scoprire il `deviceId`, aggiungi prima solo il bridge e guarda l'Inbox, oppure attiva il log di debug
(vedi sotto).

`items/tcl.items`
```java
Group                gClimaSalotto  "Clima Salotto"                            ["AirConditioner"]
Switch               Clima_Power    "Acceso"            (gClimaSalotto) ["Switch","Power"]        { channel="tclhome:splitac:home:salotto:power" }
String               Clima_Mode     "Modalità"          (gClimaSalotto) ["Control"]               { channel="tclhome:splitac:home:salotto:mode" }
Number:Temperature   Clima_Target   "Temp. impostata [%.0f °C]" (gClimaSalotto) ["Setpoint","Temperature"] { channel="tclhome:splitac:home:salotto:target-temperature" }
Number:Temperature   Clima_Current  "Temp. ambiente [%.0f °C]"  (gClimaSalotto) ["Measurement","Temperature"] { channel="tclhome:splitac:home:salotto:current-temperature" }
String               Clima_Fan      "Ventola"           (gClimaSalotto)                           { channel="tclhome:splitac:home:salotto:fan-speed" }
String               Clima_VSwing   "Flusso su/giù"     (gClimaSalotto)                           { channel="tclhome:splitac:home:salotto:vertical-swing" }
String               Clima_HSwing   "Flusso sx/dx"      (gClimaSalotto)                           { channel="tclhome:splitac:home:salotto:horizontal-swing" }
Switch               Clima_Eco      "ECO"               (gClimaSalotto)                           { channel="tclhome:splitac:home:salotto:eco" }
Switch               Clima_Display  "Display"           (gClimaSalotto)                           { channel="tclhome:splitac:home:salotto:display" }
```

## Canali

| Canale                | Tipo               | Proprietà shadow                          | Valori                                                    |
|-----------------------|--------------------|-------------------------------------------|-----------------------------------------------------------|
| `power`               | Switch             | `powerSwitch`                             |                                                           |
| `mode`                | String             | `workMode`                                | AUTO, COOL, DRY, FAN, HEAT                                |
| `target-temperature`  | Number:Temperature | `targetTemperature`                       | interi °C (16–31, configurabile)                          |
| `current-temperature` | Number:Temperature | `currentTemperature`                      | sola lettura                                              |
| `outdoor-temperature` | Number:Temperature | `externalUnitTemperature`                 | sola lettura                                              |
| `fan-speed`           | String             | `windSpeed`, `turbo`, `silenceSwitch`     | AUTO, MUTE, LOW, MID_LOW, MEDIUM, MID_HIGH, HIGH, STRONG  |
| `fan-speed-7`         | String             | `windSpeed7Gear`, `windSpeedAutoSwitch`   | AUTO, 1–6, TURBO                                          |
| `vertical-swing`      | String             | `verticalDirection` / `verticalSwitch`    | SWING, SWING_UP, SWING_DOWN, TOP, UPPER, MIDDLE, LOWER, BOTTOM, NOT_SET |
| `horizontal-swing`    | String             | `horizontalDirection` / `horizontalSwitch`| SWING, SWING_LEFT, SWING_MIDDLE, SWING_RIGHT, LEFT, CENTER_LEFT, MIDDLE, CENTER_RIGHT, RIGHT, NOT_SET |
| `sleep-mode`          | String             | `sleep`                                   | OFF, STANDARD, ELDERLY, CHILD                             |
| `eco`                 | Switch             | `ECO`                                     |                                                           |
| `ai-eco`              | Switch             | `AIECOSwitch`                             |                                                           |
| `heat-8c`             | Switch             | `eightAddHot`                             | riscaldamento antigelo 8 °C (capability 21)               |
| `health`              | Switch             | `healthy`                                 |                                                           |
| `anti-mildew`         | Switch             | `antiMoldew`                              | asciugatura / anti-muffa                                  |
| `display`             | Switch             | `screen`                                  |                                                           |
| `beep`                | Switch             | `beepSwitch`                              |                                                           |
| `soft-wind`           | Switch             | `softWind`                                |                                                           |
| `fresh-air`           | Switch             | `newWindSwitch`                           |                                                           |
| `fresh-air-strength`  | String             | `newWindStrength`, `newWindAutoSwitch`    | AUTO, 1, 2, 3                                             |
| `generator-mode`      | String             | `generatorMode`                           | NONE, L1, L2, L3 (capability 23)                          |
| `self-clean`          | Switch             | `selfClean`                               | ON avvia l'autopulizia (spegne il clima)                  |
| `tvoc-level` / `tvoc-value` | Number       | `sensorTVOCLevel` / `sensorTVOCValue`     | sola lettura                                              |
| `online`              | Switch             | stato cloud                               | sola lettura                                              |
| `raw-state`           | String             | tutto il JSON riportato                   | diagnostica (canale avanzato)                             |

Al primo aggiornamento il binding **rimuove i canali delle funzioni che il tuo modello non riporta**, come fa
l'integrazione HA. Si può disattivare con il parametro `removeUnsupportedChannels=false`.

Quando cambi modalità vengono inviati anche gli stessi reset che manda l'app: `turbo`/`ECO`/`eightAddHot` a 0 e
ventola in AUTO (in DRY: ventola LOW). L'unica differenza rispetto all'integrazione HA: **la temperatura impostata
non viene forzata** a 24 °C (COOL) o 26 °C (HEAT).

## Debug

Dalla console Karaf:

```
log:set DEBUG org.openhab.binding.tclhome
log:set TRACE org.openhab.binding.tclhome    # mostra anche le risposte HTTP complete
```

Se un comando non funziona sul tuo modello, guarda il canale `raw-state` (o il log TRACE) per vedere quali proprietà
riporta il dispositivo.

## Limitazioni

- È supportato solo il tipo **Split AC**. Anche altri tipi con "AC" nel nome vengono proposti in discovery e con buona
  probabilità funzionano, ma non sono testati. Portatili, deumidificatori e purificatori Breeva non sono ancora
  convertiti.
- I consumi energetici e le ore di funzionamento dell'integrazione HA non sono ancora implementati.
- L'API è non ufficiale: TCL può cambiarla quando vuole.
