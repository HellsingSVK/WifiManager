# 📶 WiFi Manažér (Android)

Android aplikácia (Kotlin + Jetpack Compose), ktorá zobrazuje okolité siete a zariadenia rozdelené do kategórií:

| Kategória | Význam |
|---|---|
| 🔒 Zabezpečené WiFi | WPA2 / WPA3 / Enterprise – chránené heslom, bezpečné |
| ⚠️ Slabo zabezpečené WiFi | WEP / WPA – zastarané šifrovanie |
| 🔓 Free / otvorené WiFi | Bez hesla (aj OWE) |
| 📱 Mobilné hotspoty | Siete z telefónov (odhad podľa názvu: iPhone, Galaxy, AndroidAP…) |
| 🔵 Bluetooth | Spárované a okolité zariadenia vrátane sily signálu |

## ✨ Verzia 1.1 – prémiové rozhranie
- tmavý dizajn s gradientovou hlavičkou a animovaným **skóre bezpečnosti** okolitých sietí
- karta s aktuálne pripojenou sieťou (rýchlosť, signál, IP)
- farebné odznaky zabezpečenia, animované pruhy signálu, číslo kanála
- vyhľadávanie, zoradenie (signál / názov) a filtre podľa kategórií
- detail siete s odporúčaním (napr. varovanie pri otvorenej sieti), kopírovanie názvu
- rýchle tlačidlá do nastavení WiFi / Hotspot / Bluetooth, automatická obnova každých 30 s

## 📡 Verzia 1.2 – mapa sietí (radar)
Prepínač **Zoznam / Radar** zobrazí okolité siete a Bluetooth zariadenia na radarovej mape s otáčajúcim sa lúčom.
Stred je tvoj telefón, kruhy označujú 3 / 10 / 30 / 60 m. Body majú farby podľa kategórie, klepnutím sa otvorí detail.
Vzdialenosť je odhad zo sily signálu (RSSI); smer Android nezistí, preto je uhol bodu len stabilne rozmiestnený.

## 🗺 Verzia 1.3 – skutočná mapa sietí
Záložka **Mapa** používa OpenStreetMap (knižnica osmdroid, bez API kľúča) v tmavom štýle.
Pri každom skene sa k sieťam ukladá GPS poloha, kde bol signál najsilnejší – takto sa mapa dopĺňa, keď chodíš okolím.
Klepnutím na bod uvidíš detail a môžeš spustiť navigáciu. Históriu možno vymazať; ukladá sa iba lokálne (`points.json`).
Mapové dlaždice vyžadujú internet. Predvolene sa používa tmavá mapa CARTO, tlačidlom **🎨 Štýl** sa prepne na štandardnú OpenStreetMap.
**Dôležité:** v `ui/MapScreen.kt` zmeň konštantu `USER_AGENT` na vlastný identifikátor (odkaz na tvoj repozitár alebo e-mail),
inak ťa môže OpenStreetMap zablokovať ("access blocked – tile usage policy").

## 🚀 Verzia 1.5
- 🧭 **Kompas na radare** – radar sa otáča s tebou (`TYPE_ROTATION_VECTOR`), body zostávajú fixné voči severu; N/E/S/W na okraji.
- 🏭 **Výrobca zariadenia (OUI)** – offline z `assets/oui.csv` (malá databáza). Kompletný zoznam IEEE: `python3 tools/update_oui.py oui.csv`.
  Náhodné/privátne MAC sa označia; pri routeroch sa rozpozná virtuálna (guest) sieť.
- 🚨 **Evil Twin** – varovanie, keď má otvorená sieť rovnaký názov ako zabezpečená (najmä so silným signálom).
- 📶 **Test pripojenia** – živý graf odozvy (brána routera vs. 1.1.1.1), straty paketov a verdikt (WiFi vs. poskytovateľ).
- 🖧 **LAN sken** – TCP sweep /24 + SSDP + mDNS + ARP, výpis IP / MAC / výrobcu / otvorených portov. Na Androide 10+ MAC adresy iných zariadení zvyčajne nie sú dostupné.
- 🔐 **User-Agent** je viazaný na `BuildConfig` (`applicationId/verzia (kontakt)`). Kontakt nastav v `gradle.properties` (`appContact=`); debug build pri štarte upozorní a release build s predvolenou hodnotou zlyhá.

## 🔎 Verzia 1.6 – detail siete a oprava mapy
- Klepnutie na sieť otvorí **NetworkDetailScreen** s dvoma sekciami:
  - **Pasívna analýza** (bez pripojenia): graf RSSI za 60 s + varovanie pri kolísaní nad 15 dBm, rozbor zabezpečenia (TKIP / WPS / WEP / otvorená),
    Evil Twin, zaťaženie kanála, šírka kanála, generácia Wi-Fi, výrobca (OUI) a detekcia mesh.
  - **Aktívna diagnostika** (🔒 odomkne sa po pripojení, sleduje sa cez `NetworkCallback`): ping brána vs. 1.1.1.1 s jitterom a stratou,
    test rýchlosti (Cloudflare), captive portál, DNS + TLS kontrola a LAN sken.
- **Mapa:** CARTO a Esri Dark dnes vyžadujú API kľúč. Štýly sú teraz 🛰 Satelit (Esri), ⛰ Topo (Esri), 🌙 Tmavá (invertované topo) a 🗺 OSM.
  OSM funguje len s platným kontaktom v User-Agent – nastav `appContact` v `gradle.properties`.

## 🧩 Verzia 1.7
- **BLE detail:** typ zariadenia (slúchadlá, hodinky, TV, AirTag/SmartTag/Tile…), výrobca, Tx Power a presnejší odhad vzdialenosti, batéria cez GATT (len zariadenia s Battery Service).
- **Detektor sledovačov:** upozorní na nepárované BLE zariadenie, ktoré zachytávaš dlho na rôznych GPS miestach (beží len pri otvorenej aplikácii; adresy BLE sa menia, takže nie je neomylný).
- **Záložka 📶 Mobil:** RSRP / RSRQ / SINR, typ pripojenia (5G SA / NSA, LTE+), Cell ID, pásmo (B20, n78…) a porovnanie rýchlosti Wi-Fi vs. mobil.
- **Verejná IP / ISP / krajina** (ipify + ipwho.is) v aktívnej diagnostike aj v nástrojoch, s indikáciou VPN.
- **Záložka 🧰 Nástroje:** port scanner (len LAN), Wake-on-LAN, traceroute, WHOIS (RDAP), roaming monitor so zápisom prepnutí BSSID, export PDF / HTML auditu.

## 🛠 Verzia 1.8 – nové nástroje
- **Strážca siete** (WorkManager): sken LAN na pozadí, zoznam dôveryhodných zariadení a notifikácia pri novom.
- **Heatmapa signálu** na vlastnom pôdoryse, **analyzátor kanálov** s odporúčaním, **dlhodobý záznam kvality** s exportom CSV.
- **DNS benchmark**, **bufferbloat test**, **UPnP** prehľad otvorených portov, **QR kód** na pripojenie k Wi-Fi.
- **Bluetooth:** „nájdi zariadenie" (pípanie podľa signálu), história s grafom RSSI, prehliadač GATT služieb.
- **Mobil:** záznam trasy s pokrytím (RSRP) na mape a história zmeny vysielača.
- **Pomôcky:** DNS lookup (DoH), kalkulačka podsiete, kontrola TLS a hlavičiek webu, test IPv6, kontrola času (NTP), mDNS prehliadač.
- Nástroje sú rozdelené do záložiek (Wi-Fi / Sieť / Pomôcky / Bluetooth / Report).

## 🔗 Bluetooth v dvoch kategóriách
- **Spárované Bluetooth** (pripojené hore, potom v dosahu, potom mimo dosahu) a **Bluetooth v okolí** (nespárované, podľa sily signálu).
- Nespárované zariadenia sa dajú **spárovať** (systém zobrazí vlastné potvrdenie), BLE zariadenia sa dajú **pripojiť / odpojiť** cez GATT.
- Klasické audio zariadenia (slúchadlá, reproduktory) Android aplikáciám nedovolí pripojiť – tlačidlo otvorí nastavenia Bluetooth.

## ⚡ Verzia 1.9
- **LAN → nástroje jedným ťuknutím:** na karte zariadenia v LAN tlačidlá „🔎 Skenovať porty“ (otvorí Port Scanner s predvyplnenou IP a spustí sken) a „⚡ WoL“ (uloží MAC; uložené zariadenia sa zobudia jedným ťuknutím aj keď sú vypnuté).
- **Analyzátor kanálov:** tlačidlo „Otvoriť nastavenia routera“ (IP brány sa zistí automaticky) a návod na zmenu kanála s odporúčanými kanálmi a cestou v menu podľa výrobcu routera.
- **Spektrálny vodopád:** zaťaženie kanálov v čase za posledných 5 minút (2,4 a 5 GHz), zvýraznenie nárazového rušenia.

Funkcie: sila signálu (% / dBm), pásmo (2.4 / 5 / 6 GHz), typ zabezpečenia, filtrovanie podľa kategórie,
klepnutím na položku sa otvoria systémové nastavenia WiFi / Bluetooth na pripojenie.

## Spustenie
1. Otvor priečinok v **Android Studio** (Hedgehog alebo novší) – Gradle wrapper sa vygeneruje automaticky.
2. Pripoj telefón (Android 8.0+) alebo emulátor a spusti **Run ▶**.
3. Povoľ oprávnenia (poloha / okolité zariadenia) a zapni v telefóne **polohu**, inak Android skenovanie WiFi nevráti.

## Build cez GitHub
Po nahratí na GitHub workflow `.github/workflows/build.yml` automaticky zostaví APK
(záložka **Actions → Build APK → Artifacts**).

## Štruktúra
```
app/src/main/java/com/example/wifimanager/
├── MainActivity.kt
├── ScanViewModel.kt        # stav + spájanie skenerov
├── model/Models.kt         # kategórie a dátové triedy
├── scan/WifiScanner.kt     # skenovanie WiFi + klasifikácia zabezpečenia
├── scan/BluetoothScanner.kt
└── ui/WifiManagerApp.kt    # Compose UI
```

## Obmedzenia
- Android 9+ obmedzuje frekvenciu skenovania WiFi (cca 4× za 2 min).
- Android nevie spoľahlivo označiť hotspot – detekcia je heuristická podľa názvu siete.
- Od Androidu 10 aplikácia nemôže pripojiť na sieť bez hesla programovo, preto sa otvárajú systémové nastavenia.

Licencia: MIT
