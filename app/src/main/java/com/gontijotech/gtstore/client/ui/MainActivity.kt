package com.gontijotech.gtstore.client.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gontijotech.gtstore.client.resolver.HosterWebHost
import com.gontijotech.gtstore.client.service.LocalBridgeService
import com.gontijotech.gtstore.client.ui.components.AppUpdateDialog
import com.gontijotech.gtstore.client.ui.components.FloatingToastBanner
import com.gontijotech.gtstore.client.ui.components.GTStoreHeader
import com.gontijotech.gtstore.client.ui.components.InjectionStatusModal
import com.gontijotech.gtstore.client.ui.screens.CatalogScreen
import com.gontijotech.gtstore.client.ui.screens.DownloadsScreen
import com.gontijotech.gtstore.client.ui.screens.HomeScreen
import com.gontijotech.gtstore.client.ui.screens.LicenseActivationScreen
import com.gontijotech.gtstore.client.ui.theme.GTColors
import com.gontijotech.gtstore.client.ui.theme.GTStoreTheme
import java.io.File

class MainActivity : ComponentActivity() {

    companion object {
        private const val CHAVE_PIX_DOACAO = "023.999.741-74"
        private const val WHATSAPP_ADMIN = "5564992259727"
    }

    private var hosterContainer: FrameLayout? = null

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* opcional para FGS */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        requestPostNotificationsIfNeeded()
        startLocalBridgeService()

        val hiddenHosterFrame = FrameLayout(this).apply {
            alpha = 0.01f
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
        }
        hosterContainer = hiddenHosterFrame

        setContent {
            GTStoreTheme {
                GTStoreAppRoot(
                    hosterContainer = hiddenHosterFrame,
                    onCopyPix = ::copyPixKey,
                    onOpenWhatsApp = ::openWhatsApp
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!LocalBridgeService.isRunning) {
            startLocalBridgeService()
        }
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    private fun startLocalBridgeService() {
        runCatching {
            val intent = Intent(this, LocalBridgeService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
    }

    private fun copyPixKey(viewModel: StoreViewModel) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Chave Pix GTSTORE", CHAVE_PIX_DOACAO))
            viewModel.showToast("Chave Pix ($CHAVE_PIX_DOACAO) copiada com sucesso!", ToastKind.SUCCESS)
        } else {
            viewModel.showToast("Chave Pix: $CHAVE_PIX_DOACAO", ToastKind.WARNING)
        }
    }

    private fun openWhatsApp(message: String?) {
        val uriString = if (message.isNullOrBlank()) {
            "https://wa.me/$WHATSAPP_ADMIN"
        } else {
            "https://wa.me/$WHATSAPP_ADMIN?text=${Uri.encode(message)}"
        }
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uriString)))
        }
    }

    override fun onDestroy() {
        HosterWebHost.registerHostContainer(null)
        hosterContainer = null
        super.onDestroy()
    }
}

@Composable
private fun GTStoreAppRoot(
    hosterContainer: FrameLayout,
    onCopyPix: (StoreViewModel) -> Unit,
    onOpenWhatsApp: (String?) -> Unit,
    viewModel: StoreViewModel = viewModel()
) {
    val licenseGateState by viewModel.licenseGateState.collectAsStateWithLifecycle()
    val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val isCloudOnline by viewModel.isCloudOnline.collectAsStateWithLifecycle()
    val ps4IpInput by viewModel.ps4IpInput.collectAsStateWithLifecycle()
    val counters by viewModel.counters.collectAsStateWithLifecycle()
    val filteredGames by viewModel.filteredGames.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val isLoadingCatalog by viewModel.isLoadingCatalog.collectAsStateWithLifecycle()
    val activeGame by viewModel.activeGame.collectAsStateWithLifecycle()
    val relatedPackages by viewModel.relatedPackagesByKind.collectAsStateWithLifecycle()
    val packageStatuses by viewModel.packageStatuses.collectAsStateWithLifecycle()
    val modalState by viewModel.modalState.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val toastState by viewModel.toastState.collectAsStateWithLifecycle()

    val ipFocusRequester = remember { FocusRequester() }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.focusIpEvent.collect {
            runCatching { ipFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.installApkEvent.collect { apkFile ->
            val launched = launchApkInstaller(context, apkFile)
            if (!launched) {
                viewModel.showToast(
                    "Não foi possível abrir o instalador do APK automaticamente.",
                    ToastKind.ERROR
                )
            }
        }
    }

    BackHandler(enabled = modalState !is InjectionModalState.Hidden) {
        viewModel.dismissModal()
    }

    BackHandler(
        enabled = modalState is InjectionModalState.Hidden &&
            licenseGateState is LicenseGateState.Authorized &&
            currentScreen != StoreScreen.HOME
    ) {
        viewModel.navigateBack()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GTColors.ObsidianDeep)
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            GTColors.CobaltGlowTop,
                            GTColors.ObsidianBase,
                            GTColors.ObsidianDeep
                        ),
                        center = Offset(size.width * 0.5f, 0f),
                        radius = size.maxDimension * 0.85f
                    )
                )
            }
    ) {
        // Container oculto para a única WebView temporária (silenciada) usada somente na renovação de links
        AndroidView(
            factory = {
                HosterWebHost.registerHostContainer(hosterContainer)
                hosterContainer
            },
            update = { view ->
                HosterWebHost.registerHostContainer(view)
            },
            modifier = Modifier.fillMaxSize()
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            when (val gate = licenseGateState) {
                is LicenseGateState.Authorized -> {
                    GTStoreHeader(
                        currentScreen = currentScreen,
                        isCloudOnline = isCloudOnline,
                        ps4IpInput = ps4IpInput,
                        ipFocusRequester = ipFocusRequester,
                        onBrandClick = { viewModel.navigateTo(StoreScreen.HOME) },
                        onNavHome = { viewModel.navigateTo(StoreScreen.HOME) },
                        onNavCatalog = { viewModel.navigateTo(StoreScreen.CATALOG) },
                        onPs4IpChange = viewModel::updatePs4IpInput,
                        onSaveIp = viewModel::savePs4Ip
                    )

                    Box(modifier = Modifier.weight(1f)) {
                        Crossfade(
                            targetState = currentScreen,
                            animationSpec = tween(durationMillis = 200),
                            label = "screen_crossfade"
                        ) { screen ->
                            when (screen) {
                                StoreScreen.HOME -> {
                                    HomeScreen(
                                        counters = counters,
                                        onCopyPix = { onCopyPix(viewModel) },
                                        onEnterCatalog = { viewModel.navigateTo(StoreScreen.CATALOG) },
                                        onOpenSupportWhatsApp = { onOpenWhatsApp(null) }
                                    )
                                }

                                StoreScreen.CATALOG -> {
                                    CatalogScreen(
                                        counters = counters,
                                        games = filteredGames,
                                        searchQuery = searchQuery,
                                        isLoading = isLoadingCatalog,
                                        onSearchChange = viewModel::updateSearchQuery,
                                        onRefresh = viewModel::refreshCatalog,
                                        onOpenGame = viewModel::openGameDownloads
                                    )
                                }

                                StoreScreen.DOWNLOADS -> {
                                    DownloadsScreen(
                                        game = activeGame,
                                        groupedPackages = relatedPackages,
                                        packageStatuses = packageStatuses,
                                        onBackToCatalog = { viewModel.navigateTo(StoreScreen.CATALOG) },
                                        onSendPackage = viewModel::sendPackageToPs4
                                    )
                                }
                            }
                        }
                    }
                }
                else -> {
                    LicenseActivationScreen(
                        isChecking = gate is LicenseGateState.Checking,
                        isActivating = gate is LicenseGateState.Activating,
                        errorMessage = (gate as? LicenseGateState.Required)?.errorMessage,
                        onActivate = viewModel::activateLicense,
                        onContactSupport = {
                            onOpenWhatsApp("Olá! Preciso ativar ou trocar o aparelho da minha licença GTSTORE Cliente.")
                        }
                    )
                }
            }
        }

        FloatingToastBanner(
            toast = toastState,
            onDismiss = viewModel::dismissToast,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        )

        InjectionStatusModal(
            state = modalState,
            onDismiss = viewModel::dismissModal,
            onContactSupport = { err ->
                val text = buildString {
                    append("Olá! Tive uma falha ao enviar um arquivo na GTSTORE.\n\n")
                    append("🎮 Jogo: ${err.packageTitle.ifBlank { "Desconhecido" }}\n")
                    append("🆔 CUSA: ${err.cusa.ifBlank { "-" }}\n")
                    append("📦 Índice: #${err.catalogIndex}\n")
                    append("❌ Erro: ${err.reason}")
                }
                onOpenWhatsApp(text)
            }
        )

        AppUpdateDialog(
            state = appUpdateState,
            onDismiss = viewModel::dismissUpdateDialog,
            onConfirmUpdate = viewModel::startAppUpdate,
            onOpenInstallPermission = { openInstallUnknownSourcesSettings(context) },
            onOpenInBrowser = { url ->
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
        )
    }
}

private fun launchApkInstaller(context: Context, apkFile: File): Boolean {
    return runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

private fun openInstallUnknownSourcesSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
