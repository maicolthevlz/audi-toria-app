package com.auditoria.core.asset

/** Estado derivado de resolver un asset (ASSET-MODEL.md §4). Nunca se persiste como contenido. */
enum class AssetStatus {
    AVAILABLE,
    MISSING,
    PERMISSION_LOST,
    CORRUPTED,
    REPLACED,
}

/** Resultado de inspeccionar físicamente una ubicación. Lo produce un adapter de plataforma. */
sealed interface LocationProbe {
    data class Accessible(val fingerprint: Fingerprint) : LocationProbe
    data object NotFound : LocationProbe
    data object PermissionDenied : LocationProbe
    data class Unreadable(val reason: String) : LocationProbe
}

/** Contrato de plataforma: inspecciona una ubicación sin modificar el archivo. */
fun interface AssetLocator {
    suspend fun probe(location: MediaLocation): LocationProbe
}

/** Reglas puras de resolución (ASSET-MODEL.md §6.2): dado lo observado, ¿qué estado tiene el asset? */
object AssetStatusResolver {
    fun resolve(asset: AssetRef, probe: LocationProbe): AssetStatus = when (probe) {
        is LocationProbe.Accessible ->
            if (asset.fingerprint.matches(probe.fingerprint)) AssetStatus.AVAILABLE else AssetStatus.REPLACED
        LocationProbe.NotFound -> AssetStatus.MISSING
        LocationProbe.PermissionDenied -> AssetStatus.PERMISSION_LOST
        is LocationProbe.Unreadable -> AssetStatus.CORRUPTED
    }

    suspend fun resolve(asset: AssetRef, locator: AssetLocator): AssetStatus =
        resolve(asset, locator.probe(asset.location))
}
