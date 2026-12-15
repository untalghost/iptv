# IPTV Lite 1.1

Reproductor IPTV ligero para Smart TV / Android TV de gama baja (Kotlin + Media3, ~2 MB).

## Novedades 1.1
- **Añadir lista desde el celular con QR**: el TV muestra un QR; lo escaneas (misma WiFi), pegas la URL
  (o `servidor:puerto|usuario|clave` de Xtream), subes un archivo M3U o buscas un canal desde el teléfono.
- **Buscador** (botón Buscar en el TV, o desde la página del celular). Ignora acentos y mayúsculas.
- **Guía EPG (XMLTV)**: "Ahora / Después" en la lista y en el reproductor. Se detecta sola desde la lista
  (`url-tvg`) o de Xtream (`xmltv.php`); también puedes indicarla en la página del celular. Soporta `.xml.gz`.
- **Salto por número**: en el reproductor escribe 1-4 dígitos (posición en la lista actual) y espera o pulsa OK.

## Mando
- Lista: ↑↓←→ navegar, **OK** reproducir, **OK mantenido** = favorito ★
- Reproductor: **↑ / CH+** siguiente, **↓ / CH−** anterior, **0-9** ir a canal, **OK** info, **Atrás** volver

## Compilar (GitHub + Termux)
```
cd IPTVLite
bash termux_subir.sh "mensaje"
```
Sube el código, GitHub Actions compila y el script descarga `IPTV-Lite.apk`.
También en GitHub → Releases → latest.

## Auto-actualización (1.1.x)
Cada `git push` a main compila y publica la release **latest** con `code=N`.
La app consulta `api.github.com/repos/<repo>/releases/tags/latest` al abrir (y con el botón «Actualizar app»),
descarga el APK y abre el instalador. Requisitos: repo **público** y secrets `KS_B64` / `KS_PASS`
(clave de firma fija, carpeta `signing/`, que NO se sube a git).

## 1.2
- Pestañas **En vivo / Películas / Series**. Películas y series de listas Xtream por la API (con episodios al abrir una serie; «Atrás» vuelve).
- Pantalla de **Ajustes**: añadir lista (QR/URL/USB), recargar lista, actualizar app y personalización de la interfaz
  (zoom, color de acento, fondo, densidad, ancho de categorías, logos, guía).
- Películas/series: ◄ ► adelantan/atrasan 10 s, OK pausa.
- Arreglado: el foco ya no salta arriba al bajar por las categorías; diálogo del QR ya no se corta.
