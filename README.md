# Charging Control Speed (APK)

Autor: KacperPorts · wersja 1.0

Aplikacja do sterowania szybkością ładowania (Auto / 18W / 33W / MAX) z ochroną termiczną.
Ten sam interfejs co w module KernelSU, tylko jako zwykła aplikacja.

**Wymaga roota** (KernelSU / Magisk). Przy pierwszym uruchomieniu nadaj aplikacji uprawnienia root
w menedżerze (KernelSU: Superuser → Charging Control → zezwól), potem otwórz ją ponownie.

## Jak zbudować APK

### A) GitHub Actions (bez instalowania czegokolwiek)
1. Utwórz repozytorium na GitHubie i wrzuć do niego zawartość tego folderu (z `.github/`).
2. Wejdź w **Actions → Build APK → Run workflow** (albo po prostu zrób push).
3. Po ok. 3–5 minutach pobierz `ChargingControl-v1.0.apk` z sekcji **Artifacts** ukończonego uruchomienia.

### B) Android Studio
1. **File → Open** i wskaż ten folder, poczekaj aż Gradle się zsynchronizuje.
2. **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. Gotowy plik: `app/build/outputs/apk/release/app-release.apk`.

### C) Wiersz poleceń (JDK 17 + Android SDK, `ANDROID_HOME` ustawione)
```
./gradlew assembleRelease
```

APK jest podpisany kluczem debug, więc instaluje się od razu, bez dodatkowej konfiguracji.

## Jak to działa
- Aplikacja otwiera ten sam interfejs w WebView, a polecenia wykonuje przez jedną stałą powłokę `su`.
- Przy pierwszym uruchomieniu kopiuje `chargectl.sh` i domyślną konfigurację do `/data/adb/chargectl/mod/`
  i uruchamia demona. Twoje ustawienia (`nodes.conf`, `profiles.conf`) są w `/data/adb/chargectl/`.
- Po restarcie telefonu demon startuje sam (odbiornik BOOT_COMPLETED). Na niektórych ROM-ach (Xiaomi, ColorOS)
  trzeba w tym celu włączyć dla aplikacji „Autostart".
- Jeśli masz zainstalowany moduł KernelSU `chargectl`, aplikacja użyje jego skryptów i będzie tylko interfejsem
  (żeby dwa demony nie walczyły ze sobą). Demon ma blokadę i i tak nie uruchomi się dwa razy.

## Struktura
- `app/src/main/assets/index.html` – interfejs (ten sam plik co w module)
- `app/src/main/assets/mod/` – `chargectl.sh`, `nodes.conf`, `profiles.conf`
- `app/src/main/java/.../MainActivity.java` – WebView + most `ksu.exec` do roota
- `app/src/main/java/.../RootShell.java` – trwała powłoka `su`
- `app/src/main/java/.../BootReceiver.java` – start demona po restarcie
