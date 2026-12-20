# Traspaso: en qué punto está el trabajo

Este documento es para quien retome el proyecto sin haber visto la conversación en la que se hizo. La arquitectura y las reglas del código están en [`AGENTS.md`](../AGENTS.md); lo que cambió en cada versión, en el [CHANGELOG](../CHANGELOG.md); cómo se publica una versión, en [`release-process.md`](release-process.md).

## Versiones publicadas (de la 5.0.0 a la 5.5.0)

| Versión | Qué trajo |
|---|---|
| 5.0.0 | Modo Casa, mediciones con fecha («capas»), comparación, pie de pantalla simple, escala mejor |
| 5.1.0 | Selector de modo a pantalla completa, *Nueva capa / Finalizar*, *Ubicar APs* (los APs son de la planta), fotos con nota, valores por defecto por proyecto, Casa solo recomienda el siguiente AP, comparar entre modos, APs ajenos, arreglo de Casa que pedía puntos sin parar |
| 5.2.0 | Una sola pantalla de configuración; pruebas de rendimiento activables |
| 5.3.0 | Lista de capas bajo la planta (nueva y eliminar), comparar desde la pantalla de proyectos, Stop-and-Go sin preguntar en cada punto |
| 5.4.0 | Optimización Wi-Fi (perfiles, modo de conexión, backhaul, 2,4 GHz), versiones de la distribución de APs, *Reconfigurar mis puntos de acceso* (experimental), un único inventario de APs para Casa, APs ajenos configurables |
| 5.5.0 | Deshacer en *Ubicar APs*, cambios de APs en el gráfico de evolución, Reconfigurar con AP dominante / historial / pregunta de Mixto, otras redes de un AP con sus radios |

## Qué está probado y qué no

- **Probado:** los tests unitarios (varios cientos, con casas simuladas para el planificador, la reconfiguración y la validación), `lint`, la compilación de los tests instrumentados y la verificación de los APK (`scripts/verify-apk.sh`) en cada versión.
- **No probado en un dispositivo desde el principio de este trabajo (5.0.0):** el selector, la fila de capas, *Ubicar APs* (versiones, selector de fecha, radios, deshacer), Casa y su ida y vuelta con *Ubicar APs*, *Reconfigurar*, comparar entre modos, APs ajenos, el gráfico de evolución con marcas, la pantalla de configuración. Los tests instrumentados se compilan pero no se ejecutan. La primera cosa útil que se puede hacer con un móvil conectado es **recorrer esos flujos y anotar lo que falle**.
- El modelo de **Reconfigurar** es deliberadamente conservador y experimental (ver `docs/home-mode.md`): no sabe de paredes en el sitio nuevo y no puede quitar un AP limpiamente de la señal conjunta. Solo cuenta como validado tras volver a medir.

## Decisiones que conviene no deshacer sin motivo

- Los **APs pertenecen a la planta**, no a una medición ni a un modo (`ApLayout` / `ApHistory`). Su distribución tiene **versiones** con fecha; una **corrección** (se anotó mal) no es un **cambio físico** (nueva versión con fecha, que puede ser pasada). Nunca se inventa una fecha para el pasado desconocido, y un id de AP no se reutiliza.
- **Un solo inventario:** los nodos de Casa se derivan de los APs ubicados; `MeasurementMeta.nodes` es solo un respaldo para proyectos antiguos.
- Los **parámetros de planificación** salen de un único sitio (`EffectiveHomeParams`) y una recomendación se guarda tal como se mostró, con los parámetros con que se hizo; no se recalcula con ajustes posteriores. Lo estimado (área de la casa) y lo medido (puntos) no se mezclan.
- El perfil de optimización solo pondera la **cobertura** por banda: no toca los umbrales de señal (PDA, voz, datos) y no promete velocidad ni estabilidad.
- Los ficheros `wiprober-aps.json` y `wiprober-home.json` siguen en la **versión 1** y solo ganan claves opcionales (el lector, `wifianalisys`, ignora lo que no conoce). Un ESX no lleva nada nuestro dentro: lo de nimWifi va en el ZIP.
- Una versión de la app **no se saca sin pedirlo**, y el CHANGELOG de la versión se comprueba antes de tagear (un tag publicado no se mueve; se borró y se rehizo una vez por no haberlo comprobado, y no debe repetirse).

## Pendiente

- Probar todo lo anterior en un dispositivo (y arreglar lo que salga).
- **La sección 11 del encargo original (experiencia de usuario)** nunca llegó: la interfaz de las fases la decidió quien implementó, no el propietario.
- Reconfigurar: no se ha ejecutado en la vida real; el historial guarda las reconfiguraciones anteriores, pero no hay una pantalla para consultarlas en la app (solo van en la exportación y en el informe).
- Las pruebas de rendimiento son del dispositivo, no por proyecto.
- Un `.esx` suelto no lleva los APs (por diseño); el ZIP sí.
- Tests de pantalla en CI con un emulador (los instrumentados ahora solo se compilan): se propuso, no se pidió.

## Cómo se publica una versión (resumen; el detalle está en `release-process.md`)

1. En el CHANGELOG, convertir `## Unreleased` en `## X.Y.Z — fecha` **y comprobar que el cambio se aplicó**; commit y push a `main`.
2. Tag anotado `vX.Y.Z` y push del tag: el flujo *Field build* hace pruebas, compila y firma el APK de release.
3. Descargar el artefacto `nimwifi-X.Y.Z-release`, pasar `scripts/verify-apk.sh` con el certificado y el `sourceSha` de su `build-info.json`.
4. Compilar el APK de debug **desde una copia limpia del tag** (`git worktree add` del tag, `./gradlew assembleDebug -PappVersionName=X.Y.Z`) con la clave debug de la máquina y verificarlo.
5. `SHA256SUMS` con los dos APK, `build-info-*.json`, notas honestas (incluido lo no probado) y `gh release create`; después, la fila de la tabla de versiones y push.

## El analizador en línea

Los resultados se leen en https://wifi.apazon.org (proyecto `wifianalisys`, privado): el ZIP exportado se analiza **en el navegador** y no se sube a ningún sitio. Está descrito en el README y en la política de privacidad; si cambia cómo se despliega, hay que cambiarlo allí también.
