package com.watchtv.data

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

enum class StartupStage(val message: String) {
    CONNECTING("正在检测软件源…"),
    RETRYING("正在重新连接软件源…"),
    CATALOG("正在准备首页与分类…"),
    WARMING("正在准备首屏与片库…"),
}

data class StartupCatalog(
    val home: Home,
    val categories: List<Category>,
    val hotKeywords: List<String>,
    val categoryError: String?,
    val initialLibrary: MoviePage?,
)

class StartupCoordinator(
    private val checkSite: suspend () -> Unit,
    private val loadHome: suspend () -> Home,
    private val loadCategories: suspend () -> List<Category>,
    private val loadKeywords: suspend () -> List<String>,
    private val warmImages: suspend (Home) -> Unit,
    private val loadLibrary: suspend (String) -> MoviePage,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun load(checkConnection: Boolean = true, onHomeReady: suspend (Home) -> Unit = {},
        onStage: (StartupStage) -> Unit): StartupCatalog = withContext(dispatcher) {
        if (checkConnection) {
            var connected = false
            var failure: IOException = IOException("软件源连接超时，请检查网络")
            for (attempt in 0..1) {
                onStage(if (attempt == 0) StartupStage.CONNECTING else StartupStage.RETRYING)
                try {
                    connected = withTimeoutOrNull(5_000) { checkSite(); true } == true
                    if (connected) break
                } catch (e: CancellationException) { throw e }
                catch (e: ApiException) { throw e }
                catch (e: SiteUnavailableException) { throw e }
                catch (e: IOException) { failure = e }
            }
            if (!connected) throw failure
        }
        onStage(StartupStage.CATALOG)
        coroutineScope {
            val homeRequest = async { withTimeoutOrNull(20_000) { loadHome() } ?: throw IOException("首页加载超时，请重试或检查软件源") }
            val categoryRequest = async {
                try {
                    val result = withTimeoutOrNull(5_000) { loadCategories() }
                    result to if (result == null) "分类请求超时" else null
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null to "分类暂不可用" }
            }
            val keywordRequest = async {
                try { withTimeoutOrNull(2_500) { loadKeywords() }.orEmpty() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { emptyList() }
            }
            val home = homeRequest.await()
            onHomeReady(home)
            val (categories, categoryError) = categoryRequest.await()
            onStage(StartupStage.WARMING)
            val warming = async {
                try { withTimeoutOrNull(1_200) { warmImages(home) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { }
            }
            val library = async {
                categories?.firstOrNull()?.let { category ->
                    try { withTimeoutOrNull(1_500) { loadLibrary(category.id) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                }
            }
            warming.await()
            StartupCatalog(home, categories.orEmpty(), keywordRequest.await(), categoryError, library.await())
        }
    }
}
