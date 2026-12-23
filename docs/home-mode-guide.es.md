# Medir con nimWifi — guía de uso

nimWifi mide el Wi-Fi de un plano de tres formas (**Casa**, **Stop-and-Go** y **Continuo**), te deja **ubicar los puntos de
acceso** en el plano, guarda **mediciones con fecha** del mismo plano y **compara** dos cualesquiera. **Casa** es la guiada:
recomienda dónde debe ir el siguiente AP de una malla. Versión en inglés: [home-mode-guide.md](home-mode-guide.md). Cómo funciona
Casa por dentro: [home-mode.md](home-mode.md).

Necesitas una imagen del plano visto desde arriba, Android 11 o superior y el permiso de escaneo Wi-Fi. Un móvil que
informe de **6 GHz** permite planificar 5 y 6 GHz juntos; sin él, 6 GHz se deja fuera y la app lo dice.

## La idea: un plano, capas, modos

- Un **proyecto** tiene una o más **plantas** (planos).
- Una planta tiene **mediciones con fecha**, que la app llama **capas**. Cada capa es una visita: una fecha, un nombre opcional y una nota.
- En una capa puedes usar **cualquier mezcla de modos**. Medir en Stop-and-Go y luego en Continuo va a la misma capa.
- Los **APs que ubicas** pertenecen a la planta, no a la capa: son los mismos en todas.

Bajo el selector de planta está la lista de **capas** de la planta (elige una para ponerla en el plano), **Nueva capa** y **Eliminar** (cualquier capa, también la del plano; la última de una planta no se puede eliminar). El botón de la izquierda del pie es **Finalizar** mientras se mide una capa: cierra y
guarda la capa y te lleva a los proyectos. *Nueva capa* empieza una nueva medición con fecha de la misma planta (los puntos de la
anterior vuelven como pendientes, en el mismo sitio, para que midas los mismos puntos) y te pregunta cómo quieres medirla.

## La primera vez en una planta

1. **Escala.** La app ofrece ponerla (puedes elegir *Más tarde*; Atrás cuenta como *Más tarde*). Toca dos puntos de una distancia que
   conozcas: **cuanto más larga, mejor** (una pared entera). Una puerta es demasiado corta: un error pequeño se vuelve grande en toda la casa y
   la app te avisa. Luego te dice cuánto mide el plano con esa escala: si no coincide con tu casa, elige *Corregirla*.
2. **Cómo medir.** Una pantalla completa con botones grandes. **Sin escala las partes guiadas están desactivadas** (Casa, Ubicar APs,
   Límites de la casa) y la pantalla dice por qué; Stop-and-Go y Continuo siempre funcionan.
3. **Empezar.** Una confirmación te dice qué viene. Tiene *No volver a preguntar*; la misma opción está en los ajustes.

## El selector

- **Casa (guiado)**: abajo.
- **Stop-and-Go**: tocas el plano donde estás y pulsas *Medir aquí*. Una casilla elige si cada punto también ejecuta las pruebas de rendimiento.
- **Continuo**: caminas y mide todo el rato; toca el plano en cada giro.
- **Ubicar APs**, **Límites de la casa** y **Ajustes de medición**.

Puedes abrir el selector otra vez en cualquier momento desde el menú ⋮ (**Añadir tipo de medición…**). *Finalizar* es igual en todos los modos.

## Ubicar APs

Pon en el plano todos los puntos de acceso del sitio: de 1 a 3 en una casa, decenas en un edificio grande. **Toca el plano** para añadir uno,
**mantén pulsado un AP** para editarlo: renombrarlo, marcarlo como **el router**, **moverlo** (luego toca su nuevo sitio), fijar sus **radios** o
borrarlo. Pulsa **Deshacer** para quitar la última edición (hasta 100). Pulsa **Listo** al terminar. El primer AP se toma por el router.

Los radios (un AP físico emite varios: 2,4, 5, 6 GHz y uno por red) son lo que permite al análisis decir *de qué AP* viene una lectura. No tienes que
hacer nada: **tras la primera lectura la app los propone** (los radios que se oyen más fuertes cerca de cada AP; los de un mismo AP comparten la
dirección salvo el último byte, así que van juntos). Edítalos cuando quieras con una pulsación larga: márcalos entre lo que se oyó cerca del AP o
escríbelos (la única forma antes de la primera lectura). Los radios que fijes tú no los cambia nunca la propuesta. Las otras redes del mismo AP (una de invitados o de IoT: misma MAC salvo el último byte) se toman también como de ese AP, así que no salen como ajenas.

### Versiones de la distribución (cuando cambian los APs)

La distribución de los APs tiene un **histórico**, con fecha para cada cambio. Al abrir *Ubicar APs* con APs ya ubicados, pregunta qué estás cambiando:

- **Corregir lo documentado**: un AP estaba mal anotado. Se corrige la distribución en vigor en el sitio; no se registra ningún cambio físico ni se inventa fecha.
- **Los APs han cambiado físicamente (nueva versión)**: has movido, añadido o quitado un AP. Edita con libertad (muchos movimientos son un solo cambio); al pulsar *Listo* te lista lo que cambió y te pide **la fecha y hora en que entró en vigor** (puede ser pasada, para documentar un cambio a posteriori; no futura) y una nota opcional, y confirmas. La distribución anterior se conserva.
- **Ver las versiones…**: mira cualquier versión en el plano, o corrige una que se documentó mal. El menú tiene también *Versiones de los APs…*.

Mover o renombrar un AP lo deja siendo el mismo AP; el número de un AP borrado no se da a otro. El plano dibuja la distribución que estaba en vigor para la capa que miras. Un proyecto anterior a las versiones tiene una distribución de pasado desconocido (la app lo dice y no inventa fechas). Una comparación dice qué APs se movieron, se añadieron o se quitaron entre las dos fechas, y avisa si una medición se hizo a caballo de un cambio.

Los APs se dibujan en el plano en todos los modos y se exportan (`wiprober-aps.json`).
**APs ajenos**: menú → *Ver APs ajenos (rogue)* muestra, en cada punto medido, el radio más fuerte que no es de ninguno de tus APs *tal y como estaban cuando se hizo la lectura* (vecinos, un AP
tuyo sin ubicar, un intruso), y *APs ajenos: lista…* los lista con red, canal, mejor señal y dónde se oyen. Necesita los radios de tus APs. En la configuración (*APs ajenos (rogue)*) fijas la señal más débil que cuenta (−85 dBm por defecto) y si se distinguen los radios con el nombre de **tu propia red**: esos se señalan (anillo rojo, primeros de la lista), porque suelen ser un AP tuyo que nunca ubicaste.

**APs de otras plantas**: en un proyecto con varias plantas, menú → *APs de otras plantas…* dice, para cada planta, cuáles de los APs que ubicaste en las *otras* plantas se oyen en ella, con la mejor señal y en cuántos puntos. Usa solo las mediciones (los radios de tus APs dicen en qué planta está cada AP): no es un modelo del edificio ni estima cuánto atenúa un forjado. Necesita que los APs de las plantas tengan sus radios.

## Modo Casa

Casa mide donde la app lo pide y recomienda **dónde debe ir el siguiente AP**. No ubica nada por sí mismo: los APs se ubican con *Ubicar APs*.

1. **El router.** Casa trabaja con los APs que ubicaste en *Ubicar APs* (un único inventario: no guarda una lista propia). Parte del router que ubicaste; **si el router ya tiene sus radios y la red es conocida, no hay nada que marcar ni escanear**. Si no hay, te manda a *Ubicar APs* y te devuelve cuando pulsas *Listo*. Ponte junto al router y
   pulsa **Escanear aquí**: la app aprende tu red de ese escaneo (te pregunta cuál si no lo sabe) y qué radios son del router.
2. **Lecturas.** Un anillo resaltado cada vez («Lectura 3 de 10»). Ve y pulsa **Medir aquí**. Un toque en el plano nunca mide en Casa, así que no puedes
   hacer una lectura falsa sin querer. Si el sitio está bloqueado, **mantén pulsado el anillo y arrástralo**, o pulsa **No puedo medir aquí**: el sitio se
   descarta para siempre, y también lo que queda más allá en la misma dirección (suele ser fuera de la casa), y el resto se replanifica.
3. **Resultado.** Cuando hay lecturas suficientes (8 sitios, en al menos 2 distancias y 3 direcciones, si no has dibujado los límites de la casa),
   pulsa **Ver resultado**. Una zona verde muestra dónde puede ir el siguiente AP, con una estrella en el mejor sitio; **mantén pulsado el plano para
   mover la estrella** si prefieres otro lugar. El diálogo da, por banda, el porcentaje de casa cubierto ahora y con el AP nuevo, y **cuánta
   seguridad tiene la app** (buena / media / baja).
4. **Ubicar el AP recomendado.** El botón te lleva a *Ubicar APs* con el AP nuevo ya en la estrella: muévelo si no está donde lo pusiste y pulsa
   **Listo**. Eso empieza una **nueva medición con fecha**.
5. **Los mismos sitios otra vez.** La siguiente medición pide **los mismos sitios que la anterior** (con lo que hayas movido), uno a uno. Cuando no queda
   ninguno, Casa sigue desde las lecturas.
6. **Comparar.** Desde el menú principal, abajo.

## Reconfigurar mis puntos de acceso (experimental)

Al elegir **Casa** salen tres caminos: **Colocar un punto de acceso nuevo** (el flujo de arriba), **Reconfigurar mis puntos de acceso** y **Validar mi Wi-Fi** (la comparación de abajo). *Reconfigurar* responde: *¿están bien colocados mis APs, cuál debería mover, dónde y qué puedo esperar?* Nunca recomienda comprar nada y mueve **un AP cada vez**.

- **Qué necesita**: la escala del plano, la red (Configuración → Red de la cobertura), tus APs ubicados con sus radios (se proponen tras la primera lectura) y lecturas repartidas por la casa: la app pide más donde las necesita. Dibujar los límites de la casa le ayuda a saber hasta dónde llega. Un AP cuyos radios se oyeron en menos de 5 lecturas no se mueve nunca: la app no puede saber qué aporta.
- **El diagnóstico** (el botón *Diagnóstico* del resultado): por banda, el porcentaje de puntos medidos cubiertos, débiles y sin señal, la mediana y el percentil 10 de la mejor señal, y de cada AP en cuántos puntos es el más fuerte, cuánto de la casa cubre solo él, cuánto solapa con otro y su enlace estimado. El AP más fuerte por señal **no** es el AP al que está conectado un dispositivo, y un AP que domina pocos puntos **no** se llama redundante: puede cubrir una zona que nadie más cubre o hacer de relé de la malla (solo se dice que quizá esté infrautilizado).
- **La respuesta**: o bien **mueve el AP X** (de dónde a dónde, una zona y un mejor sitio dibujados en el plano, una flecha discontinua, las celdas que mejorarían en verde y las que empeorarían en rojo, discontinuas para indicar que son **estimadas**), con el perfil usado, la cobertura estimada antes y después por banda, las posibles regresiones, el enlace (estimado, según el modo de conexión) y una confianza que nunca es alta; o bien **mantén la distribución actual** cuando ningún cambio gana lo bastante. Se descarta una posición que haga perder a cualquier banda más de 10 puntos de cobertura o que deje a un AP inalámbrico sin un enlace razonable. Los APs fijos (el router por defecto) y los sitios que descartaste se respetan.
- **He movido el punto de acceso**: abre *Ubicar APs* con ese AP ya en el sitio recomendado (el mismo AP, nunca uno nuevo): muévelo a donde lo hayas puesto de verdad, pulsa *Listo* y confirma la **nueva versión de la distribución** con su fecha. La distribución anterior se conserva. Empieza una medición nueva que pide los **mismos sitios** de antes, con los mismos ids y lugares.
- **Juzgarlo**: cuando se han medido todos, *Ver el resultado del cambio* compara las dos mediciones **en los puntos físicos que comparten** (un porcentaje de puntos, nunca mezclado con el porcentaje estimado de la casa), pone la previsión frente a lo medido en esos puntos y concluye: **conservar la nueva configuración**, **volver a la configuración anterior** (una nueva versión igual a la vieja: el historial del cambio se queda) o **hacen falta más mediciones**. Una ganancia en la banda que importa nunca esconde una pérdida seria en otra. Después puedes repetir el proceso con otro AP.

**Es experimental.** El modelo no puede quitar un AP limpiamente de la señal conjunta de todos y no sabe nada de las paredes del sitio nuevo, así que la estimación es deliberadamente conservadora; es una hipótesis que comprobar midiendo, no una simulación radioeléctrica, y el resultado solo está «validado» cuando has vuelto a medir.

En el modo de conexión **Mixto**, *Colocar un punto de acceso nuevo* pregunta una vez cómo se conectará el AP nuevo: cableado (no se exige enlace inalámbrico; el sitio necesita Ethernet) o inalámbrico (el enlace se estima). Hasta que lo digas, se planifica como inalámbrico, el caso más exigente. Una banda que el móvil **no puede escanear** (6 GHz) sale como no soportada y se deja fuera, que no es lo mismo que una banda no detectada.

## Comparar mediciones

Menú → **Comparar mediciones…** (también en el menú de cada proyecto de la pantalla de proyectos; necesita dos o más mediciones del plano, **de cualquier modo**): elige la anterior y la posterior. Se dibuja en el
plano: **verde donde la señal mejoró, rojo donde empeoró**, difuminado lejos de los puntos medidos (la app nunca inventa lo que no midió). Cada punto
lleva su cambio escrito: `+9`, `−7`, `·` (igual), `✕` (ya no se oye). Toca un punto para leer sus dBm; el chip elige la banda; **Detalles** da el texto.
Los cambios de menos de 5 dB cuentan como *igual*: dos escaneos de un mismo sitio difieren tanto por sí solos.

- **Los mismos sitios** (copias de la medición anterior) se comparan mejor.
- Los puntos que **no son el mismo sitio** (puntos libres de Stop-and-Go, una ruta) se emparejan con la lectura más cercana de la otra medición a
  menos de **2 m**, de uno en uno. El resultado dice cuántos pares se hicieron así: es **menos fiable** que volver a medir los mismos sitios. Una ruta
  continua participa, con cada escaneo colocado donde estaba el recorrido en ese momento.

Compara **solo señal**: la velocidad hacia Internet depende de tu operador y de la hora tanto como del Wi-Fi. Un AP nuevo también puede hacer que un
punto **empeore** (el móvil lo prefiere a otro más fuerte pero más lejano); la app lo muestra. Para una comparación justa usa el mismo móvil, las mismas
redes y bandas y una hora parecida.

## Foto

Menú → **Foto (con nota)**: se abre primero la cámara y luego una nota con texto, en el sitio que toques del plano. Las fotos se reducen (1280 px, JPEG
de calidad media): documentan el sitio, no son para imprimir.

## Límites de la casa (opcional)

No los necesitas: sin ellos la app toma por casa lo que has medido. Están en el selector (**Límites de la casa**) y, en Casa, en el menú ⋮. Dibuja el
**contorno** (toca las esquinas y *Listo*), marca una **parte que no es la casa** (un patio de luces, una escalera) o bórralos. Dibújalos si la zona gris
del resultado está mal. Pertenecen a la planta, así que los dibujas una vez.

## Optimización Wi-Fi (configuración)

En la configuración, la sección **Optimización Wi-Fi** dice qué priorizan las recomendaciones y cómo se conectan tus APs:

- **Perfil**: *Smart Home / IoT* (2,4 GHz 80 %, 5 GHz 15 %, 6 GHz 5 %: sensores, cámaras, domótica), *Equilibrado* (30 / 40 / 30, el valor por defecto) y *Alto rendimiento* (10 / 40 / 50). La barra muestra los pesos. Son cuánto pesa la **cobertura** de cada banda al elegir dónde poner un AP: no son una promesa de velocidad ni de estabilidad, no cambian los umbrales de señal (PDA, voz, datos) y se aplican a las lecturas que ya tienes, así que cambiar el perfil recalcula sin volver a medir. Una banda que no se pudo usar (no se oyó, o faltan lecturas) se deja fuera y su parte pasa a las demás; si la que falta es la que más le importa al perfil, el resultado dice que es menos seguro.
- **Conexión entre APs**: *Malla inalámbrica* (por defecto, como antes), *Ethernet cableado* (no se exige enlace inalámbrico; los sitios propuestos necesitan Ethernet), *Mixto* (cada AP indica si es cableado o inalámbrico en su menú; el AP nuevo se planifica como inalámbrico, el caso más exigente) y *Desconocido* (el enlace no puede confirmarse: se pide un margen más seguro). El enlace de un AP nuevo es siempre una **estimación** a partir de las lecturas, nunca una medición del enlace real.
- **Backhaul** (no en Cableado): la banda (*automática* = 5 y 6 GHz; 2,4 GHz solo si la eliges) y la señal mínima (−62 dBm de inicio). Una banda sin lecturas nunca se sustituye por otra: el resultado dice que no hay recomendación hasta que midas en ella o la cambies.

El diálogo del resultado indica qué perfil usó y el peso de cada banda; la app **guarda la recomendación tal como se mostró**, con estos parámetros, y la exportación la lleva (no se recalcula con ajustes posteriores).

## Ajustes y valores por defecto de los proyectos

El botón **Configuración** del selector (o menú ⋮ → *Configuración*) abre la pantalla de configuración completa, la misma a la que se llega desde la pantalla de proyectos. Su sección *Medición* contiene: *Preguntar antes de empezar*, el sombreado de cobertura y el **siguiente punto
sugerido de Stop-and-Go** (**desactivado por defecto**; actívalo si lo quieres), la separación, el perfil de señal y sus umbrales, la red, la **posición
GPS** y **colorear los puntos por veredicto**.

Su sección *Pruebas de rendimiento* activa o desactiva **iPerf3** y las **pruebas de velocidad a Internet** (desactivadas por defecto).

En la pantalla de proyectos, **Configuración (valores por defecto de los proyectos)** abre la misma pantalla y edita las mismas opciones como **valores por defecto**. Un proyecto lee los
valores por defecto de cada opción que no ha cambiado; cambiar una dentro de un proyecto solo afecta a ese proyecto, y el resto sigue a los valores por defecto.

## Mediciones con fecha

Menú → **Mediciones…** lista las capas del plano: activar una, compararla con la activa, renombrarla o borrarla. **Evolución** muestra un gráfico de líneas
(continua: puntos; discontinua: rutas; una línea por banda, con hueco donde no se oyó o no se hizo) con las mismas cifras en texto debajo. Cambiar nunca
pierde una medición, aunque la app se cierre a medias.

## Exportar

*Exportar* funciona como siempre. Si la planta tiene varias mediciones, el zip lleva **una carpeta por medición**, `<proyecto>-AAAAMMDDHHMM/`, cada una con
su `.esx`, `wiprober-performance.json` e informe, y, cuando existen, `wiprober-home.json` (Casa: red, nodos, límites, qué puntos son de Casa y la
recomendación) y `wiprober-aps.json` (los APs que ubicaste). Con varias plantas hay una carpeta por cada momento en que alguna planta tuvo una medición
nueva. [wifianalisys](https://github.com/mpedreira/wifianalisys) lee el zip: nombra los APs, los dibuja, lista los ajenos y compara. Formato:
[nimwifi-performance.md](nimwifi-performance.md).

## Consigue los resultados en línea

No hace falta instalar nada para leer los resultados: abre **[wifi.apazon.org](https://wifi.apazon.org)**, elige el zip que exportaste y obtén el informe (cobertura por banda, roaming, canales, APs ajenos, los APs que ubicaste, lo que recomendó Casa, la reconfiguración y su veredicto, y cómo evolucionó la cobertura entre mediciones; las comparaciones dicen qué APs cambiaron). El análisis se hace **en tu navegador**: el fichero no se sube a ningún sitio (no hay servidor que lo reciba). La primera visita descarga el motor de análisis desde el mismo sitio (unos 7 MB por la red, luego queda en caché); puedes guardar el informe desde la página.

## Conviene saber

- Casa es una **estimación**, no una simulación de la casa: aprende de tus lecturas. La primera recomendación es la menos precisa.
- Planifica **un AP cada vez** y **una planta cada vez**.
- Todo se queda en el móvil; no se envía nada a ningún sitio. Mira la [política de privacidad](privacy-policy.md).

## Si algo no funciona

| Ves | Qué hacer |
|---|---|
| Casa está desactivado en el selector | Pon antes la escala del plano (menú ⋮ → Escala). |
| *No oigo esa red aquí* | Acércate al router y escanea otra vez. |
| Casa sigue pidiendo lecturas | Sitios fuera de la casa: pulsa *No puedo medir aquí* (la app también descarta lo que queda más allá en esa dirección) o dibuja los límites de la casa. |
| El resultado dice confianza **baja** | Toma más lecturas, sobre todo lejos del router y a ambos lados de las paredes; revisa la escala. |
| Los porcentajes parecen muy bajos | La zona gris puede incluir partes que no son tu casa: dibuja los límites. |
| APs ajenos dice que necesita radios | Mide una vez (los radios se proponen) o fíjalos con una pulsación larga en cada AP. |
| 6 GHz no sale en el resultado | El móvil no oyó una red de 6 GHz (o no puede escanearla). No se inventó nada. |
| Atrás no sale | Atrás cancela primero lo que está a medias (una calibración, una nota, una ruta a punto de empezar, una comparación); púlsalo otra vez. |
