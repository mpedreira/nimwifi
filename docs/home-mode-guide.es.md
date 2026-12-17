# Modo Casa — guía de uso

El modo Casa te ayuda a colocar los nodos de un mesh Wi-Fi en una casa. Marcas el router, mides donde la app
te pide y te recomienda **dónde poner el siguiente nodo**. Luego lo colocas, mides los mismos sitios otra vez
y la app te enseña **dónde ha mejorado la señal y dónde ha empeorado**. Versión en inglés:
[home-mode-guide.md](home-mode-guide.md). Cómo funciona por dentro: [home-mode.md](home-mode.md).

Necesitas una imagen del plano de la casa vista desde arriba, Android 11 o superior y el permiso de escaneo
Wi-Fi. Con un móvil que informe de **6 GHz**, la app planifica 5 y 6 GHz a la vez; sin él, 6 GHz se deja fuera
y la app lo dice.

## La primera vez en una planta

1. **Escala.** La app te la ofrece (puedes elegir *Más tarde*). Toca dos puntos de una distancia que conozcas:
   **cuanto más larga, mejor** (una pared entera, el ancho del piso). Una puerta es demasiado corta: un error
   pequeño se vuelve grande en toda la casa, y la app te avisa del error que podría causar. Después te dice
   cuánto mide el plano con esa escala (*«el plano mide 11,2 × 33,6 m»*): si no cuadra con tu casa, elige
   *Corregirla*. Sin escala todo funciona, pero las distancias son aproximadas y la pantalla lo dice.
2. **Cómo medir.** Elige **Casa** (guiado), **Análisis · puntos** o **Análisis · recorrido continuo**. Puedes
   cambiarlo cuando quieras desde el chip de abajo a la izquierda.
3. **Empezar.** Una confirmación te dice qué viene a continuación. Tiene *No volver a preguntar*; el mismo
   ajuste está en los ajustes de la guía (*Preguntar antes de empezar*).

## El pie de pantalla

Una frase te dice qué hacer ahora. Debajo, tres controles: el **chip de modo** (tócalo para cambiar de modo),
el **botón principal** del paso y **Deshacer**. *Escala*, *Nota*, *Mediciones…* y (en Casa) *Límites de la
casa…* están en el menú ⋮ de arriba.

## Medir en modo Casa

1. **El router.** Tócalo en el plano (o un nodo que ya esté en esta planta). Toca en otro sitio para moverlo
   mientras no esté escaneado. Ponte junto a él y pulsa **Escanear aquí**. La app aprende tu red de ese escaneo
   (te pregunta cuál es si no lo sabe, con la más probable primero) y qué radios son las del router, por banda.
2. **Lecturas.** La app muestra **un anillo destacado cada vez** («Lectura 3 de 10»). Ve hasta él y pulsa
   **Medir aquí**. En modo Casa un toque en el plano nunca mide, así que no puedes tomar una lectura falsa sin
   querer. Si el sitio está tapado (una estantería), **mantén pulsado el anillo y arrástralo**, o pulsa **No
   puedo medir aquí**: se descarta para siempre y se replanifica el resto. **Deshacer** quita la última lectura.
3. **Resultado.** Cuando hay suficientes lecturas, pulsa **Ver resultado**. Una zona verde en el plano marca
   dónde puede ir el siguiente nodo, con una estrella en el mejor sitio. El diálogo da, por banda, qué parte de
   la casa está cubierta ahora y con el nodo, y **cuánto se fía la app** (buena / media / baja). El área gris es
   lo que tomó por tu casa; si no es correcto, mira *Límites de la casa* más abajo. Si la casa ya está cubierta,
   dice que no hace falta otro nodo.
4. **Colocar el nodo.** Ponlo en la zona y pulsa **Ya lo coloqué**. La app empieza una **medición nueva con
   fecha** (llamada *Con el nodo nuevo*) y te devuelve todos tus puntos como pendientes, exactamente en los
   mismos sitios. El nodo nuevo empieza en el sitio recomendado: toca el plano para corregirlo, ponte junto a
   él y pulsa **Escanear aquí**.
5. **Comprobar.** Mide otra vez los mismos sitios, uno a uno. Cuando no quede ninguno, pulsa **Ver comparación**.

## La comparación

Se dibuja en el plano: **verde donde la señal mejoró, rojo donde empeoró**, atenuado lejos de los puntos
medidos (la app nunca inventa lo que no midió). Cada punto lleva escrito su cambio: `+9`, `−7`, `·` (igual),
`✕` (ya no se oye), así que nunca dependes solo del color. Toca un punto para leer sus dBm antes y después. El
chip elige la banda; **Detalle** da el texto completo: cobertura antes y después, mejor / igual / peor, si el
cambio medio es más que ruido, los peores puntos y qué nodo atiende ahora cada punto. Los cambios de menos de 5
dB cuentan como *igual*: dos escaneos de un mismo sitio ya difieren tanto por sí solos.

Compara **solo señal**. La velocidad hacia Internet depende de tu operador, del servidor y de la hora tanto
como del Wi-Fi, así que no se compara. Un nodo nuevo también puede hacer que un punto **empeore** (el móvil lo
prefiere a otro más fuerte pero más lejano): la app lo enseña, no lo esconde. Para que la comparación sea justa
usa el mismo móvil, las mismas redes y bandas, y una hora parecida.

## Límites de la casa (opcional)

No los necesitas: sin ellos la app toma por casa lo que has medido. Menú → **Límites de la casa…** te deja
dibujar el **contorno** (toca las esquinas y pulsa *Listo*), marcar una **parte que no es casa** (un patio de
luces, una escalera) o borrarlos. Dibújalos si el área gris del resultado no es correcta. Son de la planta, no
de una medición, así que se dibujan una sola vez.

## Mediciones con fecha

Menú → **Mediciones…** guarda la historia de un plano. *Nueva medición* (fecha, nombre opcional y una nota de
qué ha cambiado) puede copiar los puntos de la activa como pendientes, para medir **los mismos sitios**. Toca
una para hacerla la activa, compararla con la activa, renombrarla o eliminarla. **Evolución** enseña un **gráfico de líneas** (línea continua: puntos; discontinua: recorridos; una línea por banda, con un hueco donde no se oyó o no se hizo) y debajo las mismas cifras en texto, cada medición con su nombre y su nota. Cambiar de medición nunca pierde ninguna, ni siquiera si la app se cierra
a mitad.

## Un plano, tres formas de medir

En el mismo plano puedes usar **Casa**, **Análisis · puntos** y **Análisis · recorrido continuo**, en cualquier orden y mezclados. Todo va a la misma medición y al mismo export: los puntos y los recorridos juntos en el ESX y en el JSON de resultados, y el fichero propio del modo Casa (`wiprober-home.json`: los nodos con sus radios, la red, los límites, qué puntos son del modo Casa y qué recomendó la app) a su lado. Un escaneo junto a un nodo mide el propio AP, así que las herramientas de análisis lo dejan fuera de la cobertura de la casa.

## Exportar

*Exportar* funciona como siempre. Si la planta tiene varias mediciones, el zip lleva **una carpeta por
medición**, `<proyecto>-AAAAMMDDHHMM/`, cada una con su `.esx`, su `wiprober-performance.json` y su informe: un
proyecto de Ekahau no puede contener la misma planta dos veces, así que cada fecha es su propio fichero. Con
varias plantas, hay una carpeta por cada momento en que alguna planta recibió una medición nueva, y cada planta
enseña la medición que estaba en vigor entonces. [wifianalisys](https://github.com/mpedreira/wifianalisys)
lee el zip: su análisis normal usa la última medición y `--evolucion` enseña cómo evolucionó la cobertura.
Formato: [wiprober-performance.md](wiprober-performance.md).

## Conviene saber

- Es una **estimación**, no una simulación de la casa: aprende de tus lecturas. La primera recomendación es la
  menos precisa; con dos nodos puestos mejora.
- Planifica **un nodo cada vez** y **una planta cada vez**. En otra planta, marca un nodo que ya esté en ella.
- La recomendación mantiene un buen enlace con el nodo que ya está (un nodo inalámbrico con un enlace flojo
  empeora todo).
- Todo se queda en el móvil; no se envía a ningún sitio. Mira la [política de privacidad](privacy-policy.md).

## Si algo no funciona

| Ves | Qué hacer |
|---|---|
| *No oigo esa red aquí* | Acércate al nodo y vuelve a escanear. |
| El resultado dice confianza **baja** | Toma más lecturas, sobre todo lejos del router y a los dos lados de las paredes; revisa la escala. |
| Los porcentajes parecen muy bajos | El área gris puede incluir partes que no son tu casa: dibuja los límites. |
| 6 GHz no sale en el resultado | El móvil no oyó una red de 6 GHz (o no puede escanearla). No se inventó nada. |
| Un anillo está donde no puedes ir | Mantenlo pulsado y arrástralo, o *No puedo medir aquí*. |
