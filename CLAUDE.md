# Para quien trabaje en este repositorio (Claude Code o una persona)

Lee primero **`AGENTS.md`** (arquitectura y reglas del código) y **`docs/handoff.md`** (en qué punto está el trabajo, qué falta y qué se decidió).

## Cómo se trabaja aquí

- **Idioma:** se habla en castellano, claro y conciso. El código, los commits y la documentación del repositorio están en inglés; las guías de usuario llevan también versión en castellano (`*.es.md`).
- **Antes de tocar código:** `git fetch` y `git pull` (y avisar si hay cambios locales o conflictos).
- **Al terminar un trabajo:** `git add` de todo lo modificado, commit con un mensaje descriptivo y push a `main`. No hace falta preguntar. Una **versión** (tag y release) solo se saca cuando se pide; el proceso exacto está en `docs/release-process.md`.
- **Antes de dar algo por hecho:** `IPERF3_BIN=$(which iperf3) ./gradlew testDebugUnitTest lintDebug assembleDebugAndroidTest`. Un test de iPerf3 contra un servidor real (`ThroughputRunnerTest`) es inestable: si falla solo ese, se repite.
- **Sé honesto con lo que no se ha probado.** Los tests instrumentados solo se compilan en CI; las pantallas no se han ejecutado en un dispositivo salvo que se diga lo contrario en `docs/handoff.md`. Lo que se afirme en una respuesta, en el CHANGELOG o en unas notas de versión tiene que ser verdad.
- **Cuidado con los reemplazos de texto en bloque** (scripts que editan CHANGELOG o docs con `replace`): comprueban que el texto buscado existe, o no hacen nada y no avisan. Verifica el resultado antes de tagear.
- **Nada personal en el repositorio.** Ni correos, ni rutas de máquinas, ni nombres de redes o BSSID reales de nadie en tests, documentación o capturas.
- Para probar en un móvil conectado: `adb` (instalar el APK, `uiautomator dump` para leer la pantalla, `screencap` para las capturas). Revisar cada captura antes de subirla (suelen enseñar SSID, BSSID y el plano).

## Proyectos relacionados

- **wifianalisys** (`mpedreira/wifianalisys`, privado): analizador de los resultados. Corre en el navegador (sitio estático en `public/`, publicado en https://wifi.apazon.org). Tiene su propio `CLAUDE.md`.
