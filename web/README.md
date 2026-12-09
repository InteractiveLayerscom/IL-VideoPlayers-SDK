# Integrar la app web o de Smart TV

Copiá el directorio `web/` a la app e importá los módulos relativos, o instalá el paquete desde GitHub con una identidad que tenga acceso al repositorio. Fijá el commit de la versión que homologaste. El paquete distribuye módulos ES, una hoja de estilos y la tipografía de los paneles de compra ([Tipografía de los paneles](#tipografía-de-los-paneles)). Para motores de TV antiguos incluí el SDK en la compilación que transpila la app y verificá las APIs web en el modelo objetivo.

```sh
npm install git+https://github.com/InteractiveLayerscom/IL-VideoPlayers-SDK.git
```

La escena es un contenedor propio con posición relativa y tamaño de video. Los elementos de reproducción y los contenedores de publicidad se anclan al mismo rectángulo. Para pantalla completa, la app debe usar ese contenedor completo. Un reproductor externo que toma el control de toda la pantalla puede usar un plano de video diferente.

## Shaka

Con Shaka 5.3.5 en web, instalá el adaptador después de asociar el video y antes de cargar el stream. Shaka se encarga de dibujar la L y el súper. Con Shaka UI reutilizá los contenedores publicitarios de los controles. En una app sin Shaka UI agregá estos dos elementos.

```html
<div id="stage" style="position:relative;aspect-ratio:16/9">
  <video id="video" playsinline controls style="position:absolute;inset:0;width:100%;height:100%"></video>
  <div id="client" style="position:absolute;inset:0;pointer-events:none"></div>
  <div id="server" style="position:absolute;inset:0;pointer-events:none"></div>
</div>
```

```js
import { attachShaka } from '@interactivelayers/player-sdk';
import '@interactivelayers/player-sdk/player.css'; // Con un bundler. En HTML usar una etiqueta link.

const player = new shaka.Player();
const video = document.querySelector('#video');
await player.attach(video);
const sdk = attachShaka({
  player,
  clientContainer: document.querySelector('#client'),
  serverContainer: document.querySelector('#server'),
  // eventsUrl: playback.overlayEventsUrl,  // Para la entrega individual por sesión.
  // sessionId: playback.sessionId,
});
await player.load(playback.manifestUrl);
await video.play();

// Al cambiar de canal, descargá primero los interstitials del medio anterior.
await player.unload();
sdk.destroy();
```

Para una señal de IL en el HLS, el adaptador lee las respuestas de manifiesto del propio Shaka, convierte el PDT a segundos del medio y llama a `addCustomInterstitial()`. Para decisiones individuales, pasale `eventsUrl` y la identidad de sesión de tu backend. Si la plataforma usa reproducción HLS nativa y Shaka no observa la variante, usá el endpoint o pasá el texto de la variante a `sdk.updateManifest(text)` y un reloj `programTime` verificado.

También podés reproducir el archivo generado `shaka-native.m3u8` con el soporte nativo de Shaka. La configuración de contenedores y los interstitials HLS deben estar activos. En esa ruta el propio parser entiende `X-OVERLAY-ID`, `X-DEPTH` y `X-SQUEEZECURRENT`. En esa vía, Shaka administra el ciclo de vida y la medición que se haya señalizado. Las reglas de impresión del SDK se aplican a sus propias oportunidades de IL. Verificá que el origen acepte los parámetros de sesión que Shaka agrega al URL del recurso. [Guía oficial de anuncios con Shaka](https://shaka-project.github.io/shaka-player-release/docs/api/tutorial-ad_monetization.html) · [Código del parser](https://shaka-project.github.io/shaka-player-release/docs/api/lib_ads_hls_interstitial_parser.js.html)

## Video.js

```js
import { attachVideoJs } from '@interactivelayers/player-sdk';
const sdk = attachVideoJs({
  player: videojsPlayer,
  stage: document.querySelector('#stage'), // Padre externo de videojsPlayer.el().
  playlistUrl: playback.selectedMediaPlaylistUrl,
});
```

Integralo después de `player.ready()` con la tecnología HTML5 inicializada. El adaptador usa el reloj de VHS cuando está disponible mediante `convertToProgramTime`, o el PDT del elemento nativo. En una versión que no exponga esos datos, la app debe proveer `programTime()` con el instante UTC que está reproduciendo. En LG webOS probá la combinación concreta de versión de Video.js, modo de video y modelo de televisor. [Reloj de Video.js HTTP Streaming](https://github.com/videojs/http-streaming/blob/main/docs/program-time-from-player-time.md) · [Streaming en webOS](https://webostv.developer.lge.com/develop/specifications/streaming-protocol-drm)

## HTML5

```js
import { attachHtmlVideo } from '@interactivelayers/player-sdk';
const sdk = attachHtmlVideo({ video, stage, eventsUrl: playback.overlayEventsUrl,
  sessionId: playback.sessionId, programTime: readVideoProgramTime });
```

`readVideoProgramTime()` devuelve milisegundos Unix del video que se está mostrando o `null`. En un motor que exponga un `video.getStartDate()` válido se puede omitir el callback. Para leer el HLS en el cliente, pasá `playlistUrl` con la variante de la sesión o llamá a `sdk.updateManifest(text)` en el loader que ya usa el publisher.

## Cues desde JavaScript

Si la app ya tiene el cue, pasalo directamente. `sdk.addCue(cue, hooks)` devuelve `true` si el cue es válido y lo reemplaza si ya existe uno con ese `id`. `sdk.removeCue(id)` lo quita y lo oculta si está en pantalla. Estos cues sobreviven a las actualizaciones de `eventsUrl` y del manifiesto, funcionan sin ninguna de esas fuentes y tienen prioridad cuando coinciden con otro cue. Siguen las mismas reglas de presentación y de cortes.

```js
const sdk = attachHtmlVideo({ video, stage, timeline: 'media' });
sdk.addCue(
  { id: 'promo-1', format: 'super', start: 5000, end: 15000,
    imageUrl: 'https://cdn.example/promo.png', clickUrl: 'https://brand.example/' },
  { onVisible: cue => report(cue), onHidden: cue => {}, onClick: cue => {} },
);
sdk.removeCue('promo-1');
```

`onVisible(cue)` se llama una sola vez por `id` y, cuando está presente, reemplaza al `onVisible` de la sesión y a la solicitud automática de `impressionUrl` para ese cue. `onHidden(cue)` se llama cada vez que el cue deja de presentarse. Con `timeline: 'media'` en `attachHtmlVideo` o `attachVideoJs`, el reloj es la posición del video en milisegundos y `start`/`end` se cuentan desde su inicio; un `programTime` explícito sigue teniendo prioridad.

## Anuncios desde un plan

El backend de Interactive Layers calcula un plan de anuncios por video. Con ese plan, el módulo opcional `@interactivelayers/player-sdk/ads` pide los gráficos de escena a Google Ad Manager desde el navegador y los dibuja con `addCue`. La entrada principal del SDK no lo importa: sin plan no se carga ni se ejecuta código de servidor de anuncios.

```js
import { attachHtmlVideo } from '@interactivelayers/player-sdk';
import { attachAds } from '@interactivelayers/player-sdk/ads';

const session = attachHtmlVideo({ video, stage, timeline: 'media' });
const ads = attachAds({ session, video, plan, pageUrl, fetchImpl, onEvent });
// Al cerrar el reproductor:
ads.destroy();
```

Para video bajo demanda la sesión debe usar `timeline: 'media'`, porque las ventanas del plan se cuentan en milisegundos desde el inicio del video. `pageUrl` reemplaza a `plan.page_url`; `fetchImpl` es `globalThis.fetch` por defecto. `onEvent({ type, format, window })` es opcional y recibe `request`, `fill`, `no_fill`, `error`, `impression` y `click` para diagnóstico. Un plan ausente, inválido o vencido (`expires_at`) deja el módulo inactivo sin lanzar errores.

Qué hace:

- Sirve el súper (`super`) y la L (`l_shape`, que se dibuja con el formato `l`) cuando `plan.scenes.graphics` tiene un tag de `https://pubads.g.doubleclick.net/gampad/ads` para ese formato, y alterna los formatos que puede servir según los gráficos ya mostrados.
- Decide en cada momento, a partir de la posición del video, si una ventana es utilizable: la acorta a `max_seconds`, la aleja `cut_clearance_seconds` de cada corte, la descarta si queda por debajo de `min_seconds`, deja 30 segundos entre inicios y `gap_after_seconds` tras el gráfico anterior, y respeta `max_per_video`. Cada ventana se intenta una sola vez por sesión, aunque el espectador vuelva atrás.
- No pide nada al servidor de anuncios (gráficos ni overlay) antes de que el espectador empiece la reproducción; después, una pausa no corta una solicitud en curso y buscar en pausa puede preparar la ventana siguiente. Un video que ya se reprodujo (`video.played` no está vacío) cuenta como iniciado al llamar a `attachAds`; una posición de reanudación sin reproducción no cuenta, y un anuncio que IMA reproduce en el mismo `<video>` tampoco.
- Pide el tag unos 4 segundos antes de la ventana (o en el acto si el espectador entra en ella con tiempo suficiente), con la segmentación de la ventana en `cust_params`, un `correlator` nuevo y `url`/`description_url`. Hace una sola solicitud por ventana, sin cookies, sin redirecciones y con 4 segundos de límite.
- Acepta sólo un anuncio InLine con una imagen PNG o JPEG estática por HTTPS cuya proporción coincida con el formato (20:3 o 16:9). Rechaza wrappers, anuncios lineales y recursos HTML o iframe.
- Envía las URL de `Impression` y `creativeView` una vez cuando el gráfico es visible y las de seguimiento de clic al hacer clic. Quita el cue al terminar la ventana o con `destroy()`.

- Acepta un plan con cortes y sin `scenes` (sólo cortes de video).

### Cortes de video

`ads.cuts` es la lista de cortes del plan en orden, `[{ id, at, position, tagUrl, requests: [{ provider, tagUrl }] }]`. `requests` son las solicitudes del corte en el orden en que se piden (hasta 3): `provider` es `gam` (tags de `https://pubads.g.doubleclick.net/gampad/ads`) o `iadserver` (tags de `https://ads.iadserver.com/gampad/ads`); el módulo descarta cualquier otro proveedor u host, y un corte sin solicitudes válidas. `tagUrl` es siempre el de la primera solicitud, así que ya no es necesariamente de Google Ad Manager. Los tags de GAM llevan `url` y `description_url` con la URL de la página; los de iADServer llevan `sid`, el identificador de la vista. Ninguno lleva `correlator`. Un plan anterior, sin `requests`, da una sola solicitud `gam` por corte. Los gráficos de escena siguen aceptando sólo tags de GAM.

`ads.vmap()` devuelve un VMAP 1.0 con un `AdBreak` lineal por corte (`timeOffset="start"` para el segundo 0) y un `correlator` nuevo en cada llamada. Usa sólo la primera solicitud de cada corte: **no tiene respaldo** si esa solicitud vuelve vacía. Sin cortes, o con un plan inválido, `cuts` es `[]` y `vmap()` es un VMAP vacío válido.

`sessionId` (opcional) es el identificador de la vista que se manda a iADServer como `sid`. Si no lo pasás, el módulo genera uno al azar en cada `attachAds` y lo guarda sólo en memoria. Si no lo pasás y el plan trae `commerce.session`, el módulo usa ese valor en lugar de uno al azar ([Producto con botón Comprar en la escena](#producto-con-botón-comprar-en-la-escena)). Un `sessionId` del host siempre se respeta.

Hay tres maneras de usarlos:

1. **Tu propio reproductor de anuncios**: programá los cortes con `ads.cuts` y recorré las `requests` de cada uno como se explica en [Players de terceros](#players-de-terceros).
2. **Tu propio IMA**: pasá `ads.vmap()` como `adsResponse` de tu `AdsRequest` (sólo la primera solicitud de cada corte).
3. **El reproductor del módulo**: con `linear: 'ima'` y un `adContainer` (el elemento sobre el video donde IMA dibuja), el módulo carga `ima3.js` una sola vez, pide el VMAP y deja que IMA programe los cortes. Llamá a `ads.start()` dentro del gesto de reproducción del espectador. Durante un corte pausa el video y llama `session.setLinearAd(true)`; al terminar, o ante un error o un corte vacío, vuelve a `false` y reanuda el contenido. `onEvent({ type, cut })` recibe `break_start`, `break_end` y `break_error`.

Cuando algún corte tiene más de una solicitud, el módulo programa él mismo los cortes en lugar de usar el VMAP: no pide nada antes de `start()`, pide el preroll en `start()` y cada midroll unos 8 segundos antes. Pregunta a la primera solicitud y, si vuelve vacía, falla o no responde en 5 segundos, pasa a la siguiente; el contenido se reanuda cuando un anuncio se reproduce o cuando se acaba la lista. Cada corte emite `break_start` una sola vez y después `break_end` o `break_error`; `break_error` significa que fallaron todas las solicitudes. Si todas vuelven vacías antes del corte, el contenido nunca se pausa: `break_error` puede llegar sin `break_start` y antes del momento del corte, igual que con una sola solicitud cuando el corte vuelve vacío mientras se prepara. Mientras se piden las solicitudes del preroll, el módulo retiene el contenido él mismo: si el video ya se está reproduciendo, o empieza a reproducirse (por ejemplo con `ads.start(); video.play();`), lo pausa y lo reanuda cuando el preroll termina o falla; si nunca lo reprodujiste, o el espectador lo pausó mientras tanto, no lo reanuda. Si `destroy()` llega durante esa retención, devuelve el contenido reanudándolo, sin eventos. Un anuncio que IMA ya está empezando conserva sus 5 segundos aunque se cumplan los 8 de retención. Como esa reanudación ocurre fuera del gesto del espectador, si el navegador rechaza `play()` el módulo emite `{ type: 'resume_blocked', cut }`: mostrá tu control de reproducción. Al entrar con el video ya avanzado, los cortes que quedaron atrás no se piden; un corte que el espectador cruza buscando durante la reproducción sí (sólo el último cruzado). Si un corte no empieza tras 2 segundos de contenido después de su momento, o el contenido queda pausado 8 segundos sin anuncio, se emite `break_error` y el contenido sigue. Para diagnóstico, `onEvent` recibe además `{ type: 'break_request', cut, provider, attempt }` por cada intento y `{ type: 'break_no_fill', cut, provider, attempt }` cuando uno vuelve vacío o falla (`attempt` empieza en 1).

```js
const ads = attachAds({ session, video, plan, linear: 'ima', adContainer });
playButton.addEventListener('click', () => { ads.start(); video.play(); });
```

La página que aloja el reproductor debe servirse por https: IMA pide sus propios marcos con el esquema de la página. Con reglas de anuncios (VMAP), un corte que IMA no puede pedir o que vuelve vacío (`AD_BREAK_FETCH_ERROR`, o un `LOG` con `adError`) emite `break_error` con su corte una sola vez. Si el evento no trae el anuncio, el corte es el preroll mientras el contenido no empezó; si no, el último corte ya vencido, o el próximo, entre los posteriores al último corte que empezó o falló (IMA pide cada corte unos segundos antes).

Llamá a `attachAds` antes del gesto de reproducción del espectador, para que `start()` pueda inicializar IMA dentro de ese gesto. Si IMA llega cuando el video ya pasó su primer segundo, se salta el preroll (los midrolls se mantienen); si `ima3.js` no cargó 8 segundos después de `start()`, el módulo renuncia a IMA en esa reproducción (`break_error`) y el contenido sigue. Un corte que no termina en 120 segundos se trata como error y el contenido se reanuda.

Sin `linear: 'ima'` no se carga nada de IMA y `start()` no hace nada. Si programás tus propios cortes, `ads.setBreaks([segundos])` le dice al módulo dónde están: desde ese momento esas posiciones reemplazan a `plan.cuts` para `cut_clearance_seconds`. Mientras tu reproductor de anuncios pasa un corte, llamá a `ads.setBreakActive(true)` (y `false` al terminar): el overlay se oculta y no empieza ninguna solicitud de gráficos, igual que durante un corte de IMA. Para que además aparezca **Comprar** durante tus anuncios usá los avisos de [Cortes que reproduce tu app](#cortes-que-reproduce-tu-app-api-por-corte).

### Cortes que reproduce tu app (API por corte)

Si tu backend pide cada corte a la API por corte de IL (`POST /v1/vod/playbacks` con `"graphics": true`, `GET …/plan`, `POST …/opportunities/{id}/request`) y tu propio reproductor de anuncios lo pasa, el plan de esa reproducción es un *plan de host*: `cuts: []`. Con él el módulo no pide ni reproduce ningún anuncio de video; sólo dibuja los gráficos de escena y el botón **Comprar**. Para eso tu app le avisa lo que pasa:

```js
const ads = attachAds({ session, video, stage, plan: hostPlan, planOrigin: 'https://console.example' });
ads.setBreaks([0, 58, 178]);                // dónde van a ir tus cortes (despeje cut_clearance_seconds)
// Empieza el corte en el segundo 58 del contenido:
ads.breakStarted(58);
// Empieza cada anuncio del corte: el tag que pediste y lo que IMA expone del anuncio...
ads.setBreakAd({ tagUrl: answer.ad_tag_url, adId: ad.getAdId(), creativeId: ad.getCreativeId() });
// ...o el VAST inline (final) del anuncio que suena, no el de un wrapper (sin IMA): ads.setBreakAd({ tagUrl: answer.ad_tag_url, vastXml });
ads.clearBreakAd();                          // terminó, se saltó o falló ese anuncio
ads.breakEnded();                            // vuelve el contenido
```

- **Despeje alrededor de tus cortes (obligación de la app)**: las ventanas de un plan de host son las ventanas normales del proyecto, despejadas sólo de los cortes que IL mismo pondría, no de los que reproduce tu app. El módulo aplica `scenes.pacing.cut_clearance_seconds` (y el de `commerce.pacing` al producto) alrededor de las posiciones que le avisás con `setBreaks` y `breakStarted`; sin avisos no hay despeje. Avisá las posiciones con `setBreaks` antes de reproducir.
- `breakStarted(at)` (segundos de contenido; `0` para el preroll): mientras dura no se dibuja nada de IL sobre el corte salvo **Comprar**, no empieza ninguna solicitud de gráficos ni de producto de escena, la sesión pasa a modo anuncio (`setLinearAd(true)`) y un producto que el espectador tenía abierto de antes se cierra, igual que en los cortes del propio módulo. El pacing y las reglas de impresión no cambian.
- `setBreakAd({ at?, tagUrl, adId, creativeId })` o `setBreakAd({ at?, tagUrl, vastXml })`: si el `Ad@id` del VAST es `il-shop-<preroll|midroll>-<43 caracteres>` (la posición tiene que coincidir: `preroll` sólo en el segundo 0), el `tagUrl` es de `https://ads.iadserver.com/gampad/ads` y trae `tag`, y el plan tiene `commerce.break_url`, el módulo pide la tarjeta a IL con `cut=at-<ms>` (milisegundos enteros del corte, `at-58000`; `at-0` para el preroll), `tag`, `creative`, `delivery` y `locale`, y dibuja **Comprar** mientras dura ese anuncio. Un anuncio sin ese `Ad@id` (por ejemplo de GAM) no consulta nada. La impresión del anuncio es la del propio VAST; el módulo sólo envía `commerce.viewUrl` al abrir la tarjeta. `vastXml` tiene que ser el VAST inline (final) del anuncio que está sonando: el `Ad@id` de un wrapper nunca trae `il-shop-…`; si el documento trae los dos, se usa el `<Ad>` con `<InLine>`. Con `at` y sin un corte abierto, el corte empieza ahí; con un corte abierto, `at` se ignora y el anuncio pertenece a ese corte.
- `clearBreakAd()` quita la tarjeta del anuncio que terminó. `breakEnded()` termina el corte; el panel que el espectador abrió queda hasta que lo cierre (reanudar el contenido es de tu app).
- `cut=at-<ms>` usa la posición redondeada al milisegundo más cercano. Una posición negativa o no finita no hace nada y emite `{ type: 'break_refused', reason: 'position' }`.
- **Red de seguridad**: si `breakEnded()` no llega en 120 s (el mismo límite que los cortes del propio módulo), el módulo da el corte por terminado, emite `{ type: 'break_error', cut: 'at-<ms>' }` y vuelve a dibujar gráficos. No reemplaza tu aviso.
- El módulo no es dueño de tu reproductor durante un corte de host: `destroy()`, el vencimiento del plan o `replacePlan` en ese momento sólo limpian el estado y el DOM del módulo; nunca hacen seek, pausa, play, reapertura ni cambio de tamaño (en AVPlay, ningún `close`/`open`/`prepare`).
- Si pasaste un `sessionId` propio distinto de `commerce.session` y el plan trae `break_url`, no puede haber **Comprar** en los cortes (la concesión de IL nombra esa sesión): el módulo lo dice una vez con `{ type: 'buy_unavailable', reason: 'session' }`. Un plan de host sin `break_url` (la reproducción no se creó con `graphics: true` o no recorre pasos ordenados) simplemente no tiene **Comprar** en los cortes, sin evento.
- **Obligación de la app**: el módulo no puede saber que hay un anuncio en pantalla si la app no lo avisa. Sin `breakStarted`, los gráficos de escena salen por tiempo de contenido aunque tu reproductor esté pasando un anuncio, y nunca aparece **Comprar** en los cortes. Avisá siempre el comienzo y el final de cada corte y de cada anuncio.
- `commerce.url` y `break_url` deben estar en el origen del plan: pasá `planOrigin` (el origen de la consola de IL) cuando el plan lo obtuvo tu backend. El `sid` de los tags estables de iADServer ya es `commerce.session`; no lo cambies ni pases `sessionId`.

`examples/api-relay.mjs` es un backend de ejemplo para esta API (la clave vive sólo en su entorno) y `examples/tizen/` lo usa desde una app de Samsung. **Es sólo un ejemplo: nunca lo despliegues.** En modo real le da el poder de tu `IL_API_KEY` a cualquiera que lo alcance (responde con CORS `*`); por eso escucha en `127.0.0.1` salvo que pases `--host`.

**Cambio de comportamiento para páginas que ya llaman a `setBreaks`** (ILPlayer incluido): `setBreaks` ahora registra las posiciones aunque el plan no tenga `scenes`, y `cut_clearance_seconds` (de `commerce.pacing`) también aleja de esos cortes las ventanas del producto de escena, no sólo las de los gráficos.

### Plan para apps empaquetadas (Samsung Tizen)

Una app empaquetada (Samsung Tizen, y en general cualquier cliente sin una página https propia) no manda un `Origin` utilizable, así que no puede usar la ruta de páginas. Usa la ruta de apps, `GET /il-player/app-plan?project=…&asset=…&app=<plataforma>:<id>`, sin cookies y sin CORS:

```js
import { attachAppAds, planUrl } from '@interactivelayers/player-sdk/ads';

planUrl({ origin: 'https://console.example', project, asset, app: 'tizen:AbCdEfGhIj.MiApp' });
// https://console.example/il-player/app-plan?project=…&asset=…&app=tizen%3AAbCdEfGhIj.MiApp
const ads = await attachAppAds({ origin: 'https://console.example', project, asset, app: 'tizen:AbCdEfGhIj.MiApp',
  session, video, stage, onEvent });
```

- `app` es `<plataforma>:<id>` y **tiene que estar registrado en la consola** del proyecto (`tizen:<id de aplicación>`, que en Tizen da `tizen.application.getCurrentApplication().appInfo.id`; también `android:`, `apple:` y `roku:`). `planUrl` rechaza un valor con otra forma. Sin `app`, `planUrl` sigue dando la ruta de páginas (`/il-player/ad-plan`) como antes.
- `loadAppPlan({ origin, project, asset, app, timeoutMs = 4000 })` devuelve el plan o `null`, y `attachAppAds` lo carga y llama a `attachAds`. Sin plan, el contenido se reproduce sin anuncios y `onEvent` recibe `{ type: 'plan_unavailable', app, status, reason }`, con el `app` exacto que se mandó (o se habría mandado), `status` numérico (0 sin respuesta) y `reason`: `http_204` (no hay plan ahora, o se alcanzó un límite; la próxima vista vuelve a preguntar, el módulo no reintenta), `http_404` (proyecto, video o app desconocidos: la respuesta es idéntica, así que revisá primero el `app`), otro `http_<status>`, `timeout`, `network`, `invalid` (un cuerpo que no es un plan aceptable), `app_id` (un id rechazado localmente, sin pedido) o `request` (origen, proyecto o video con los que no se arma la URL). Nunca se retiene el contenido esperando el plan. Ningún evento lleva la URL del plan, `renew` ni la concesión (`grant`) de `commerce.url`/`break_url`.
- `loadPlan(url, { onEvent, timeoutMs })` acepta ahora `version: 2` con las mismas reglas que `attachAds` (ver [Native GAM brief plans](#native-gam-brief-plans-version-2)), **también en la ruta de páginas**: una página que antes recibía `null` ahora adjunta el plan, sin renovación salvo que use `keepPlanRenewed`, y se detiene limpiamente al vencer con `plan_expired`.
- **Renovación**: con un plan `version: 2`, `attachAppAds` vuelve a pedir el plan 20 s antes de `expires_at` (y si falla, a los 12 s y a los 5 s; `plan_renew_failed { reason }` una sola vez, después del último intento). Nunca hay dos pedidos en curso: cada intento sale cuando llegó la respuesta del anterior, y uno cuyo momento ya pasó sale enseguida mientras el plan no haya vencido. `plan_renew_failed` sólo sale antes del vencimiento, cuando falló el último intento útil; desde el vencimiento el único evento es `plan_expired` y una respuesta que llega después de él o de `destroy()` se ignora sin evento, y cada renovación adoptada reinicia el ciclo con el plan nuevo con `&renew=<grant>` (el parámetro `grant` de `commerce.url` del plan actual), que conserva la misma `commerce.session`, y lo cambia en el lugar con `ads.replacePlan(plan)`. Lo ya mostrado, intentado y resuelto, el pacing, la sesión de comercio y lo que está en pantalla siguen: nada se repite ni se cuenta dos veces. Cada renovación adoptada emite `{ type: 'plan_renewed', version }`. Una respuesta `version: 1` a la renovación se adopta y termina las renovaciones; un `version: 2` que el host pasa con `replacePlan` sobre un plan `version: 1` las empieza. Todo lo que sale del plan (cortes, ventanas, formatos, URL de comercio, vencimiento) se reconstruye en el cambio; sólo se conserva el estado de la vista. La forma de reproducir los cortes (reglas de IMA o la secuencia propia del módulo) queda la elegida al adjuntar. Si la renovación falla, `onEvent` recibe `plan_renew_failed` y el plan vence normalmente (`plan_expired`).
- **Identidad de la app en Google Ad Manager**: un plan de la ruta de apps no trae `page_url`, así que los pedidos de GAM no llevan página. Google pide `msid` (id de tienda) y `an` (nombre legible de la app) en las llamadas VAST directas desde TV conectada ([VAST ad tag URL parameters](https://support.google.com/admanager/answer/10678356), [Connected TV](https://support.google.com/admanager/answer/15788066)). Pasalos con `appParams: { msid, an }` en `attachAppAds` o `attachAvPlayAppAds` (el módulo los ignora en un plan que no vino de la ruta de apps): se agregan a los pedidos de gráficos y a los cortes de GAM cuando el tag no los trae (nunca a iADServer). El módulo no los deduce: la documentación no indica qué id de tienda corresponde a una app de Samsung, así que el valor es responsabilidad de quien publica la app. La ruta de páginas no cambia. Un host que obtiene el plan por su cuenta llama a `ads.replacePlan(nuevo)` él mismo: devuelve `false` (y no cambia nada) si no es un `version: 2` válido del mismo video y versión.

### Overlay de display de 300×250

Cuando `plan.scenes.formats` incluye `overlay_300x250` y el plan trae `scenes.overlay.ad_unit` (una ruta de GAM que empieza con `/` y el código numérico de la red), el overlay entra en la misma rotación y pacing que el súper y la L. **Necesita `stage`**: el módulo crea dentro un contenedor de 300×250 sobre el video, a la derecha y por encima de los controles (12 px del borde derecho, 58 px del inferior). Sin `stage`, o con uno menor de 640×360, no se sirve.

```js
const ads = attachAds({ session, video, plan, stage });
```

Carga `gpt.js` una sola vez (sólo en este caso) y hace todas las llamadas a GPT por `googletag.cmd`. Si la página todavía no activó GPT, el módulo usa `googletag.setConfig({ disableInitialLoad: true })` (o `disableInitialLoad()` en un GPT sin `setConfig`), fija `page_url` y activa los servicios; si la página ya lo había activado (`googletag.pubadsReady`), no toca esa configuración global. Define un slot de 300×250 con `slot.setConfig({ targeting })` y la segmentación de la ventana más `il_format=overlay_300x250` y lo pide una sola vez unos 4 segundos antes de la ventana. Muestra el contenedor sólo cuando `slotRenderEnded` indica que no está vacío y sólo durante la parte utilizable de la ventana; un slot vacío cuenta como sin relleno. Al terminar la ventana, o con `destroy()`, lo oculta y destruye el slot. Nunca se ve durante un corte de video (de `linear: 'ima'` o señalado con `setBreakActive(true)`). El tamaño de `stage` se mide cuando toca pedir la ventana. `onEvent` recibe `request`, `fill`, `no_fill`, `error` e `impression` (`impressionViewable` de GPT) con `format: 'overlay_300x250'`. Mientras el overlay ocupa su ventana no se pide otro formato.

### Players de terceros

Un player propio del publisher no recibe el plan dentro de la página: lo pide al backend de Interactive Layers.

```js
import { loadPlan, planUrl } from '@interactivelayers/player-sdk/ads';

const plan = await loadPlan(planUrl({ origin: 'https://console.interactivelayers.com', project, asset }));
```

`planUrl` arma `<origin>/il-player/ad-plan?project=…&asset=…` (el origen debe ser `https:`; si no, lanza `TypeError`, igual que con un `project` o `asset` vacío). `loadPlan` nunca lanza: acepta una URL absoluta `https:` o una relativa, que resuelve contra la página (sin página, una relativa devuelve `null`); hace un solo `GET` sin cookies ni redirecciones y devuelve el plan, o `null`. El endpoint sólo responde a los dominios verificados del proyecto. `null` significa «reproducí sin anuncios esta vez»: sin plan todavía (el backend lo prepara en segundo plano), error de red o respuesta inválida. El navegador puede cachear la respuesta unos minutos. `loadPlan(url, { fetchImpl, signal })` acepta un `AbortSignal`.

**HTML5 `<video>`.** El SDK reproduce los gráficos y el módulo pide los cortes a IMA.

```js
const session = attachHtmlVideo({ video, stage, timeline: 'media' });
const ads = attachAds({ session, video, stage, plan, linear: 'ima', adContainer });
playButton.addEventListener('click', () => { ads.start(); video.play(); });
```

Llamá a `ads.start()` dentro del gesto de reproducción del espectador. Con `plan` en `null`, `attachAds` queda inactivo y el video se reproduce sin anuncios.

**Un player con su propia integración de anuncios** (el ad manager de Shaka Player, o Video.js con un plugin de IMA). El player dibuja y mide sus cortes; el SDK sólo agrega los gráficos y el overlay. Adjuntá el adaptador del SDK con `timeline: 'media'` y llamá a `attachAds` sin `linear`, para que el módulo no cargue IMA. Entregale al player sus cortes: `ads.vmap()` es el VMAP que su IMA toma como respuesta de anuncios, o recorré `ads.cuts` y programá cada `tagUrl` con la API de anuncios del propio player. Cuando un corte empieza y cuando termina, llamá a `ads.setBreakActive(true)` y `ads.setBreakActive(false)` desde los eventos de esa API, para que los gráficos y el overlay no aparezcan durante el corte.

```js
// Shaka Player con su ad manager: el SDK dibuja sobre el mismo <video> con el adaptador HTML5.
const session = attachHtmlVideo({ video, stage, timeline: 'media' });
const ads = attachAds({ session, video, stage, plan });
const vmap = ads.vmap(); // Pasalo a la API de anuncios del ad manager de Shaka.
// En los eventos de inicio y fin de corte de esa API:
//   ads.setBreakActive(true);  ...  ads.setBreakActive(false);
```

```js
// Video.js con un plugin de IMA.
const session = attachVideoJs({ player: videojsPlayer, stage, timeline: 'media' });
const ads = attachAds({ session, video: videojsPlayer.el().querySelector('video'), stage, plan });
const vmap = ads.vmap(); // Pasalo como respuesta de anuncios (adsResponse) de la solicitud de IMA.
// En los eventos de inicio y fin de corte del plugin:
//   ads.setBreakActive(true);  ...  ads.setBreakActive(false);
```

Cada llamada a `ads.vmap()` trae un `correlator` nuevo: pedilo una vez por reproducción. El VMAP lleva sólo la primera solicitud de cada corte y no tiene respaldo. Al cerrar el player, `ads.destroy()`.

**Un player que programa sus propios cortes** con `ads.cuts` recorre las `requests` de cada corte en orden:

1. Agregá un `correlator` nuevo al `tagUrl` en cada intento (también al repetir una solicitud) y esperá hasta 5 segundos.
2. Un VAST vacío, un error o el vencimiento del plazo pasan a la solicitud siguiente.
3. Pará en la primera que empieza a reproducirse; si se acaba la lista, seguí con el contenido.

Usá el mismo `sid` de iADServer durante toda la vista (pasá `sessionId` a `attachAds` si ya tenés un identificador propio). Retené la primera reproducción hasta que el preroll empiece o falle (`break_start` o `break_error` con el reproductor del módulo, que además retiene el contenido por su cuenta). `break_error` puede llegar sin `break_start` y antes del momento del corte.

Google Ad Manager aplica reglas a nivel de stream entre los cortes de una misma reproducción (topes de frecuencia, exclusiones): no reinicies el stream entre cortes. Llamá a `contentComplete` sólo al final real del contenido; el módulo hace lo mismo.

### Producto con botón Comprar en la escena

Cuando el plan trae `commerce` (`kind: "scene_product"`), el módulo pide a IL el producto de cada ventana y lo muestra con la misma ficha de compra que el feed de sesión ([Compra con Shopify](#compra-con-shopify)). Para activarlo, el host hace dos cosas:

```js
const session = attachHtmlVideo({ video, stage, timeline: 'media', commerce: { locale: 'es' } });
const ads = attachAds({ session, video, stage, plan, planOrigin: 'https://console.interactivelayers.com' });
```

- `commerce` en el adaptador (`attachHtmlVideo`, `attachVideoJs`, `attachShaka`): las mismas opciones de [Compra con Shopify](#compra-con-shopify) (`locale`, `tv`, `navigate`). Sin ellas la sesión no dibuja la ficha y el módulo no pide productos.
- `planOrigin` en `attachAds`: el origen del que el host obtuvo el plan, cuando no lo cargó con `loadPlan`. `commerce.url` tiene que estar en el origen del plan: el que usó `loadPlan` (el módulo lo recuerda), o bien el de la propia página o `planOrigin`. Si no, el módulo ignora `commerce` y sigue con el resto del plan. Un plan cargado con `loadPlan` no acepta otro origen aunque se pase `planOrigin`.
- `sessionId` no hace falta para el producto: la sesión viene en el permiso de `commerce.url`. Para los cortes, un `sessionId` del host sigue siendo el `sid` de los pedidos de iADServer, como siempre (sus topes de frecuencia por espectador). Sin él, el módulo usa `commerce.session` del plan en lugar de uno al azar, así iADServer cuenta cortes y productos en la misma sesión. Una `session` que no cumple `[A-Za-z0-9_.:-]{1,128}` no se usa.

Sin `plan.commerce`, o con un `kind` desconocido, nada cambia. Un plan sólo con `commerce` (sin `scenes` ni `cuts`) es válido.

Qué hace:

- Calcula las ventanas usables con `commerce.pacing` (igual que las de gráficos) y pide `commerce.url` con `window` y `locale` agregados `lead_ms` antes de cada una, o en el acto si un salto cae dentro de la ventana. `commerce.url` es opaca: ya trae el proyecto, el asset y un permiso firmado de corta duración que nombra la sesión, y el módulo sólo le agrega esas dos claves (con `?` o `&` según tenga o no consulta) sin leerla ni reescribirla. `locale` sale de `commerce.locale` del adaptador o del idioma del navegador (`es`, `en` o `pt-BR`). Sin cookies, sin redirecciones, `no-store` y con 6 segundos de límite. Un solo pedido por ventana y reproducción, sin reintentos, y uno a la vez.
- `200` es la tarjeta: el módulo la recorta a la ventana y la agrega con `session.addCue`. `204`, `429`, cualquier otro estado, una tarjeta inválida (sin `commerce`, de otra ventana) o el vencimiento del plazo no muestran nada y no vuelven a pedir esa ventana.
- `gap_after_seconds`, `max_per_video` y los 30 segundos entre inicios cuentan productos y gráficos juntos, incluidos los que se están pidiendo.
- En una ventana que también está en `scenes.windows`, el Súper o la L esperan la respuesta del producto: con `200` gana el producto y no se pide el gráfico; con `204`, `429` o un error la ventana queda libre para el gráfico. El overlay de 300×250 sigue sus propias reglas.
- La tarjeta se oculta durante cualquier corte (de IMA o `setBreakActive(true)`), cuando el contenido termina (`ended`) y al llegar a su `end`; vuelve, cerrada, si el corte termina antes. En pausa sigue en pantalla, cerrada o con el detalle abierto, y si el espectador tiene el detalle abierto cuando llega su `end`, la tarjeta se va pero el panel queda hasta que el espectador lo cierre (o empiece un corte): ver [Compra con Shopify](#compra-con-shopify). Con un reloj de contenido (inserción en servidor) sigue las mismas reglas que los gráficos: nunca sobre un anuncio y con la revisión por cuadro mientras está en pantalla.
- Mediciones: `impressionUrl` una sola vez, la primera vez que la tarjeta queda visible (aunque vuelva tras un corte, y aunque la página vuelva a llamar a `attachAds` y reciba la misma entrega: el módulo recuerda en la página los `id` ya medidos); `viewUrl` una vez al abrir el detalle (lo envía la ficha); el `POST` a `handoffUrl` con `{ variantId }` al tocar **Comprar** es la intención de compra. `onEvent` recibe `request`, `fill`, `no_fill`, `error`, `impression` y `click` con `format: 'scene_product'`.

**Comprar desde un player embebido.** En web, **Comprar** hace el `POST` y muestra **Continuar a Shopify**, un enlace que abre `continueUrl` en una pestaña nueva con el clic del espectador (los bloqueadores de ventanas emergentes no frenan un enlace que el espectador toca). El detalle siempre abre desde arriba, con el título a la vista; el foco va a la variante elegida o, si no entra en un panel bajo o todas están agotadas, a **Cerrar**, y las flechas siguen desde ahí. Después de **Comprar**, la variante y el botón dejan lugar a una línea con lo elegido y el precio, y el QR va al lado del enlace, así el enlace y el QR entero se ven sin desplazar desde 640 × 360; en un reproductor más chico la ficha se desplaza sola hasta el resultado (también el aviso de error), siempre con el enlace entero a la vista y el QR al lado o debajo hasta donde entre: en un teléfono, el enlace es la manera de comprar. Si la página corre dentro de un iframe, la ficha agrega además el QR de esa misma compra (`qrImageUrl`), porque un iframe con `sandbox` sin `allow-popups` no abre el enlace: el espectador termina la compra desde el celular. Para que el enlace funcione, el iframe del publisher debe permitir `allow-popups` y `allow-popups-to-escape-sandbox`. Con `commerce.navigate(url)` la app decide cómo abrir el destino. `continueUrl` y `qrImageUrl` se usan sólo si son HTTPS sin usuario ni contraseña: otro `continueUrl` muestra el aviso de error de la ficha y no abre nada, y otro `qrImageUrl` no se dibuja. En TV (`commerce: { tv: true }`) la compra es la de siempre: el QR. La página necesita `connect-src` para la ruta de IL y para `https://ads.iadserver.com`, e `img-src https:` para la tarjeta y el QR.

### Anuncios insertados en el stream (MediaTailor)

Con la entrega por inserción en el servidor, AWS Elemental MediaTailor cose los anuncios de video dentro del HLS y el player del publisher sólo dibuja los gráficos de escena con el SDK. En ese stream `video.currentTime` es tiempo de stream (contenido más anuncios), así que el módulo programa las escenas con un **reloj de contenido**: en cada momento responde los segundos de contenido que se están viendo, o `null` cuando hay un anuncio en pantalla o no se puede saber la posición.

El plan de un stream así llega con este campo y sin cortes:

```json
{
  "timeline": { "kind": "stitched", "pdt_origin": "2000-01-01T00:00:00.000Z", "breaks": [0, 312.5] },
  "cuts": []
}
```

- `kind`: `"stitched"`. Un `timeline` con otro valor deja el módulo inactivo, para no dibujar sobre anuncios que no sabe ubicar.
- `pdt_origin`: instante ISO 8601 del segundo 0 del contenido. El origen escribe `#EXT-X-PROGRAM-DATE-TIME` en **cada segmento de contenido** con `pdt_origin` más el inicio del segmento en el contenido (el segundo 12,5 es `2000-01-01T00:00:12.500Z`). MediaTailor conserva esas líneas en los segmentos de contenido de todas las variantes y no escribe ninguna en los de anuncio.
- `breaks` (opcional): segundos de contenido donde MediaTailor inserta cada corte (el preroll es `0`). Sólo se usan para `cut_clearance_seconds`; el módulo no pide nada con ellos. Sin `breaks`, la distancia a los cortes depende sólo de la detección del anuncio en pantalla: el gráfico se oculta al empezar el anuncio, pero puede verse hasta el último segundo de contenido antes del corte.

Con un plan `stitched` el módulo nunca pide ni programa cortes de video: `ads.cuts` es `[]`, `ads.vmap()` es un VMAP vacío y no se carga IMA aunque el host pase `linear: 'ima'` o el plan traiga `cuts` por error. Sin `clock`, ese plan deja el módulo inactivo, porque la posición del video no es tiempo de contenido. La sesión tiene que dibujar con el mismo reloj (`programTime: clock.programTime`): si se creó con otro (por ejemplo con `timeline: 'media'`), el módulo no dibuja nada y emite una sola vez `onEvent({ type: 'clock_mismatch' })`.

```js
import Hls from 'hls.js';
import { attachHtmlVideo } from '@interactivelayers/player-sdk';
import { attachAds, hlsContentClock } from '@interactivelayers/player-sdk/ads';

const hls = new Hls();
hls.attachMedia(video);
hls.loadSource(playback.mediaTailorUrl);
const clock = hlsContentClock({ hls, video, plan });
// La sesión usa el mismo reloj: sus cues se cuentan en milisegundos de contenido y no se ven durante un anuncio.
const session = attachHtmlVideo({ video, stage, programTime: clock.programTime });
const ads = attachAds({ session, video, stage, plan, clock });
// Al cerrar: ads.destroy(); session.destroy(); clock.destroy(); hls.destroy();
```

`hlsContentClock({ hls, video, plan })` lee el fragmento de hls.js que contiene `video.currentTime` en la lista de la variante actual (o la última recibida con `LEVEL_LOADED`/`LEVEL_UPDATED`), y calcula `rawProgramDateTime − pdt_origin + (currentTime − frag.start)`. Un fragmento sin `rawProgramDateTime` es un anuncio. No usa `frag.programDateTime` ni `hls.playingDate`, porque hls.js los extrapola a través de los anuncios. Como lee la posición en el momento, funciona en los primeros cuadros, después de buscar hacia adelante o hacia atrás y en pausa; `FRAG_CHANGED` sólo hace que el módulo vuelva a revisar en el acto. Después de un anuncio, los primeros 0,25 segundos de contenido cuentan como anuncio, porque el inicio del fragmento en hls.js puede diferir unos 0,1 segundos de la imagen; antes de un anuncio el margen es de 0,5 segundos. Ambos márgenes se multiplican por `video.playbackRate` cuando es mayor que 1, para que equivalgan al mismo tiempo real. Lanza `TypeError` sin `hls`, `video` o un plan `stitched` con `pdt_origin` válido.

Durante un anuncio no empieza ningún gráfico ni ninguna solicitud, y el que está en pantalla se quita de la sesión en el acto (el overlay se oculta). Mientras el módulo tiene algo en pantalla revisa el reloj en cada cuadro (`requestVideoFrameCallback` cuando el navegador lo ofrece y el video se reproduce, si no `requestAnimationFrame`), no sólo con los eventos del video; en esa misma revisión también termina a tiempo la ventana que llegó a su fin. Sin reloj de contenido (el camino de siempre, ILPlayer incluido) el fin de la ventana sigue dependiendo de los eventos del video y del intervalo de la sesión, y puede pasarse unos 0,25 s. Como el reloj de contenido no avanza durante el anuncio, el gráfico no suma ese tiempo: al volver el contenido reaparece si su ventana sigue abierta y termina en el mismo segundo de contenido que antes. La impresión se envía una sola vez por gráfico y el pacing usa las ventanas en tiempo de contenido. Un gráfico que llega mientras pasa un anuncio espera al contenido.

Con otro player, el reloj cambia y el resto queda igual (la sesión y `attachAds` usan `clock.programTime`):

```js
import { shakaContentClock, videoJsContentClock, nativeHlsContentClock } from '@interactivelayers/player-sdk/ads';

// Shaka: después de attach y antes de load. Con un stream cosido se dibuja con attachHtmlVideo, no con attachShaka
// (que ubica los gráficos como intersticiales en tiempo de stream).
await player.attach(video);
const clock = shakaContentClock({ player, plan });
await player.load(playback.mediaTailorUrl);

// Video.js con VHS.
const clock = videoJsContentClock({ player: vjs, plan });
const session = attachVideoJs({ player: vjs, stage, programTime: clock.programTime });
const ads = attachAds({ session, video: vjs.tech({ IWillNotUseThisInPlugins: true }).el(), stage, plan, clock });

// Safari con HLS nativo: sólo con la sesión explícita de MediaTailor.
const clock = nativeHlsContentClock({ video, plan, playlistUrl: session.manifestUrl }); // lanza sin aws.sessionId
video.src = session.manifestUrl;
```

Todos comparten el mismo cálculo y los mismos márgenes que `hlsContentClock`, y todos fallan cerrado (y lo dicen una vez por motivo con `onEvent({ type: 'clock_unknown', reason })`, `reason` `'pdt_out_of_range'` o `'pdt_not_contiguous'`, para que quien opera sepa por qué un video no muestra nada): un segmento cuyo PDT queda antes de `pdt_origin` o después de `pdt_origin` + `duration` del plan no es contenido, y si los PDT de contenido de una playlist no siguen uno a otro sin hueco ni superposición (por ejemplo, un anuncio que trae PDT), toda la playlist cuenta como desconocida. Antes y después de cada momento se revisan todos los segmentos dentro de los márgenes, no sólo dos puntos, así que un tramo de contenido de menos de medio segundo entre dos anuncios nunca lleva gráficos. En las pruebas en navegador (`npm run test:browser`, necesita `ffmpeg`), un stream local con cortes como los arma MediaTailor (discontinuidades, `EXT-X-DATERANGE`, `CUE-OUT`/`CUE-OUT-CONT`/`CUE-IN`, `EXT-X-ASSET`) se reproduce con cada player y se revisa cada cuadro presentado: ningún gráfico sobre un cuadro de anuncio, el reloj dentro de los segundos de contenido del cuadro, el gráfico a ambos lados del corte, una solicitud y una impresión por ventana; también cargando la página en medio de un anuncio, con pausa, búsquedas al preroll y más allá de la ventana, y reproduciendo otra vez desde el principio; con dos calidades cuyos anuncios duran distinto y un cambio de calidad en medio del anuncio, y con el audio en una rendición aparte; también con playlists de un solo archivo MPEG-TS (`#EXT-X-BYTERANGE`) y de MP4 fragmentado (`#EXT-X-MAP`). hls.js y Shaka **sin** el SDK reproducen esas playlists con PDT sin cortes y con imagen y sonido juntos después de cada anuncio (se compara el tono de cada tramo con su imagen). El gráfico puede seguir visible hasta dos cuadros (90 ms) después del fin de su ventana sobre contenido, nunca sobre un anuncio. El producto de escena con Comprar sobre un reloj de contenido también se probó en navegador, sobre ese mismo stream local (no sobre un stream real de MediaTailor), con hls.js, Shaka y Video.js en Chromium y con el HLS propio de WebKit: ninguna tarjeta sobre un cuadro de anuncio; la tarjeta en su ventana antes del corte y, en otra carga, en una ventana después del corte (en sus segundos de contenido, lo que prueba el desfase a través del anuncio); una solicitud y una impresión por ventana; el panel que el espectador abrió sigue después de su ventana y se cierra en el primer cuadro del anuncio, y no vuelve con el contenido; y una página oculta mientras empieza el anuncio no muestra la tarjeta sobre él al volver. La página oculta se simula (las páginas de Playwright siempre están visibles): se reemplaza `document.visibilityState` y se envía `visibilitychange`, pero el video y sus cuadros siguen. Dos ventanas en una misma carga no se prueban porque el SDK deja 30 segundos entre inicios y el contenido del stream dura 30. El 24 de noviembre de 2026 las mismas pruebas del producto corrieron también sobre un stream real de MediaTailor: una configuración de reproducción en una cuenta de prueba de AWS, sobre un HLS sintético de 300 s (barras de color, dos calidades, audio en la misma rendición) con las playlists marcadas que escribe IL, el plan que IL armó para ese video y el anuncio de muestra público de Google (10 s) en los tres cortes. Con hls.js, Shaka y Video.js en Chromium y con el HLS propio de WebKit (por la sesión explícita de MediaTailor) pasaron todas: ninguna tarjeta ni panel en un cuadro de anuncio (reconocido por su imagen), la tarjeta en su ventana antes del corte (contenido 40–50 s) y después (70–78 s) en la misma carga, una solicitud y una impresión por ventana, el panel abierto cerrado en el anuncio y no vuelve, y la página oculta mientras empieza el anuncio. Para no tardar cinco minutos por prueba se busca hasta el contenido 35 y se reproduce al doble, salvo los 4 s antes del anuncio de la mitad, el anuncio entero y los 4 s después, que van a velocidad normal cuadro por cuadro. Esa corrida encontró dos defectos que ya están corregidos: Shaka no dibujaba nada (ver la fila de Shaka) y con Video.js el panel abierto llegaba a verse en el primer cuadro del anuncio (ver `inAd()` más abajo). Diferencias con el stream local, que ahora imita las dos primeras: la playlist empieza con una discontinuidad antes del preroll; el master nombra cada variante con una ruta relativa a él en otro directorio (`../../../manifest/…/0.m3u8`); MediaTailor repite la línea `#EXT-X-ASSET` de IL al principio del corte y en el primer segmento de contenido después de él, antes del PDT; no escribe `CUE-OUT`, `CUE-IN` ni `DATERANGE` con esta configuración; los segmentos de anuncio duran 2 s (los de contenido 6 s), van a 30 cuadros por segundo (el contenido a 25) y se piden por una redirección 301 a otro host. Sobre ese stream corrió sólo el producto de escena: los gráficos de escena (Súper, L, overlay de 300×250) **no** se probaron, porque su plan sólo tiene el formato `overlay_300x250` sin unidad de GPT. Quedan como riesgo abierto dos hechos sin explicar: con el HLS propio de WebKit, una vez falló «tarjeta después del corte» con 12 pruebas en paralelo y no se repitió en 36 corridas, y una vez MediaTailor respondió 404 al pedido de una sesión. Para repetirlo: `IL_STITCHED_REAL_URL=<master de la sesión implícita> IL_STITCHED_REAL_PLAN=<plan.json> npm run test:browser -- --project mediatailor-chromium --project mediatailor-webkit` (la página se abre en `localhost`, el origen que permite el CORS del bucket de prueba; con `IL_BROWSER_PORT` se usa otro puerto). Sin esas variables `npm run test:browser` no sale de la máquina. Sigue sin probarse: Safari e iOS reales, un televisor, el stream de producción de un publisher, DRM y audio en una rendición aparte sobre MediaTailor real.

Otro reloj se puede pasar como `clock`: un objeto con `time()` (segundos de contenido o `null`) y, opcionalmente, `onChange(listener)` que devuelve la función para dejar de escuchar. Sin `clock` el módulo usa `videoClock(video)`, que es `video.currentTime` sin anuncios: las integraciones existentes y ILPlayer no cambian.

Qué players cubre:

| Player | Estado |
| --- | --- |
| HTML5 `<video>` con hls.js | Cubierto con `hlsContentClock` (también probado en Chromium con hls.js 1.7.4 en las pruebas en navegador). Probado en un navegador: sólo el reloj, en Chrome con hls.js 1.5.17 a velocidad 1× y 2× sobre un stream real de MediaTailor (`null` en todos los cuadros de anuncio, tiempo de contenido correcto en el contenido y después de buscar). El módulo de anuncios (8b66bd6) también se probó en Chrome con hls.js 1.5.17 sobre un stream real de MediaTailor, muestreando cada cuadro: en cuatro cargas (velocidad 2 con tres cortes, 1,5, 1 y la sesión con otro reloj), ninguno de 3.980 cuadros de anuncio tuvo un gráfico del SDK visible; un Súper que cruza un corte se vio a ambos lados y se ocultó durante el corte; el overlay de 300×250 (unidad pública de prueba de GPT, con relleno real) se ocultó 0,8 s antes del corte a 1,5; una impresión por ventana; con `timeline: 'media'` no se dibujó nada y llegó un solo `clock_mismatch`. No se probó: una respuesta no lineal real de GAM (el Súper y la L usaron un VAST provisto por `fetchImpl`), ni otros navegadores. El fin de la ventana en su cuadro con reloj de contenido se agregó después de esa prueba y sólo lo verifican las pruebas automáticas. |
| Shaka Player | Cubierto con `shakaContentClock`. Shaka corrige el PDT de cada segmento en una línea continua, así que en su manifiesto los anuncios no se distinguen: el reloj lee las playlists de medios que Shaka descarga (un filtro de respuesta de su `NetworkingEngine` ve los mismos bytes, sin volver a pedir la sesión de MediaTailor) y guarda una por URI. Cada momento se lee del último segmento de video que Shaka descargó para él, en la posición donde Shaka lo ubicó (el contexto del pedido) y según la playlist que lo nombra, reconocido por su URI y su primer byte (con `#EXT-X-BYTERANGE`, una playlist de un solo archivo nombra todos sus segmentos con la misma URI); un segmento nombrado dos veces no se ubica así. Los segmentos de audio y subtítulos no cuentan. Sin descargas que cubran el momento, el tiempo de contenido sale de la variante de video activa (`getVariantTracks()`): después de un cambio de calidad, desde el final de lo ya cargado, que es donde Shaka agrega la nueva; después de buscar fuera de lo cargado, de inmediato. Las playlists de audio y subtítulos sólo cuentan para no dibujar cerca de un anuncio, y ninguna playlist descargada puede tener un anuncio cerca. Se crea después de `player.attach(video)` y **antes** de `player.load()`; después lanza `TypeError`. Creado tarde o después de `player.preload()`, falta la playlist de la variante: el reloj queda en `null` y avisa una vez con `onEvent({ type: 'clock_playlist_missing' })`. Probado en Chromium con Shaka 5.3.5, también con dos calidades de anuncios de distinta duración y un cambio en medio del anuncio, y con audio en una rendición aparte. Shaka nombra cada variante con la URI que escribe el master, a menudo relativa: el reloj la resuelve contra el master que la escribió (y, si no, contra la propia playlist). Antes la resolvía sólo contra la playlist, y con MediaTailor, cuyo master nombra sus variantes desde otro directorio, el reloj nunca encontraba la variante activa (`clock_playlist_missing`) y no se dibujaba nada; se vio sobre un stream real de MediaTailor y está corregido. |
| Video.js (VHS) | Cubierto con `videoJsContentClock`. Lee el `dateTimeString` de cada segmento de VHS (el PDT escrito en ese segmento; nunca `programDateTime` ni `convertToProgramTime`, que extrapolan). Para cada momento usa la calidad cuyo segmento VHS realmente cargó (lleva `start`), así después de un cambio de calidad lee la imagen en la calidad de la que vino; si ninguna lo cargó, la playlist actual. Ninguna calidad cargada puede tener un anuncio cerca. Guarda el armado de cada playlist entre llamadas y sólo lo rehace cuando VHS mide distinto el segmento de ese momento. Con HLS nativo (Safari sin `overrideNative`) Video.js no tiene VHS y el reloj responde `null`: usar `html5: { vhs: { overrideNative: true } }` o `nativeHlsContentClock`. Probado en Chromium con Video.js 8.24.2, con las mismas pruebas que Shaka. |
| Safari con HLS nativo | Cubierto con `nativeHlsContentClock`, con dos condiciones. **Sólo con la sesión explícita de MediaTailor**: Safari no muestra sus segmentos a la página, así que el reloj descarga las playlists de esa misma sesión desde `playlistUrl`. Si no es un manifiesto de sesión de MediaTailor (host `*.mediatailor.<región>.amazonaws.com` con `aws.sessionId`), lanza `TypeError`, salvo que el integrador declare `sessionManifest: true` (la misma sesión detrás de una CDN). Con la URL de reproducción implícita se abriría una segunda sesión, con otros anuncios, y el publisher contaría pedidos de más. **Qué calidad muestra Safari no se puede saber**: el reloj lee todas las variantes (hasta 8) y responde sólo donde todas coinciden en el segundo de contenido (0,1 s) y ninguna tiene un anuncio cerca; si una no se puede leer, queda en `null`. Si MediaTailor arma los anuncios con duraciones distintas por calidad, después del primer anuncio no se dibuja nada en Safari. Probado con el WebKit de Playwright en macOS (su HLS propio); no probado en Safari ni iOS reales. |
| Adaptadores nativos (Android, Apple, Roku, AVPlay) | No cubiertos. Cada uno necesita el PDT del segmento en reproducción y la marca de anuncio desde su propio motor. |

## Samsung AVPlay

```js
import { attachAvPlay } from '@interactivelayers/player-sdk';
const sdk = attachAvPlay({
  avplay: webapis.avplay,
  stage: document.querySelector('#stage'),
  surface: document.querySelector('object[type="application/avplayer"]'),
  getDisplayRect: () => appVideoRect,
  programTime: () => currentSegment
    ? Math.round(currentSegment.pdtMs + webapis.avplay.getCurrentTime() - currentSegment.playerStartMs)
    : null,
  playlistUrl: playback.selectedMediaPlaylistUrl,
});
```

`appVideoRect` es el rectángulo completo actual de la app en coordenadas AVPlay (`x, y, width, height`). Samsung usa una base de 1920 × 1080 para `setDisplayRect()`. `currentSegment` debe corresponder al segmento efectivamente reproducido. La integración ajusta el objeto HTML y el rectángulo de AVPlay, y recorta el lienzo gráfico en dos bandas. Al preparar un medio nuevo, la app aplica su rectángulo completo habitual. [Guía oficial de Samsung](https://developer.samsung.com/smarttv/develop/guides/multimedia/media-playback/using-avplay.html)

### Plan de anuncios en AVPlay

`attachAvPlayAds` (`@interactivelayers/player-sdk/avplay-ads`) aplica el plan sobre el único AVPlay: gráficos, producto y pacing son los de `attachAds`, y además pide los cortes en orden y reproduce el anuncio lineal (sin IMA). Una app de Tizen es una app empaquetada: carga el plan por la ruta de apps.

```js
import { attachAvPlayAppAds } from '@interactivelayers/player-sdk/avplay-ads';

// app: por defecto `tizen:` + tizen.application.getCurrentApplication().appInfo.id
const sdk = await attachAvPlayAppAds({ origin: 'https://console.example', project, asset,
  avplay: webapis.avplay, session, contentUrl, listener, getDisplayRect, stage, onEvent });
if (sdk) await sdk.start();   // null: sin plan (204, 404, tiempo agotado), reproducí sin anuncios
```

- **Inserción en servidor**: si el proyecto inserta los anuncios en el stream, la ruta de apps responde el plan con `timeline`. AVPlay no tiene reloj de contenido para ese caso: `attachAvPlayAppAds` resuelve `null` (`plan_unavailable`, `reason: 'stitched'`) y el contenido se reproduce sin anuncios de IL. Un plan de host puede no traer `commerce.break_url`; entonces no hay **Comprar** en los cortes.
- **Versión 2**: AVPlay ya no descarta un plan `version: 2`. No empieza ningún corte después de `expires_at` (el que ya está sonando termina); `attachAvPlayAppAds` lo renueva como `attachAppAds` y `sdk.replacePlan(plan)` hace lo mismo para un host que trae el plan.
- **Comprar en el corte**: con `commerce.break_url` en el plan, el primer cuadro de cada anuncio pide la tarjeta con el `cut` del plan, el `tag` de la solicitud de iADServer y el `Ad@id` y `Creative@id` del VAST que el propio módulo descargó (en AVPlay no hay IMA). Sin `break_url` sigue el camino anterior: la identidad de la extensión `iADServerShop` y el feed de sesión.
- **Cortes de tu app** (plan de host, `cuts: []`): `sdk.setBreaks`, `sdk.breakStarted(at)`, `sdk.setBreakAd({ tagUrl, adId, creativeId })` o `sdk.setBreakAd({ tagUrl, vastXml })`, `sdk.clearBreakAd()` y `sdk.breakEnded()` son los de [Cortes que reproduce tu app](#cortes-que-reproduce-tu-app-api-por-corte), con las mismas obligaciones. El módulo no reproduce ningún anuncio con ese plan.
- **Red y `config.xml`**: la ruta de apps no manda encabezados `Access-Control-*` a propósito. Samsung indica declarar el servidor con `<access origin="https://console.example" subdomains="true"></access>` y el privilegio `<tizen:privilege name="http://tizen.org/privilege/internet"/>` ([FAQ de red de Samsung, pregunta 2](https://developer.samsung.com/smarttv/develop/faq/networking-and-connectivity.html)); por WARP una app no accede a la red sin esa declaración ([Configuring Web Applications](https://developer.samsung.com/smarttv/develop/guides/fundamentals/configuring-web-applications.html)). **No está confirmado** que esa declaración permita leer una respuesta de otro origen sin CORS: la documentación consultada no lo dice y no se probó en un televisor. Si un televisor la rechaza, `attachAvPlayAppAds` resuelve `null` (`plan_unavailable`, `reason: 'network'`); entonces pedí el plan desde tu backend y pasalo con `attachAvPlayAds({ plan, planOrigin })`, que sigue funcionando igual. Las URL de producto (`commerce.url`, `break_url`) son de la misma consola y tienen la misma condición.
- Probado sólo en Node con dobles de AVPlay (`test/avplay-ads.test.mjs`, `test/avplay-native.test.mjs`); nada corrió en un televisor ni en un emulador de TV.

## Cortes y medición

Usá `sdk.setLinearAd(true)` al comenzar un spot confirmado de esa sesión y `sdk.setLinearAd(false)` cuando vuelve el contenido. En FAST con MediaTailor, abrí la sesión con `requestMediaTailorStream` para que el AdManager de Shaka reciba los cortes en segundos del medio. `attachShaka` usa `getCuePoints()` para ocultar las gráficas y las tarjetas contextuales desde 0,5 s antes del corte a velocidad normal y hasta 0,25 s después. Así cubre los fotogramas que llegan antes del evento `ad-started`. Al recibir tarde el corte, el SDK puede ocultar también la imagen estática de IL que Shaka aún conserva en el contenedor. El host sigue usando la identidad del anuncio confirmado para habilitar su tarjeta de compra. [AWS Elemental MediaTailor en Shaka](https://shaka-project.github.io/shaka-player-release/docs/api/tutorial-ad_monetization.html#aws-elemental-mediatailor-integration)

Al pasar `onVisible(cue)`, la aplicación asume el envío de la impresión. Sin callback, el adaptador web intenta una sola solicitud al `impressionUrl` una vez presentada la gráfica. Al cerrar la reproducción llamá a `sdk.destroy()`. Para Shaka descargá el asset antes de destruir el adaptador. Los SDK no instalan un selector de proveedor en el player.

## Compra con Shopify

Agregá `commerce: { locale: 'es', country: 'AR', tv: true }` a la configuración de cualquier adaptador conectado a un `eventsUrl`.

Una tarjeta con **Comprar**, del feed de sesión o del plan, queda en pantalla mientras el video está en pausa, cerrada o con el detalle abierto, mientras la posición siga dentro de su intervalo; las gráficas sin compra (Súper, L, overlay) siguen ocultándose en pausa como siempre. El Súper y la tarjeta cerrada duran exactamente su intervalo. El panel que el espectador abrió queda abierto aunque el intervalo termine y el contenido siga, sin límite de tiempo, hasta que el espectador lo cierra. También se cierra si el espectador abre otro producto, si empieza un corte publicitario nuevo (en un corte con varios anuncios, cada anuncio nuevo cierra el producto abierto del anterior; el panel del anuncio que está sonando queda), si un anuncio de la inserción en servidor aparece en pantalla (lo dice el reloj de contenido, ver abajo; `attachAds` lo revisa en cada cuadro mientras el panel esté abierto, también después de su intervalo), si cambia el contenido, si la sesión se destruye o si el elemento del player sale de la página. El cambio de contenido se detecta solo con: un `<video>` que reproduce un archivo o HLS nativo (cuando la fuente que empieza a cargar es otra; volver a cargar el mismo archivo tras un error no cierra, y si se quita la fuente y no carga nada, el panel queda hasta que el espectador o el host lo cierren; también al pasar de hls.js a un archivo), Video.js (cambia `player.currentSource()`), Shaka (`loading` y `unloading`) y hls.js con `hlsContentClock` (inserción en servidor): `attachAds` lo oye solo, y un host que usa la sesión sin `attachAds` pasa `onMediaChange: clock.onMediaChange` a su adaptador, como `inAd`. `loadSource()` con otra URL cierra el panel; la misma URL o la recuperación de un error de medios (`recoverMediaError()`) no. Una URL que sólo difiere en la query (un token renovado) cuenta como otra fuente y lo cierra. Con hls.js sin ese reloj, con otro reproductor de Media Source (fuente `blob:`) y con AVPlay no hay una señal que distinga contenido nuevo de una recuperación del mismo contenido: al cargar otro contenido llamá a `sdk.closeProduct()` o destruí la sesión. Un error recuperado del mismo contenido no cierra el panel. No se cierra por el fin de su intervalo, por otro anuncio que aparece detrás (el panel queda encima y el espectador conserva su lugar), porque el feed deje de traer el cue, por un salto adelante o atrás, una carga ni una pausa. Cuando el panel se cierra y su anuncio ya no está, el foco pasa al primer control del anuncio que haya en pantalla; si no hay, vuelve a donde estaba antes de que el anuncio lo tomara, y nunca se lo quita a un elemento que la página enfocó mientras tanto. Si la página queda oculta (otra pestaña), la tarjeta no se descarta: al volver está igual, con el detalle y la elección; mientras está oculta no cuenta como vista. Con reloj de contenido (inserción en servidor), al volver a la página el módulo revisa el reloj en el mismo evento `visibilitychange`, antes de que se pinte nada: si mientras tanto empezó un anuncio, la tarjeta se quita antes del primer cuadro. Una tarjeta ya mostrada, común o diseñada, vuelve si el espectador retrocede dentro de su intervalo en la misma vista, sin pedirla otra vez y sin contar otra impresión. Buscar hacia atrás antes del inicio de la tarjeta no cierra el panel abierto; la tarjeta cerrada vuelve cuando empieza su intervalo. Un corte, un anuncio de la inserción en servidor o el final del contenido quitan la tarjeta cerrada; al volver del corte aparece cerrada si su intervalo sigue abierto. Un corte nuevo cierra el panel abierto. Con inserción en servidor, un anuncio en pantalla lo cierra también: los relojes de contenido (`hlsContentClock`, `shakaContentClock`, `videoJsContentClock`, `nativeHlsContentClock`) tienen `inAd()`, que es verdadero cuando el segmento en pantalla (o el que empieza dentro de los próximos 200 ms, multiplicados por `playbackRate` si es mayor que 1: con Video.js el primer cuadro del anuncio queda antes del inicio que VHS le da al segmento, 15 a 20 ms en el stream local y 40 a 70 ms en un stream real de MediaTailor) (por eso un player en pausa dentro de los 200 ms anteriores a un anuncio ya cuenta como en el anuncio, y un panel que el espectador dejó abierto se cierra sobre el último cuadro de contenido) no trae fecha de programa y ningún segmento de su tramo entre dos `#EXT-X-DISCONTINUITY` la trae tampoco: un bloque de anuncios como lo escribe MediaTailor. Un segmento sin fecha dentro de un tramo que sí tiene fechas es contenido de hora desconocida y no cuenta como anuncio. Hace falta, entonces, que los anuncios vayan entre discontinuidades y sin fecha, y que el contenido tenga fecha al menos en un segmento de cada tramo. Un origen que sólo fecha el primer segmento de cada tramo da un reloj sin hora (`null`) pero cierra en los anuncios con hls.js, Shaka y Video.js; `nativeHlsContentClock` no usa esa lista y no contesta, y con variantes que no coinciden sobre un anuncio tampoco cierra (un cierre que falta, nunca uno de más). En una ventana en vivo de la que ya salió el segmento con fecha de un tramo, un stream que sólo fecha el primer segmento puede leerse como anuncio y cerrar el panel; los streams que fechan todos los segmentos de contenido, como MediaTailor, no se ven afectados. `attachAds` lo usa solo; un host que usa la sesión sin `attachAds` pasa `inAd: clock.inAd` a su adaptador. Una carga o una posición desconocida no son un anuncio y no cierran nada, aunque el reloj dé `null`. La impresión se cuenta una vez, la primera vez que la tarjeta es visible, en pausa o no. Los colores de la marca (`brand.background`, `brand.foreground`, `brand.accent`) pueden llegar en cualquier combinación: si falta uno, el SDK lo deriva del otro, y si el texto no llega a un contraste de 4,5:1 sobre el fondo, usa negro o blanco según el fondo. Lo mismo en la tienda de TV. Si el espectador tarda tanto que iADServer ya venció la entrega (unos minutos después de servirla), **Comprar** muestra «Esta oferta ya no está disponible.» en lugar del aviso de reintento. El 404 puede ser de una sola variante (la entrega venció o la variante ya no existe): **Comprar** queda apagado, con ese mensaje, para esa variante (en la tienda de TV, **Continuar con el QR**, sin ofrecer reintentar). Elegir otra variante lo vuelve a encender y borra el mensaje; si también responde 404, también se apaga, y al volver a la primera sigue apagado. Cualquier otro fallo (un 500, por ejemplo) permite reintentar. El panel se puede cerrar siempre y el foco queda en un control que funciona. En la tienda de TV, Atrás vuelve un paso (del QR al carrito, del carrito a las opciones, donde se puede elegir otra variante) y sólo después cierra el panel.

Con `commerce: { pauseOnOpen: true }` (`attachHtmlVideo`, `attachVideoJs` y `attachShaka`), abrir el detalle pausa el video, así ningún corte empieza mientras el espectador elige. Cerrarlo reanuda sólo si la pausa fue del SDK y nadie reprodujo ni pausó en el medio; después de **Continuar a Shopify** (o del QR en TV) el video queda en pausa. Sin la opción, abrir el detalle no toca la reproducción. Los cortes del módulo de anuncios no empiezan con el contenido en pausa: se disparan por la posición del contenido, que no avanza. Usá `tv: true` para el navegador de TV, incluido Video.js en webOS. AVPlay usa el modo TV al habilitar comercio. Cargá `player.css` y colocá los contenedores del reproductor dentro de un ancestro con posición relativa que también incluya la ficha.

En web y móvil, **Comprar** prepara el carrito y **Continuar a Shopify** abre el enlace. Si tu app abre el destino en un navegador externo, pasá `navigate(url)` dentro de `commerce`.

En Smart TV, la portada presenta la foto, el precio y los datos disponibles en el catálogo. Al seleccionar la imagen o **Ver fotos** (**Ampliar foto** si el producto tiene una sola foto), se abre un visor de pantalla completa. Las flechas izquierda y derecha recorren las fotos. Atrás devuelve el foco al control que abrió el visor y conserva la variante. **Elegir opciones** abre la ficha de variantes. Si hay una sola opción, la acción se llama **Ver detalles**. Al elegir una variante, la ficha muestra su foto y su precio. **Agregar al carrito** abre el resumen de esa selección y **Continuar con el QR** muestra el código para completar la compra en Shopify. Las etapas de compra comparten el mismo panel lateral. Usá las flechas para mover el foco, OK para activar y Atrás para volver. [Contrato de compra](../docs/signals.md#compra-con-shopify)

Para mostrar **Comprar** durante un midroll vinculado, leé `creativeId` y `deliveryId` del nodo `Shop` en la extensión VAST `iADServerShop`. Al empezar ese anuncio, pasá ambos a `sdk.setLinearAd(true, {creativeId, deliveryId})`. Usá el endpoint de eventos y la sesión de esa entrega. Llamá a `sdk.setLinearAd(false)` al terminar y a `sdk.setLinearAd(true)` si empieza un spot sin tienda. El reproductor de anuncios sigue manejando el video y la impresión VAST.

Con un plan de IL y `linear: 'ima'`, `attachAds` hace todo esto solo: reconoce el anuncio vinculado por el `Ad@id` y el `Creative@id` que expone IMA, pide el producto a IL con `commerce.break_url` y retira la tarjeta al terminar, saltear o fallar el anuncio. Requiere `commerce` en el adaptador y no pasar un `sessionId` propio a `attachAds`.

Una tarjeta de producto de escena sin botón propio muestra un control **Comprar** visible; toda la tarjeta sigue siendo clicable. Si la plantilla tiene su botón, no se agrega otro.

Si el espectador abrió el producto durante un anuncio y el anuncio termina, el panel queda abierto y el contenido sigue en pausa hasta que lo cierre, vuelva atrás o alguien reproduzca el contenido (entonces termina la espera, pero el panel sigue abierto). El corte termina a tiempo: `break_end` (o `break_error`) llega como siempre, con `held: true`, para la medición y la analítica; enseguida llega `content_held`, y `content_released` cuando el panel se cierra, y entonces el módulo reanuda el contenido. Un host que reanuda el contenido en `break_end` debe omitirlo cuando `held` es `true` y esperar `content_released`. Si igual lo reanuda, llega `content_released` y el panel sigue abierto hasta que el espectador lo cierre; no se reanuda dos veces. Un corte nuevo cierra un panel retenido de un corte anterior.

Los controles del host se declaran con `insets: { bottom: <px> }` o con la variable CSS `--il-safe-bottom` en la escena. La tarjeta, el overlay y los botones de una escena quedan por encima. Sin declararlo, el SDK mide la barra de Video.js y reserva 48 px si el `<video>` usa `controls`.

## Tipografía de los paneles

Los paneles de compra (la tienda de Smart TV y la tarjeta del player) se dibujan con **Montserrat**, y el SDK la incluye con el nombre de familia `IL Montserrat`: no depende de que el dispositivo la tenga instalada y no pide nada a Google ni a otro tercero. Es un solo archivo variable, `web/fonts/Montserrat-wght.woff2` (216 KB), que cubre todos los pesos. Los paneles usan 500 para el texto, 600 para los botones, 650 para los subtítulos y 700 para los títulos y los precios. La regla `@font-face` está en su propia hoja, `web/fonts.css`, que `player.css` importa antes de `tv-shop.css`. El navegador baja el archivo la primera vez que aparece un producto en pantalla, y en pantalla se ve primero la tipografía de reemplazo (`Montserrat` si tu página ya la tiene, si no `Inter` o `system-ui`) hasta que llega (`font-display: swap`).

`fonts.css` tiene que cargarse en el documento, no dentro de un shadow root: ahí los navegadores ignoran la regla y los paneles usan la tipografía de reemplazo. El archivo se busca junto a `fonts.css`, en `fonts/Montserrat-wght.woff2`:

- **Con una etiqueta `link` a `web/player.css`**, publicá la carpeta `web/` completa, con `fonts/`. Si copiás sólo los `.css`, los paneles caen a `Inter` o `system-ui`.
- **Con una etiqueta `link` sólo a `web/tv-shop.css`**, agregá también una a `web/fonts.css`: `tv-shop.css` nombra la tipografía pero no la declara.
- **Con un bundler**, importá `@interactivelayers/player-sdk/player.css` como siempre: el bundler toma el `url()` de `fonts.css` y publica el archivo con el resto de los recursos (algunos lo incrustan en la hoja, y entonces la hoja crece unos 290 KB). Verificá en la compilación cómo llega el `.woff2`.
- **Para entregar la tipografía de otra forma** (por ejemplo, sólo cuando se abre un panel, o desde tu CDN), dejá `fonts.css` afuera y declará vos la familia `IL Montserrat` con una regla `@font-face` en el documento. Los pesos de los paneles son 500, 600, 650 y 700. Sin esa regla los paneles usan la `Montserrat` de tu página, si la tiene, y si no `Inter` o `system-ui`.
- **Si el archivo se sirve desde otro origen que la página** (una CDN), ese origen debe enviar `Access-Control-Allow-Origin`, porque los navegadores piden las tipografías con CORS. Si tu política de seguridad (CSP) define `font-src`, agregá ese origen.

El SDK declara la tipografía de los paneles con su propio nombre, `IL Montserrat`. Las escenas también usan una familia propia, separada de la tipografía que declare la página.

### Recursos y tipografía de una creatividad

El renderer web que comparten el preview de iADServer, OBS y los adaptadores web del SDK aplica la animación y prepara el banner completo antes de mostrarlo. Descarga y decodifica las imágenes de la escena, espera los videos disponibles en esa plataforma y carga las fuentes que usa el texto. Durante esa espera la escena, sus botones y su audio permanecen fuera de programa. Si un recurso requerido falla, el banner se descarta. En plataformas configuradas sin video, se usa el póster de la creatividad cuando está disponible.

Las capas de texto sin `fontFamily` usan el Inter variable que distribuye iADServer. Las que eligen Inter o Montserrat reciben el archivo del SDK. Una capa puede declarar `fontSrc` con la URL HTTPS pública de un WOFF o WOFF2, o `fontSources` con una lista de objetos `{src, unicodeRange}` para una fuente separada en subconjuntos, como los de Google Fonts. Guardá una sola de esas dos propiedades. El navegador usa el texto para elegir localmente los subconjuntos y cada escena registra sus archivos bajo una familia propia. La fuente debe cubrir los caracteres de la creatividad y el servidor debe permitir CORS. Los orígenes también tienen que figurar en `font-src` si hay CSP.

Los adaptadores pueden importar `sceneRenderer` y `normalizeScene` desde `@interactivelayers/player-sdk/scene`, o desde `web/scene.mjs` si publican la carpeta `web/`. `renderer.show(cue, time, stillActive)` devuelve una promesa que se resuelve cuando los recursos están listos. La animación continúa en el tiempo del contenido aunque la descarga se demore. Para preparar fuera de programa, usá `renderer.show(cue, time, stillActive, {hidden: true, onProgress})` y llamá a `renderer.reveal(time)` cuando la emisión tenga permiso de empezar. `onProgress` recibe la cantidad lista y el total de recursos. `renderer.hide()` cancela la preparación pendiente y libera los recursos de la escena. Los hosts que renderizan fuera de la vista usan el callback `hidden` al construir el renderer para informar su visibilidad real.

Una capa con `parentId` conserva sus coordenadas en el espacio de la escena. El renderer combina su animación con el desplazamiento, la rotación, la escala y la opacidad de cada grupo o producto superior, y la dibuja durante la intersección de sus intervalos. Si un grupo está oculto, sus capas tampoco cargan recursos. Las escenas que llegan con todas las capas planas conservan su animación original.

Si distribuís el renderer, incluí `web/scene-assets.mjs`, los archivos de `web/fonts/` y sus licencias. Inter usa `fonts/inter-latin-variable.woff2` bajo SIL Open Font License 1.1, en `fonts/OFL-Inter.txt`. El archivo de Inter tiene SHA-256 `66f616c491fc4593b643c42e607706cc5cd19787a64a1e79bb63e90673e095b9`.

Los navegadores sin tipografías variables (Chrome y Firefox anteriores a 62, Safari anterior a 11) ignoran la regla y usan la tipografía de reemplazo.

Montserrat es de The Montserrat.Git Project Authors y se distribuye con la licencia SIL Open Font License 1.1, sin nombre reservado de fuente. El archivo `.woff2` es el tipo variable de `google/fonts` (`ofl/montserrat/Montserrat[wght].ttf`, commit `06bfe0d62a98375cb09c942fa18e68bd32cff057`) convertido sin cambios de contenido a WOFF2 con `fonttools` 4.55.3 y `brotli` 1.1.0:

```sh
uvx --from 'fonttools==4.55.3' --with 'brotli==1.1.0' fonttools ttLib.woff2 compress -o web/fonts/Montserrat-wght.woff2 'Montserrat[wght].ttf'
```

La licencia está en `web/fonts/OFL.txt`; conservala si redistribuís la carpeta. Huellas SHA-256: `Montserrat[wght].ttf` `0f7b311b2f3279e4eef9b2f968bcdbab6e28f4daeb1f049f4f278a902bcd82f7`; `Montserrat-wght.woff2` `6e712eafc11f23dc2b0651c0849c1a331aa81a3a4499ba61ef5091e5c123c796`; `OFL.txt` `8b7141c03fa4f8d44e6345d5d4931709290f0f67875e452e95ac1fd3a027802e`.

### Native GAM brief plans (version 2)

Plans with `version: 2` require `native_gam.contract: "native-gam-plan-v1"` and an `expires_at` no more than 120 seconds ahead. Earlier SDKs reject this plan version. The web ads module checks validity while mounted, clears ads and pending requests at expiry, and emits `plan_expired`. The host must obtain a fresh plan and attach it to resume contextual advertising; playback itself continues. Do not extend a stored plan's expiration locally.

Native plans request each IMA break just before its moment, including single-request breaks. `vmap()` returns an empty schedule for these plans so a VMAP cannot retain future versioned tags. Version 1 behavior is unchanged. Native GAM rollout covers this web consumer and Samsung AVPlay; Android/TV and third-party SSAI consumers require equivalent version/expiry verification before enabling this mode.

Native GAM renewal keeps graphic pacing, attempted windows and settled cuts for the lifetime
of the same SDK session and asset version. Reuse that session when replacing an expired plan;
creating a new session would represent a new view and reset those limits.

Before expiry, `ads.replacePlan(next)` swaps in a renewed version 2 plan of the same asset and version without
re-attaching: on-screen cues, product answers, pacing and the commerce session stay. `attachAppAds` and
`attachAvPlayAppAds` request the renewal about 20 s before `expires_at` with `renew=<grant>` and call it themselves.
`loadPlan` now accepts version 2 under the same rules, and Samsung AVPlay (`attachAvPlayAds`) no longer drops it: it
starts no break after expiry.
