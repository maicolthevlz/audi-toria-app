package com.auditoria.app

import android.app.Application
import android.content.ComponentCallbacks2
import com.auditoria.core.project.PermissionReleasePolicy
import com.auditoria.core.project.ProjectLifecycle
import com.auditoria.features.mediasource.ProjectMediaLibrary
import com.auditoria.media.engine.MediaProber
import com.auditoria.media.engine.ThumbnailCache
import com.auditoria.media.storage.SafStorage
import com.auditoria.modes.studio.StudioDependencies
import com.auditoria.platform.persistence.FileProjectStore
import kotlinx.coroutines.Dispatchers

/**
 * Composición raíz (MODULE-MAP §3.1): única pieza que conoce las implementaciones concretas.
 * Proyectos en `filesDir` (datos críticos); derivados en `cacheDir` (desechables).
 */
class AuditoriaApplication : Application() {

    lateinit var studioDependencies: StudioDependencies
        private set

    private lateinit var thumbnails: ThumbnailCache

    override fun onCreate() {
        super.onCreate()
        val storage = SafStorage(contentResolver, appPrivateRoot = filesDir)
        val prober = MediaProber(this)
        thumbnails = ThumbnailCache(this, uriResolver = { storage.uriOf(it.location) })
        val store = FileProjectStore(root = filesDir)
        val releasePolicy = PermissionReleasePolicy(store)
        studioDependencies = StudioDependencies(
            store = store,
            lifecycle = ProjectLifecycle(appVersion = BuildConfig.VERSION_NAME),
            ioDispatcher = Dispatchers.IO,
            libraryFactory = { session, scope ->
                ProjectMediaLibrary(session, storage, prober, thumbnails, scope, releasePolicy = releasePolicy)
            },
            // StudioViewModel lo llama ya en el dispatcher de E/S.
            releaseGrants = { candidates, openDocument ->
                releasePolicy.releasable(candidates, openDocument)
                    .forEach { storage.releaseReadPermission(storage.uriOf(it)) }
            },
        )
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) thumbnails.trimMemory()
    }
}
