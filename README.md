# Super Charging Pro

Kotlin Android app using only the Android framework (no third-party libraries).

## Open and run
1. Android Studio > Open > select this folder, and let Gradle sync (it downloads dependencies).
2. Press Run on a real phone. Emulators report fake battery values.

`gradlew` scripts are not included; Android Studio uses the Gradle version in `gradle/wrapper`.

## Features
- Home: battery ring, live charger rating (Slow / Medium / Fast / Very fast) while a charger is connected, time to full, current, temperature, voltage, health, capacity, cycles
- Check: charging speed rating and settings that drain power
- History: 24h level chart, capacity/health and drain estimates, charging sessions
- Tools: charge alarm, heat alert, optional charging screen on the lock screen, background monitoring, device and processor info

## Before publishing on Google Play
- Change `applicationId` if you want your own domain (it cannot change after publishing).
- Create your own signing key (Build > Generate Signed App Bundle).
- Complete the foreground service (special use) declaration in Play Console.
- Add a privacy policy. The app stores data only on the device and has no internet permission.
- Do not claim the app makes charging faster; it monitors and advises.
