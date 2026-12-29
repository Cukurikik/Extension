package com.hutatsu.extension.manga.xcomic

import com.hutatsu.extension.api.model.ExtensionCapability
import com.hutatsu.extension.api.model.ExtensionCategory
import com.hutatsu.extension.api.model.ExtensionContract
import com.hutatsu.extension.api.model.ExtensionInfo
import com.hutatsu.extension.api.service.HutatsuExtensionService
import com.hutatsu.extension.api.source.BaseSource

class XComicExtensionService : HutatsuExtensionService() {
    private val sources by lazy { listOf(XComicSource()) }

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "xcomic",
        name = "XComic",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        apiVersion = ExtensionContract.API_VERSION,
        category = ExtensionCategory.MANGA,
        language = "en",
        description = "Secondary APK proof-of-concept extension for Hutatsu.",
        developer = "Hutatsu",
        nsfw = false,
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.CHAPTERS,
            ExtensionCapability.PAGES,
        ),
    )

    override fun provideSources(): List<BaseSource> = sources
}
