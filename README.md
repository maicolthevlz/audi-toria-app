# Audi-toria

Estudio creativo para Android que funciona **sin conexión**, con tres modos que comparten los mismos motores: **video, audio e imagen**.

<img src="docs/screenshots/banner.png" alt="Audi-toria" width="720">

## Principios

- **Sin red:** todo el producto funciona offline.
- **Edición no destructiva:** cada cambio es un comando reversible y el archivo original nunca se modifica.
- **Motores compartidos:** proyecto, medios, línea de tiempo, render, audio y exportación son comunes a los tres modos.
- **La interfaz no es dependencia de los motores:** las capas de dominio no conocen Compose ni Android.

## Tecnología

Kotlin · Jetpack Compose · Media3 / MediaCodec · Gradle con módulos (Kotlin DSL).

## Estructura

| Ruta | Qué es |
|---|---|
| `app/` | Aplicación Android |
| `core/` | Modelos y contratos comunes |
| `engines/` | Motores de audio, render, visual y exportación |
| `modes/` | Modos video, audio, imagen y estudio |
| `features/`, `platform/`, `media/`, `native/` | Caché, diagnóstico, fuentes de medios y adaptadores de plataforma |
| `docs/architecture/` | Arquitectura general |

## Compilar

```bash
./gradlew :app:assembleDebug
```

Requisitos: JDK 21 y Android SDK.

## Probarla

Descarga **Audi-toria-0.1.0-beta.apk** desde [Releases](../../releases). Es una beta de prueba firmada con certificado de depuración, no una versión publicada en Google Play.

---

© 2026 Michael Velásquez. Código publicado como portafolio; todos los derechos reservados.
