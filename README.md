# Warehouse Count (Android)

Offline-first Android stock-counting app. Barcode recognition runs on-device using the bundled ML Kit barcode scanner. Data is stored locally in app preferences and is not uploaded to a server.

## Build APK without Android Studio
1. Create a GitHub repository named `Warehouse-Count`.
2. Upload the contents of this folder to the repository root (including the hidden `.github` folder).
3. Open the repository's **Actions** tab.
4. Select **Build Warehouse Count APK** and click **Run workflow**.
5. Open the completed workflow run, scroll to **Artifacts**, and download `WarehouseCount-debug-apk`.
6. Extract the ZIP and install `app-debug.apk` on the Android phone. Allow installation from the browser/files app if Android asks.

## Scan rules
- Location: exactly 8 digits.
- Part Number: letters and digits only, with at least one letter.
- First Part Number scan in a location asks for quantity.
- Repeated scans of the same Part Number in the active location add 1.
- A Part Number in another location is a separate record.
- Switching active location never deletes earlier records.

The first build requires internet access on GitHub Actions to download Android build dependencies. The installed app works offline.
