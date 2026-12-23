package com.auditoria.core.asset

import kotlinx.serialization.Serializable

/**
 * Colección inmutable de assets de un proyecto, en orden de importación.
 * Toda mutación devuelve una nueva instancia.
 */
@Serializable
data class AssetLibrary(
    val assets: List<AssetRef> = emptyList(),
) {
    val size: Int get() = assets.size

    operator fun get(id: AssetId): AssetRef? = assets.firstOrNull { it.id == id }

    /** Asset ya importado que apunta al mismo archivo (misma ubicación o misma huella). */
    fun findDuplicate(location: MediaLocation, fingerprint: Fingerprint): AssetRef? =
        assets.firstOrNull { it.location == location || it.fingerprint.matches(fingerprint) }

    fun add(asset: AssetRef): AssetLibrary {
        require(this[asset.id] == null) { "Asset ${asset.id} already exists" }
        return copy(assets = assets + asset)
    }

    fun remove(id: AssetId): AssetLibrary = copy(assets = assets.filterNot { it.id == id })

    fun replace(asset: AssetRef): AssetLibrary {
        require(this[asset.id] != null) { "Asset ${asset.id} does not exist" }
        return copy(assets = assets.map { if (it.id == asset.id) asset else it })
    }

    companion object {
        val EMPTY = AssetLibrary()
    }
}
