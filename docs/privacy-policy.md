# nimWifi privacy policy

Revision date: 10 December 2026.

nimWifi is a personal, open-source project by [mpedreira](https://github.com/mpedreira), based on [WiProber](https://github.com/htechno/WiProber) by htechno (MIT License). It has no accounts, advertising, analytics or developer server: nothing is collected by the author.

## Data on the device

- **Surveys.** The app processes Wi-Fi network names and identifiers (SSID, BSSID), signal level, frequencies, security capabilities and other information Android provides. Projects store measurement times, the points and routes you mark on the floor plan, floor plans, notes, selected photos, imported ESX files and test results. They stay in the app's private storage until you delete them or clear the app's data.
- **Location permission and position.** Android requires the location permission to return Wi-Fi scan results. nimWifi does **not read your coordinates unless you give it that permission and turn on *Record GPS position*** in the survey menu (off by default; turning it on asks you first). Then it reads the phone's position (GPS, or the network provider's Wi-Fi and cell positioning) when you scan a point or start or end a route, from Android's own location service (no Google Play Services). The reading (latitude, longitude, accuracy, altitude when known, provider and time) is stored with that point or route in the project and, when you create an export, written to its results JSON — never to the ESX — so the site can be placed in the world and the position you set on the plan can be checked. **The coordinates never leave your device on their own**: nimWifi sends them nowhere, and they only go as far as the export file you choose to share. Android's location service may contact its own provider to work out a network position; that is Android, not nimWifi. When there is no fix, only the reason is stored. Turning the option off stops new readings; those already made stay in the project. Positions on the plan remain the ones you set.
- **Imported configuration.** Server names, URLs, tests, scripts and credentials are stored in private storage and excluded from Android backups and device transfers. Credentials are kept in a separate file, never shown and never exported; credentials in a `.har` recording are removed on import.
- **Measurements and home mode.** Dated measurements of a plan and the home-mode session (the router and node marks, the network chosen, the limits you draw) are saved in the project, on the device. They are never sent anywhere; they leave the phone only inside an export or a project copy you choose to make.
- **Backups.** Projects are excluded from Android's cloud backup and from device-to-device transfer, like the configuration. To keep or move a project, use **Back up project** (a copy you make and store where you choose; see [project-backup.md](project-backup.md)).

## Network traffic

Nothing is sent unless you enable a test or import a configuration. Then the app connects over the Wi-Fi network only to the servers you configured (iPerf3 server, DNS/ping/TCP/HTTP targets, scripted requests, roaming probe target) and, if you enable the Internet speed test with the default URL, to `speed.cloudflare.com`. Those servers receive the phone's IP address and the test traffic; their operators' policies apply.

**Updates.** Only if you turn on *Check for updates automatically* (start screen; off by default) or press *Check now*, the app asks GitHub (`api.github.com`, this project's releases) whether there is a newer nimWifi release and, if you accept one, downloads its APK from `github.com` and GitHub's download servers. GitHub receives the phone's IP address and that request; nimWifi sends nothing about you, your projects or the app version (the request carries only a generic name). An automatic check runs at most once a day, on a network without data limits, and never while a project operation is running; the choice is stored on the device only, excluded from backups, and an imported configuration cannot change it. The downloaded file is checked against the SHA-256 published with the release, and its package, version and signing certificate against the installed app, before Android is asked to install it; Android asks you to confirm. Builds for stores that do not allow self-updating (F-Droid) are made without this feature.

## Exports

Exports are written only where you choose. They include the survey data, the phone's position at each point and route (in the results JSON, only if you turned on *Record GPS position*), the associated access point of each test, the phone model and Android version, timings and the tested hosts and paths (without query strings or credential values).

## Contact

Questions: open an issue at https://github.com/mpedreira/nimwifi/issues. The original WiProber policy applies to WiProber, not to nimWifi.

## Reading the results online

The app itself never uploads your survey. If you want the analysis report without installing anything, you can open the free analyzer at [wifi.apazon.org](https://wifi.apazon.org) and choose the exported ZIP there. That page analyses the file **in your own browser**: it is not uploaded to any server (the site has none to receive it) and no account, database or analytics is involved. Your browser only downloads the analysis engine and the site's own files, **all from that same site** (no third-party network is involved); those downloads carry nothing of your survey. The site's hosting provider can log the technical data of any visit (such as the IP address and the time) according to its own policy.
