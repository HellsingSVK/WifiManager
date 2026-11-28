# 📶 WiFi Manažér (Android)

Android aplikácia (Kotlin + Jetpack Compose), ktorá zobrazuje okolité siete a zariadenia rozdelené do kategórií:

| Kategória | Význam |
|---|---|
| 🔒 Zabezpečené WiFi | WPA2 / WPA3 / Enterprise – chránené heslom, bezpečné |
| ⚠️ Slabo zabezpečené WiFi | WEP / WPA – zastarané šifrovanie |
| 🔓 Free / otvorené WiFi | Bez hesla (aj OWE) |
| 📱 Mobilné hotspoty | Siete z telefónov (odhad podľa názvu: iPhone, Galaxy, AndroidAP…) |
| 🔵 Bluetooth | Spárované a okolité zariadenia vrátane sily signálu |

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
