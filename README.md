# IPTV Lite 1.3

Reproductor IPTV ligero para Smart TV / Android TV de gama baja (Kotlin + Media3, ~2-3 MB).
Interfaz tipo plataforma de streaming, pensada para usarse con mando a distancia.

## Novedades 1.3
- **Inicio de sesión separado**: el servidor, el usuario y la contraseña van en campos distintos
  (en el celular con QR y en el diálogo del TV). También se mantiene la opción de **Lista M3U directa (URL)**.
  Si pegas un enlace Xtream completo (`get.php?...&username=...&password=...`) se reconocen los datos solos.
- **Interfaz tipo plataforma de streaming**:
  - Barra lateral: **Inicio · En vivo · Películas · Series · Buscar · Ajustes**.
  - **Inicio**: banner destacado + filas horizontales de pósters (★ Mis favoritos, Películas, Series, En vivo).
  - **En vivo**: categorías + lista de canales con logo, nombre y guía.
  - **Películas / Series**: chips de categorías + catálogo en cuadrícula de pósters; al abrir una serie se ven sus episodios.
  - **Buscar**: resultados en lista (canales, películas y series).
- Se conserva todo lo anterior: QR desde el celular, archivo/USB, guía EPG, salto por número en el reproductor,
  favoritos (OK mantenido), auto-actualización y personalización de interfaz en Ajustes.

## Mando
- Barra lateral: OK entra en la sección; ► pasa al contenido.
- Inicio: ◄ ► navega por la fila, ▲ ▼ cambia de fila; OK abre.
- En vivo: ► entra a la lista de canales, ▲ ▼ cambia de categoría, **OK** reproduce, **OK mantenido** = favorito ★.
- Películas / Series: ◄ ► cambia de categoría, ▲ ▼ recorre el catálogo, OK abre. En una serie, **Atrás** vuelve.
- Reproductor: **↑ / CH+** siguiente, **↓ / CH−** anterior, **0-9** ir al canal (posición en la lista actual),
  **OK** info / pausa en películas, **◄ ►** ±10 s en películas y series, **Atrás** volver.

## Añadir tu lista
- **Desde el celular (QR)**: en la app pulsa «Añadir lista» o abre Ajustes → Añadir lista con QR. Escanea el QR
  con la cámara (misma WiFi) y en la página escribe Servidor, Usuario y Contraseña (Xtream) o una URL M3U directa.
- **En el TV**: Ajustes → «Iniciar sesión: servidor, usuario y contraseña» o «Lista M3U directa (URL)».
- **USB / archivo**: Ajustes → Archivo / USB.

## Ajustes → Interfaz
Zoom (80 %–130 %), color de acento, fondo, densidad de filas, ancho de categorías (En vivo),
mostrar logos e imágenes, mostrar guía EPG y restablecer interfaz.

## Compilar (GitHub + Termux)
```
cd ~
unzip -o ~/storage/downloads/IPTVLite.zip
cd IPTVLite
git add -A
git commit -m "v1.3 login separado e interfaz streaming"
git push
```
GitHub Actions compila y publica la release **latest** con `code=N`; la TV ofrece la versión nueva al abrir la app.
Requisitos: repo **público** y secrets `KS_B64` / `KS_PASS` (firma fija; la carpeta `signing/` no se sube a git).
