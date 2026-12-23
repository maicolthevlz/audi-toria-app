# AUDI-TORIA — Arquitectura General (Nivel 0)

> **Estado:** PROPUESTO · **Versionado:** v0.1 · **Última revisión:** 2026-08-07
> Documentos relacionados: `MODULE-MAP.md`, `DEPENDENCY-RULES.md`, ADRs 001–015.

## 1. Propósito

Este documento define la arquitectura de alto nivel de **Audi-toria**: una plataforma creativa única para Android con tres modos — VIDEO, AUDIO e IMAGE — que comparten infraestructura, motores, modelos y boundary design.

No es un documento de implementación: es el contrato arquitectónico que gobernará el código cuando se escriba.

## 2. Principios no negociables

1. **Offline-first.** Todo el producto funciona sin red. La red solo existe si un usuario opta explícitamente por un servicio futuro.
2. **Edición no destructiva.** Toda edición es un comando reversible. Nada se destruye permanentemente.
3. **Los originales nunca se modifican.** El usuario mueve, recorta, filtra y exporta; el archivo fuente jamás se toca.
4. **Cache ≠ proyecto.** Borrar todo el cache no puede perder ni un solo estado de edición.
5. **Motores compartidos.** VIDEO, AUDIO e IMAGE reutilizan Project/Asset/Media/Timeline/Visual/Audio/Export. Ningún modo duplica un motor.
6. **UI nunca es dependencia de engines.** Las capas de dominio y motor no conocen pantallas, ni Compose, ni Android donde sea evitable.
7. **Android/framework detrás de boundaries.** Media3, MediaCodec, SAF, MediaStore, WorkManager, OpenGL, Oboe viven detrás de contratos propios.
8. **Proyecto versionado desde V1.** `schemaVersion` es obligatorio desde el primer byte.
9. **Recovery nace con el sistema.** Autosave, journaling y snapshots son parte del diseño, no un parche posterior.
10. **Performance es requisito arquitectónico.** No es una fase; es una restricción en cada capa.
11. **No C++ donde Kotlin baste.** Kotlin es el lenguaje por defecto; C++ solo con justificación técnica (realtime DSP).
12. **No FFmpeg por comodidad.** Solo si existe un gap demostrado que Media3/MediaCodec no cubra.
13. **No Vulkan prematuramente.** OpenGL ES es la decisión inicial; Vulkan exige evidencia técnica.
14. **No diseñar alrededor de un gama alta.** `DeviceCapabilityProfile` gobierna: el hardware modesto es ciudadano de primera clase.
15. **Los modos no duplican motores.** Un modo es orquestación, no reimplementación.

## 3. Visión estructural

### 3.1 Modelo conceptual refinado

El esquema propuesto originalmente se ha refinado tras el análisis de responsabilidades:

```text
AUDI-TORIA
│
├── CORE DOMAIN (puro Kotlin, sin Android)
│   ├── FOUNDATION        → tipos de valor: tiempo, geometría, matemática, ids
│   ├── PROJECT ENGINE    → ProjectDocument, revisiones, settings, migraciones
│   ├── ASSET SYSTEM      → referencias, estados, relinking (modelo)
│   ├── COMMAND SYSTEM    → apply/undo/redo, transacciones, coalescing
│   ├── TIMELINE ENGINE   → tracks, clips, playhead, markers (modelo)
│   ├── SCENE MODEL       → scene graph: capas, transform, efectos (modelo)
│   ├── AUDIO DOMAIN      → tracks de audio, ganancia, automation (modelo)
│   └── EXPORT DOMAIN     → ExportJob, cola, estados (modelo)
│
├── ENGINE LAYER (Kotlin + Android cuando el trabajo lo exige)
│   ├── MEDIA ENGINE      → probing, metadata, thumbnails, waveform, proxies
│   ├── VISUAL ENGINE     → scene → render graph (semántica visual)
│   ├── RENDER ENGINE     → planes de render: preview / final / auxiliar
│   ├── AUDIO ENGINE      → orquestación de audio + runtime realtime (native)
│   └── EXPORT ENGINE     → ejecución de exportación, cola persistente
│
├── PLATFORM LAYER (adapters; implementan contratos, nunca al revés)
│   ├── STORAGE ADAPTER   → SAF, MediaStore, permisos persistidos, app-private
│   ├── MEDIA3 ADAPTER    → ExoPlayer, Transformer, MediaCodec encapsulados
│   ├── GPU BACKEND       → OpenGL ES, texturas, framebuffers
│   ├── AUDIO BACKEND     → Oboe/AAudio (C++)
│   ├── PERSISTENCE IO    → escritura segura, journal, snapshots
│   └── DEVICE ADAPTER    → DeviceCapabilityProfile, térmica, diagnóstico
│
├── FEATURE LAYER (cross-cutting, comparte UX y engines)
│   ├── MEDIA SOURCE      → picker, importación
│   ├── CACHE MANAGER     → proxies, thumbnails, waveform, presupuestos
│   └── DIAGNOSTICS       → logs, crash, trazas (transversal)
│
├── MODE LAYER (orquestación; reutiliza, no duplica)
│   ├── STUDIO SHELL      → navegación, undo surface, inspector, historial
│   ├── VIDEO MODE
│   ├── AUDIO MODE
│   └── IMAGE MODE
│
└── APP SHELL
    └── :app               → DI raíz, ciclo de vida, arranque
```

### 3.2 Refinamientos sobre la propuesta original

| Decisión | Justificación |
|---|---|
| **FOUNDATION absorbida como `core:foundation`** | No era un "módulo" con comportamiento; son tipos de valor. Pasa a ser un módulo Kotlin puro. |
| **Persistence separada de Project Engine** | El modelo de proyecto es puro Kotlin y testeable en JVM; el IO de archivos, journal y safe-writes son platform-bound. Dos módulos: `core:project` (modelo+formato) y `platform:persistence` (IO seguro). |
| **Asset System dividido en modelo + storage adapter** | La lógica de estados/relinking es pura; SAF/MediaStore son adapters. Mismo patrón que Project. |
| **Timeline Engine es dominio puro** | Un timeline no necesita Android. Vive 100% en Kotlin; la GPU/decodificación se conecta vía contratos. |
| **Visual Engine dividido en Scene Model + Render Engine** | El scene graph (qué hay en escena) es independiente de la ejecución (cómo se pinta). Permite que IMAGE y VIDEO compartan escena sin acoplar render. |
| **Audio separado en 4 capas** (Dominio / Realtime Runtime / Native DSP / Android Backend) | Es el requisito de realtime: lo que es determinista (DSP, callback) no puede vivir en el mismo proceso lógico que lo que no lo es. Ver `AUDIO-ENGINE.md`. |
| **Export separado en dominio + engine** | La cola y los estados son puros y persistibles; la ejecución (foreground service, WorkManager, notificaciones) es platform-bound. |
| **Se añade Studio Shell** | Los tres modos comparten un vocabulario de UX (navegación, undo, inspector, historial). Esa capa compartida evita duplicación entre modos. |
| **Se añade DeviceCapabilityProfile (platform:devices)** | El rendimiento es requisito arquitectónico; el perfil de capacidades gobierna proxies, presupuestos y estrategias. Debe existir desde el día uno. |
| **Se añade Cache Manager como feature** | Proxies/thumbnails/waveform se generan y purgan con reglas transversales. No pertenece a ningún engine en particular. |

## 4. Capas, responsabilidades y boundaries

### 4.1 CORE DOMAIN (pure Kotlin)

| Módulo | Responsabilidad | Prohibido conocer |
|---|---|---|
| `core:foundation` | Tipos de valor: `Timebase`, `Timecode`, `Rational`, geometría 2D, ids, matemática de edición | Android, IO, red |
| `core:project` | `ProjectDocument`, tipos de documento, settings, `schemaVersion`, migraciones, formato de serialización | Modos, engines, Android |
| `core:asset` | `AssetRef`, `AssetStatus`, biblioteca de assets, reglas de relinking | SAF/MediaStore (solo modelos) |
| `core:command` | Command, undo/redo, transacciones, coalescing, dirty state | UI, Android |
| `core:timeline` | Tracks, clips, rangos, trim/split, snapping, markers, selección, playhead, zoom | Render, decodificadores |
| `core:scene` | Scene graph: capas, transform, opacidad, blend, efectos, texto, color | GPU, Compose |
| `core:audio` | Tracks/clips de audio, ganancia, pan, fades, automation, effect chain (modelo) | Oboe/AAudio, buffers |
| `core:export` | `ExportJob`, estados, cola lógica, configuración de salida | WorkManager, MediaMuxer |

**Regla:** el dominio solo depende de Kotlin stdlib y `kotlinx.serialization` (necesaria porque el formato de proyecto es parte del contrato del dominio).

### 4.2 ENGINE LAYER

| Módulo | Responsabilidad | Notas |
|---|---|---|
| `media:engine` | Probing, metadata, codec discovery, thumbnails, waveform, proxies, cache de decode | Android; habla con contratos propios, no con Media3 directo |
| `engine:visual` | Transforma Scene → render graph; valida composición; soporta IMAGE y VIDEO | Depende de `core:scene` |
| `engine:render` | Planes de render (preview/final/auxiliar), scheduling GPU, frame caching | Depende de `platform:gpu` |
| `engine:audio` | Orquestación: build de graph de audio, transporte, metering; puente al runtime native | El DSP realtime vive en `native:audio` |
| `engine:export` | Ejecuta `ExportJob`: decodifica/procesa/compone/encodea/muxea; persistencia de cola | Usa `media:android` (Transformer/MediaCodec) |

### 4.3 PLATFORM LAYER (adapters)

Los adapters **implementan contratos** definidos por dominio/engines. Nada del dominio conoce sus clases.

| Adapter | Envuelve | Expone |
|---|---|---|
| `media:storage` | SAF, MediaStore, persisted URI permissions, app-private | `StorageLocator`, `MediaHandle`, `PermissionStatus` |
| `media:android` | Media3 ExoPlayer, Transformer, MediaCodec | `PlaybackController`, `ExportExecutor`, `CodecInfo` |
| `platform:gpu` | OpenGL ES 3.0+ | `GpuContext`, `TextureHandle`, `FramebufferHandle`, `ShaderProgram` |
| `platform:persistence` | File IO, journal, atomic replace | `ProjectStore`, `SnapshotManager` |
| `platform:devices` | `ActivityManager`, codec caps, térmica | `DeviceCapabilityProfile` |
| `native:audio` | Oboe/AAudio + DSP en C++ | `AudioEngineBridge` (frontera JNI única y coarse-grained) |

### 4.4 FEATURE / MODE / APP LAYERS

- **Features** (`features:media-source`, `features:cache`): funcionalidad transversal que consume engines y expone resultados a los modos.
- **Modes** (`modes:studio`, `modes:video`, `modes:audio`, `modes:image`): orquestadores de dominio + engines + features para una experiencia concreta. **Los modes consumen engines; los engines no conocen modes.**
- **App shell** (`app`): único punto de composición raíz: DI, Application lifecycle, navegación de entrada, arranque de recovery.

## 5. Dirección de dependencias

```text
app
 └─> modes:studio ─> modes:video / modes:audio / modes:image
        └───────────────┬──────────────────────┐
                        ▼                      ▼
                 features:*               engines:*
                 (media-source,          (visual, render, audio,
                  cache, diagnostics)     export, media:engine)
                        │                      │
                        └──────────┬───────────┘
                                   ▼
                          CORE DOMAIN (pure Kotlin)
                                   ▲
                                   │
                        PLATFORM LAYER (adapters)
                        │  media:storage │ media:android │
                        │  platform:gpu  │ platform:persistence │
                        │  platform:devices │ native:audio      │
```

Regla gráfica: **las flechas solo apuntan hacia el dominio.** Los adapters "apuntan hacia arriba" implementando contratos (dependency inversion).

## 6. Flujo de una acción del usuario (ejemplo: recortar clip de video)

```text
[UI Compose]  → user drags clip edge
    ↓
[MODE: video] → gesture → timeline selection/gesture mapping (snapping)
    ↓
[CORE: command] → `TrimClip` command → apply() → revisión del timeline
    ↓
[CORE: project] → dirty=true → autosave programado (journal + snapshot)
    ↓
[ENGINE: visual] → scene recompilado en playhead T (solo región afectada)
    ↓
[ENGINE: render] → render plan de PREVIEW → frame cache consultado
    ↓
[PLATFORM: gpu] → texturas + shaders → frame renderizado
    ↓
[PLATFORM: media:android] → decodificador (proxy) → frame entregado
    ↓
[UI] → frame visible + haptic confirmación de snapping
```

Y su paralelo no destructivo:

```text
[CORE: command] → undo() → timeline vuelve al estado anterior
[CORE: project] → revision−1 → autosave → dirty flag
```

## 7. Mapa de reutilización entre modos

| Recurso | VIDEO | AUDIO | IMAGE |
|---|---|---|---|
| Project Engine | ✓ | ✓ | ✓ |
| Asset System | ✓ | ✓ | ✓ |
| Command System | ✓ | ✓ | ✓ |
| Media Engine | ✓ | ✓ | ✓ |
| Timeline Engine | ✓ | ✓ | ~ (imagen puede usar un "timeline de una pista" para pinceladas históricas o nada) |
| Visual Engine | ✓ | — | ✓ |
| Audio Engine | ✓ | ✓ | (opcional futuro: video dentro de imagen) |
| Render Engine | ✓ | ~ (render de mezcla de audio ≠ GPU, pero el plan preview/final sí) | ✓ |
| Export Engine | ✓ | ✓ | ✓ |
| Studio Shell | ✓ | ✓ | ✓ |
| Cache Manager | ✓ | ✓ | ✓ |
| Media Source | ✓ | ✓ | ✓ |

**IMAGE sin timeline obligatorio:** el `Scene` de imagen es un canvas estático; el timeline solo aparece si el usuario quiere una edición "por pasos" (historia de comandos ya la cubre). No hay tiempo de reproducción.

## 8. Integración native y GPU (resumen)

- **GPU:** única vía `platform:gpu` (OpenGL ES 3.0+; GLSL ES 3.00). Todas las operaciones de composición/efectos de IMAGE y VIDEO pasan por ella. Ver `GPU-STRATEGY.md`.
- **Audio realtime:** única frontera JNI `native:audio` — coarse-grained, callbacks `onAudioReady`, sin allocations en callback. Ver `NATIVE-BOUNDARY.md` y `AUDIO-ENGINE.md`.
- **Media nativa de vídeo:** no hay JNI propio para codecs en V1: MediaCodec vía Media3 detrás de `media:android`. JNI solo donde hay razón técnica (DSP realtime, posiblemente aceleración de wavefrom en futuro).

## 9. Persistencia y recovery (resumen)

- Proyecto = documento versionado (`schemaVersion`) + journal + snapshots (`previous-known-good`).
- Autosave diferido por comandos; safe writes con `temp + fsync + rename`; validación en carga; migraciones por versión.
- Principio: **cache no es proyecto.** Ver `PERSISTENCE-RECOVERY.md`.

## 10. Estrategia de performance (resumen)

- `DeviceCapabilityProfile` calculado por medición (RAM, cores, codecs, resolución soportada, térmica) → perfiles `LOW / BALANCED / HIGH`.
- Proxies para preview; originales para render final; presupuestos de memoria por categoría.
- Ver `PERFORMANCE.md`, `MEMORY-STRATEGY.md`, `THREADING.md`.

## 11. Diagrama Mermaid — arquitectura completa

```mermaid
flowchart TB
    subgraph APP["APP SHELL"]
        A[:app — DI, lifecycle, arranque recovery]
    end

    subgraph MODE["MODE LAYER (orquestadores)"]
        SH[modes:studio]
        VM[modes:video]
        AM[modes:audio]
        IM[modes:image]
    end

    subgraph FEAT["FEATURE LAYER (transversal)"]
        FS[features:media-source]
        FC[features:cache]
        FD[features:diagnostics]
    end

    subgraph ENG["ENGINE LAYER"]
        ME[media:engine]
        VE[engine:visual]
        RE[engine:render]
        AE[engine:audio]
        EE[engine:export]
    end

    subgraph CORE["CORE DOMAIN (pure Kotlin)"]
        F[core:foundation]
        P[core:project]
        AS[core:asset]
        CM[core:command]
        TL[core:timeline]
        SC[core:scene]
        AD[core:audio]
        EX[core:export]
    end

    subgraph PLAT["PLATFORM LAYER (adapters)"]
        ST[media:storage]
        MA[media:android]
        GP[platform:gpu]
        PP[platform:persistence]
        DV[platform:devices]
        NA[native:audio]
    end

    A --> SH
    A --> VM & AM & IM
    SH --> VM & AM & IM
    VM & AM & IM --> FS & FC & FD
    VM & AM & IM --> ME & VE & RE & AE & EE
    FS --> ME & ST
    FC --> ME & PP
    FD --> DV
    ME --> MA & ST
    VE --> SC & GP
    RE --> VE & GP & ME
    AE --> AD & NA
    EE --> EX & MA & PP
    MA --> ST
    PLAT --> CORE
```

```mermaid
flowchart LR
    subgraph FLUJO["Flujo de una edición"]
        UI[UI] --> MD[Mode] --> DM[Domain] --> EN[Engine] --> PA[Platform abstraction] --> AI[Android implementation]
    end
```

## 12. Criterios de aceptación de esta arquitectura

1. VIDEO, AUDIO e IMAGE comparten al menos Project, Asset, Command, Media, Export y (cuando aplique) Timeline/Visual/Audio engines.
2. Ningún engine importa Compose ni conoce pantallas.
3. Media3, MediaCodec, SAF, MediaStore, WorkManager, OpenGL y Oboe no aparecen fuera de sus adapters (excepción controlada: `app` para lifecycle).
4. `core:project` desconoce los modos por completo.
5. Un crash a mitad de edición recupera el proyecto con journaling; borrar el cache no pierde nada.
6. `DeviceCapabilityProfile` existe desde el primer slice vertical.
