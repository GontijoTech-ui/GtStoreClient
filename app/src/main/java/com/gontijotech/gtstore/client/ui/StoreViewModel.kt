package com.gontijotech.gtstore.client.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gontijotech.gtstore.client.data.CatalogBuilder
import com.gontijotech.gtstore.client.data.CatalogCounters
import com.gontijotech.gtstore.client.data.CatalogGame
import com.gontijotech.gtstore.client.data.CatalogRegionGroup
import com.gontijotech.gtstore.client.data.GitHubReleaseInfo
import com.gontijotech.gtstore.client.data.GitHubUpdateChecker
import com.gontijotech.gtstore.client.data.PackageKind
import com.gontijotech.gtstore.client.data.StorePackage
import com.gontijotech.gtstore.client.data.StoreRepository
import com.gontijotech.gtstore.client.data.UnauthorizedLicenseException
import com.gontijotech.gtstore.client.security.GtSecurityVault
import com.gontijotech.gtstore.client.server.PackageInjectionEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

enum class StoreScreen {
    HOME,
    CATALOG,
    DOWNLOADS
}

sealed class LicenseGateState {
    object Checking : LicenseGateState()
    data class Required(val errorMessage: String? = null) : LicenseGateState()
    object Activating : LicenseGateState()
    object Authorized : LicenseGateState()
}

enum class PackageSendStatus {
    IDLE,
    SENDING,
    SENT,
    FAILED
}

enum class ToastKind {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

data class ToastState(
    val message: String,
    val kind: ToastKind,
    val id: Long = System.currentTimeMillis()
)

sealed class InjectionModalState {
    object Hidden : InjectionModalState()
    object Preparing : InjectionModalState()
    data class Success(
        val packageTitle: String,
        val ps4Ip: String,
        val isDirect: Boolean
    ) : InjectionModalState()

    data class Error(
        val packageTitle: String,
        val cusa: String,
        val catalogIndex: Int,
        val reason: String
    ) : InjectionModalState()
}

sealed class AppUpdateState {
    object Hidden : AppUpdateState()
    data class Available(
        val release: GitHubReleaseInfo,
        val currentVersion: String
    ) : AppUpdateState()

    data class Downloading(
        val release: GitHubReleaseInfo,
        val progress: Float
    ) : AppUpdateState()

    data class NeedsInstallPermission(
        val release: GitHubReleaseInfo,
        val apkFile: File
    ) : AppUpdateState()

    data class Error(
        val release: GitHubReleaseInfo,
        val message: String
    ) : AppUpdateState()
}

class StoreViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private val IPV4_REGEX = Regex(
            """^((25[0-5]|2[0-4]\d|[01]?\d\d?)\.){3}(25[0-5]|2[0-4]\d|[01]?\d\d?)$"""
        )
    }

    private val repository = StoreRepository(application.applicationContext)
    private val updateChecker = GitHubUpdateChecker(application.applicationContext)
    private val injectionEngine = PackageInjectionEngine(application.applicationContext, 8080)

    private val _licenseGateState = MutableStateFlow<LicenseGateState>(LicenseGateState.Checking)
    val licenseGateState: StateFlow<LicenseGateState> = _licenseGateState.asStateFlow()

    private val _currentScreen = MutableStateFlow(StoreScreen.HOME)
    val currentScreen: StateFlow<StoreScreen> = _currentScreen.asStateFlow()

    private val _isCloudOnline = MutableStateFlow(true)
    val isCloudOnline: StateFlow<Boolean> = _isCloudOnline.asStateFlow()

    private val _ps4IpInput = MutableStateFlow("")
    val ps4IpInput: StateFlow<String> = _ps4IpInput.asStateFlow()

    private val _savedPs4Ip = MutableStateFlow("")

    private val _allPackages = MutableStateFlow<List<StorePackage>>(emptyList())
    private val _games = MutableStateFlow<List<CatalogGame>>(emptyList())

    private val _counters = MutableStateFlow(CatalogCounters())
    val counters: StateFlow<CatalogCounters> = _counters.asStateFlow()

    private val _isLoadingCatalog = MutableStateFlow(true)
    val isLoadingCatalog: StateFlow<Boolean> = _isLoadingCatalog.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val filteredGames: StateFlow<List<CatalogGame>> = combine(_games, _searchQuery) { games, query ->
        val norm = CatalogBuilder.normalizeSearchText(query)
        if (norm.isBlank()) {
            games
        } else {
            val tokens = norm.split(" ").filter { it.isNotBlank() }
            games.filter { game ->
                tokens.all { tok -> game.searchIndex.contains(tok) }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _activeGame = MutableStateFlow<CatalogGame?>(null)
    val activeGame: StateFlow<CatalogGame?> = _activeGame.asStateFlow()

    val relatedPackagesByKind: StateFlow<Map<PackageKind, List<StorePackage>>> =
        combine(_activeGame, _allPackages) { game, packages ->
            if (game == null) emptyMap() else CatalogBuilder.getRelatedPackages(game, packages)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val regionGroups: StateFlow<List<CatalogRegionGroup>> =
        combine(_activeGame, _allPackages) { game, packages ->
            if (game == null) emptyList() else CatalogBuilder.buildRegionGroups(game, packages)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _packageStatuses = MutableStateFlow<Map<Int, PackageSendStatus>>(emptyMap())
    val packageStatuses: StateFlow<Map<Int, PackageSendStatus>> = _packageStatuses.asStateFlow()

    private val _modalState = MutableStateFlow<InjectionModalState>(InjectionModalState.Hidden)
    val modalState: StateFlow<InjectionModalState> = _modalState.asStateFlow()

    private val _appUpdateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Hidden)
    val appUpdateState: StateFlow<AppUpdateState> = _appUpdateState.asStateFlow()

    private val _toastState = MutableStateFlow<ToastState?>(null)
    val toastState: StateFlow<ToastState?> = _toastState.asStateFlow()

    private val _focusIpEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val focusIpEvent: SharedFlow<Unit> = _focusIpEvent.asSharedFlow()

    private val _installApkEvent = MutableSharedFlow<File>(extraBufferCapacity = 1)
    val installApkEvent: SharedFlow<File> = _installApkEvent.asSharedFlow()

    private var isInjecting = false
    private var toastJob: Job? = null

    init {
        viewModelScope.launch {
            val saved = repository.savedPs4IpFlow.first()
            if (saved.isNotBlank()) {
                _savedPs4Ip.value = saved
                _ps4IpInput.value = saved
            }
        }

        viewModelScope.launch {
            bootstrapLicenseAndCatalog()
        }

        viewModelScope.launch {
            checkForAppUpdate()
        }

        viewModelScope.launch {
            while (isActive) {
                delay(30_000L)
                checkCloudStatus()
            }
        }
    }

    fun navigateTo(screen: StoreScreen) {
        _currentScreen.value = screen
    }

    fun openGameDownloads(game: CatalogGame) {
        _activeGame.value = game
        _currentScreen.value = StoreScreen.DOWNLOADS
    }

    fun navigateBack(): Boolean {
        return when (_currentScreen.value) {
            StoreScreen.DOWNLOADS -> {
                _currentScreen.value = StoreScreen.CATALOG
                true
            }
            StoreScreen.CATALOG -> {
                _currentScreen.value = StoreScreen.HOME
                true
            }
            StoreScreen.HOME -> false
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun updatePs4IpInput(value: String) {
        _ps4IpInput.value = value
    }

    fun savePs4Ip() {
        val raw = _ps4IpInput.value.trim()
        if (raw.isBlank() || raw == "192.168.0.X" || !IPV4_REGEX.matches(raw)) {
            showToast("Digite um IP IPv4 válido do PS4 (ex: 192.168.0.15).", ToastKind.WARNING)
            _focusIpEvent.tryEmit(Unit)
            return
        }
        viewModelScope.launch {
            repository.savePs4Ip(raw)
            _savedPs4Ip.value = raw
            _ps4IpInput.value = raw
            showToast("Endereço IP do console salvo!", ToastKind.SUCCESS)
        }
    }

    private suspend fun bootstrapLicenseAndCatalog() {
        val appCtx = getApplication<Application>().applicationContext
        if (GtSecurityVault.isDebugTamperDetected(appCtx)) {
            repository.clearSession()
            _licenseGateState.value = LicenseGateState.Required("Depuração não permitida nesta build.")
            return
        }
        val active = repository.verifyOrRefreshSession()
        if (!active) {
            _licenseGateState.value = LicenseGateState.Required()
            return
        }
        _licenseGateState.value = LicenseGateState.Authorized
        val cached = repository.loadCachedPackages()
        if (cached.isNotEmpty()) {
            applyPackages(cached)
            _isLoadingCatalog.value = false
        }
        checkCloudStatus()
        loadCatalog(showSuccessToast = false)
    }

    fun activateLicense(licenseKey: String) {
        if (_licenseGateState.value is LicenseGateState.Activating) return
        _licenseGateState.value = LicenseGateState.Activating
        viewModelScope.launch {
            val res = repository.activateLicense(licenseKey)
            res.onSuccess {
                _licenseGateState.value = LicenseGateState.Authorized
                showToast("Licença ativada com sucesso!", ToastKind.SUCCESS)
                val cached = repository.loadCachedPackages()
                if (cached.isNotEmpty()) {
                    applyPackages(cached)
                    _isLoadingCatalog.value = false
                }
                checkCloudStatus()
                loadCatalog(showSuccessToast = false)
            }.onFailure { err ->
                _licenseGateState.value = LicenseGateState.Required(
                    errorMessage = err.message ?: "Não foi possível ativar a licença."
                )
            }
        }
    }

    fun refreshCatalog() {
        if (_licenseGateState.value !is LicenseGateState.Authorized) return
        viewModelScope.launch {
            checkCloudStatus()
            loadCatalog(showSuccessToast = true)
        }
    }

    private suspend fun checkCloudStatus() {
        _isCloudOnline.value = repository.checkCloudStatus()
    }

    private suspend fun loadCatalog(showSuccessToast: Boolean) {
        if (_allPackages.value.isEmpty()) {
            _isLoadingCatalog.value = true
        }
        val result = repository.fetchCatalogFromFirebase()
        result.onSuccess { list ->
            applyPackages(list)
            if (showSuccessToast) {
                showToast("Catálogo atualizado! (${list.size} PKGs)", ToastKind.SUCCESS)
            }
        }.onFailure { err ->
            if (err is UnauthorizedLicenseException) {
                _allPackages.value = emptyList()
                _games.value = emptyList()
                _licenseGateState.value = LicenseGateState.Required(err.message)
            } else if (showSuccessToast) {
                showToast("Não foi possível atualizar o catálogo (${err.message ?: "rede"}).", ToastKind.WARNING)
            }
        }
        _isLoadingCatalog.value = false
    }

    private fun applyPackages(packages: List<StorePackage>) {
        _allPackages.value = packages
        _counters.value = CatalogBuilder.computeCounters(packages)
        val builtGames = CatalogBuilder.buildCatalog(packages)
        _games.value = builtGames
        val currentActive = _activeGame.value
        if (currentActive != null) {
            builtGames.firstOrNull { it.key == currentActive.key }?.let { refreshed ->
                _activeGame.value = refreshed
            }
        }
    }

    fun dismissModal() {
        if (isInjecting) return
        _modalState.value = InjectionModalState.Hidden
    }

    private suspend fun checkForAppUpdate() {
        val result = updateChecker.checkLatestRelease() ?: return
        val release = result.latestRelease ?: return
        if (_appUpdateState.value is AppUpdateState.Hidden) {
            _appUpdateState.value = AppUpdateState.Available(
                release = release,
                currentVersion = result.currentVersion
            )
        }
    }

    fun dismissUpdateDialog() {
        if (_appUpdateState.value is AppUpdateState.Downloading) return
        _appUpdateState.value = AppUpdateState.Hidden
    }

    fun startAppUpdate() {
        val release = when (val current = _appUpdateState.value) {
            is AppUpdateState.Available -> current.release
            is AppUpdateState.Error -> current.release
            else -> return
        }

        if (release.apkDownloadUrl.isBlank()) {
            _appUpdateState.value = AppUpdateState.Error(
                release = release,
                message = "Nenhum arquivo APK foi encontrado nesta release. Use o botão abaixo para baixar pelo navegador."
            )
            return
        }

        _appUpdateState.value = AppUpdateState.Downloading(release = release, progress = 0f)

        viewModelScope.launch {
            val result = updateChecker.downloadApk(
                apkUrl = release.apkDownloadUrl,
                expectedSizeBytes = release.apkSizeBytes,
                onProgress = { pct ->
                    _appUpdateState.value = AppUpdateState.Downloading(
                        release = release,
                        progress = pct
                    )
                }
            )

            result.onSuccess { apkFile ->
                if (updateChecker.canRequestPackageInstalls()) {
                    _appUpdateState.value = AppUpdateState.Hidden
                    _installApkEvent.tryEmit(apkFile)
                } else {
                    _appUpdateState.value = AppUpdateState.NeedsInstallPermission(
                        release = release,
                        apkFile = apkFile
                    )
                }
            }.onFailure { err ->
                _appUpdateState.value = AppUpdateState.Error(
                    release = release,
                    message = err.message ?: "Não foi possível baixar a atualização."
                )
            }
        }
    }

    fun onAppResumed() {
        val current = _appUpdateState.value
        if (current is AppUpdateState.NeedsInstallPermission && updateChecker.canRequestPackageInstalls()) {
            _appUpdateState.value = AppUpdateState.Hidden
            _installApkEvent.tryEmit(current.apkFile)
        }
    }

    fun showToast(message: String, kind: ToastKind = ToastKind.INFO) {
        toastJob?.cancel()
        val state = ToastState(message = message, kind = kind)
        _toastState.value = state
        toastJob = viewModelScope.launch {
            delay(4_000L)
            if (_toastState.value?.id == state.id) {
                _toastState.value = null
            }
        }
    }

    fun dismissToast() {
        toastJob?.cancel()
        _toastState.value = null
    }

    private fun resolveActivePs4Ip(): String {
        val typed = _ps4IpInput.value.trim()
        if (typed.isNotBlank() && typed != "192.168.0.X" && IPV4_REGEX.matches(typed)) return typed
        val saved = _savedPs4Ip.value.trim()
        if (saved.isNotBlank() && saved != "192.168.0.X" && IPV4_REGEX.matches(saved)) return saved
        return ""
    }

    fun sendPackageToPs4(pkg: StorePackage) {
        if (_licenseGateState.value !is LicenseGateState.Authorized) return
        val catalogIndex = pkg.resolveIndex()
        val currentStatus = _packageStatuses.value[catalogIndex] ?: PackageSendStatus.IDLE
        if (isInjecting || currentStatus == PackageSendStatus.SENDING) return

        val targetIp = resolveActivePs4Ip()
        if (targetIp.isBlank()) {
            showToast("Informe um IP IPv4 válido do PS4 na barra superior antes de enviar.", ToastKind.WARNING)
            _focusIpEvent.tryEmit(Unit)
            return
        }

        isInjecting = true
        setPackageStatus(catalogIndex, PackageSendStatus.SENDING)
        _modalState.value = InjectionModalState.Preparing

        viewModelScope.launch {
            var cusa = pkg.extractCusa()
            var effectivePkg = pkg
            try {
                effectivePkg = repository.fetchLivePackageSnapshot(catalogIndex.coerceAtLeast(1), pkg)
                cusa = effectivePkg.extractCusa()

                val directPkgUrl = effectivePkg.resolveDirectPkgUrl()
                val typeTag = effectivePkg.resolvePackageKind().label
                val catCode = effectivePkg.resolveCategoryCode()
                val contentId = effectivePkg.normalizedContentId()

                if (directPkgUrl.isBlank() && effectivePkg.sourceUrl.isBlank()) {
                    throw IllegalStateException("Este pacote não possui URL válida configurada.")
                }
                if (catalogIndex <= 0) {
                    throw IllegalStateException("Este pacote não possui catalogIndex válido.")
                }
                if (contentId.isBlank()) {
                    throw IllegalStateException("Este pacote não possui Content-ID real no catálogo.")
                }

                val output = injectionEngine.inject(
                    PackageInjectionEngine.InjectInput(
                        ps4Ip = targetIp,
                        packageUrl = directPkgUrl,
                        sourceUrl = effectivePkg.sourceUrl,
                        catalogIndex = catalogIndex.toString(),
                        title = effectivePkg.title.ifBlank { "Jogo PS4" },
                        contentId = contentId,
                        category = catCode,
                        type = typeTag,
                        cusa = cusa,
                        version = effectivePkg.version,
                        fileName = effectivePkg.fileName,
                        size = effectivePkg.size,
                        iconUrl = effectivePkg.resolveCoverUrl()
                    )
                )

                if (output.success) {
                    setPackageStatus(catalogIndex, PackageSendStatus.SENT)
                    if (output.renewed && output.packageUrl.isNotBlank()) {
                        updateCachedPackageUrl(catalogIndex, output.packageUrl)
                    }
                    _modalState.value = InjectionModalState.Success(
                        packageTitle = effectivePkg.title.ifBlank { "Pacote PS4" },
                        ps4Ip = targetIp,
                        isDirect = output.method == "DIRECT_PAYLOAD"
                    )
                } else {
                    throw IllegalStateException(
                        output.error.ifBlank { "Não foi possível concluir o envio ao PS4." }
                    )
                }
            } catch (err: UnauthorizedLicenseException) {
                setPackageStatus(catalogIndex, PackageSendStatus.IDLE)
                _modalState.value = InjectionModalState.Hidden
                _allPackages.value = emptyList()
                _games.value = emptyList()
                _licenseGateState.value = LicenseGateState.Required(err.message)
            } catch (err: Exception) {
                setPackageStatus(catalogIndex, PackageSendStatus.FAILED)
                _modalState.value = InjectionModalState.Error(
                    packageTitle = effectivePkg.title.ifBlank { "Pacote PS4" },
                    cusa = cusa,
                    catalogIndex = catalogIndex.coerceAtLeast(1),
                    reason = err.message ?: "Erro desconhecido."
                )
            } finally {
                isInjecting = false
            }
        }
    }

    private fun setPackageStatus(catalogIndex: Int, status: PackageSendStatus) {
        _packageStatuses.value = _packageStatuses.value.toMutableMap().apply {
            put(catalogIndex, status)
        }
    }

    private fun updateCachedPackageUrl(catalogIndex: Int, newUrl: String) {
        val updated = _allPackages.value.map { item ->
            if (item.resolveIndex() == catalogIndex) item.copy(url = newUrl) else item
        }
        _allPackages.value = updated
    }
}
