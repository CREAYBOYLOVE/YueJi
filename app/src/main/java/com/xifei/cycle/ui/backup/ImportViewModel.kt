package com.xifei.cycle.ui.backup

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xifei.cycle.domain.backup.BackupError
import com.xifei.cycle.domain.backup.BackupInspection
import com.xifei.cycle.domain.backup.BackupMeta
import com.xifei.cycle.domain.backup.BackupService
import com.xifei.cycle.domain.backup.ImportResult
import com.xifei.cycle.domain.backup.ImportStats
import com.xifei.cycle.domain.backup.ImportStrategy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 导入阶段。
 *
 * 状态机（对应交付报告）——**两阶段 inspect**，与数据层
 * `BackupService.inspect(file, password = null)` 的重载一一对应：
 * - [PICK_FILE] → [COPYING] → [INSPECTING]（无密码，只读文件头）
 *   → [INSPECT_FAILED] / [HEADER_OK]
 * - [HEADER_OK] → [REVEALING]（带密码 inspect，解密读元数据）
 *   → [REVEAL_FAILED]（密码错/损坏/版本不符） / [REVIEW]（五项元数据可用）
 * - [REVIEW]：强制选策略；REPLACE 走二次确认；
 *   → [IMPORTING] → [SUCCESS] / [CANCELLED] / [FAILURE]
 *
 * 关键不变量：
 * 1. 服务只接受 [File]，Uri 先复制到 `cacheDir/imports/` 再交给 inspect/import；
 * 2. 第一步无密码 inspect 只查文件头，**不派生密钥、不读载荷**；
 *    第二步带密码 inspect 才拿到真实 [BackupMeta]，绝不往明文头里写元数据；
 * 3. [strategy] 默认 null，未选策略时不允许开始导入（按钮 disabled + 本类双重保证）；
 * 4. REPLACE 的二次确认在界面：只有 [confirmReplace] 会进入 IMPORTING；
 * 5. [cancelImport] 真正 cancel 协程 Job，服务在事务边界响应取消并回滚；
 * 6. 任何失败/取消都带「未改动数据」语义，且**不展示任何统计数字**；
 * 7. 密码只存在于 ViewModel 的瞬时字段 [pendingPassword]（不进 [ImportUiState]、
 *    不进 StateFlow/Bundle/日志），带密码 inspect 成功后暂存一次供 import 复用，
 *    导入结束/重选文件/[reset]/[onCleared] 时立刻清零。
 */
enum class ImportPhase {
    PICK_FILE,
    COPYING,
    INSPECTING,
    INSPECT_FAILED,
    /** 无密码头部检查通过；等待用户输入密码查看元数据。 */
    HEADER_OK,
    /** 带密码 inspect 执行中。 */
    REVEALING,
    /** 带密码 inspect 失败：WRONG_PASSWORD / CORRUPTED_FILE / UNSUPPORTED_VERSION / IO_ERROR。 */
    REVEAL_FAILED,
    /** 五项元数据已拿到，可选策略并导入。 */
    REVIEW,
    IMPORTING,
    SUCCESS,
    CANCELLED,
    FAILURE,
}

data class ImportUiState(
    val phase: ImportPhase = ImportPhase.PICK_FILE,
    /** 用户所选文件的展示名（content Uri 的 DISPLAY_NAME，取不到时界面用兜底文案）。 */
    val displayName: String = "",
    val file: File? = null,
    val fileSizeBytes: Long = 0L,
    /** 带密码 inspect 成功后拿到的真实元信息；HEADER_OK 阶段恒为 null。 */
    val meta: BackupMeta? = null,
    /** 第一步（无密码）头部检查错误。 */
    val inspectError: BackupError? = null,
    /** 第二步（带密码）解密/解析错误。 */
    val revealError: BackupError? = null,
    val strategy: ImportStrategy? = null,
    val showReplaceConfirm: Boolean = false,
    val stats: ImportStats? = null,
    val failure: BackupError? = null,
) {
    /** 只有进入 REVIEW、已选策略、且未弹确认框时才允许「开始导入」。 */
    val canStartImport: Boolean
        get() = phase == ImportPhase.REVIEW && strategy != null && !showReplaceConfirm
}

class ImportViewModel(
    private val backupService: BackupService,
    private val appContext: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ImportUiState())
    val uiState: StateFlow<ImportUiState> = _uiState.asStateFlow()

    /** 复制/头部检查/带密码检查共用的只读任务；重选文件时取消。 */
    private var ioJob: Job? = null
    /** 真正写库的导入 Job；取消按钮 cancel 它，让服务在事务边界回滚。 */
    private var importJob: Job? = null

    /**
     * 带密码 inspect 成功后暂存的密码，供随后的 import 复用（用户只输入一次）。
     *
     * 刻意不放进 [ImportUiState]：它不会进入 StateFlow、SavedStateHandle、Bundle 或日志。
     * 导入开始时把所有权转移给导入 Job；重选文件/[reset]/[onCleared] 时立刻清零。
     */
    private var pendingPassword: CharArray? = null

    /**
     * 用户从系统文件选择器拿到 Uri 后调用。
     *
     * 先复制到 `cacheDir/imports/`：既是服务契约（只收 File），也避免把
     * `content://` Uri 的临时读写权限暴露给服务层；复制全程在 IO 线程。
     * 随后做**第一步**无密码 inspect，只校验文件头，不解密载荷。
     */
    fun onFileChosen(uri: Uri, displayName: String) {
        cancelAll()
        _uiState.value = ImportUiState(phase = ImportPhase.COPYING, displayName = displayName)

        ioJob = viewModelScope.launch {
            val copied = copyToCache(uri)
            if (copied == null) {
                _uiState.value = ImportUiState(
                    phase = ImportPhase.INSPECT_FAILED,
                    displayName = displayName,
                    inspectError = BackupError.IO_ERROR,
                )
                return@launch
            }

            _uiState.value = ImportUiState(
                phase = ImportPhase.INSPECTING,
                displayName = displayName,
                file = copied,
                fileSizeBytes = copied.length(),
            )

            // 第一步：password = null，只读明文头（存在性 → 大小 → magic → 版本）。
            val inspection = safeInspect(copied, null)
            if (inspection.error != null) {
                _uiState.value = _uiState.value.copy(
                    phase = ImportPhase.INSPECT_FAILED,
                    inspectError = inspection.error,
                )
                return@launch
            }

            // 防御：契约规定无密码时 meta 恒为 null；若实现意外返回 meta，直接进 REVIEW，
            // 但仍保留「先看元数据再决定策略」的顺序。
            if (inspection.meta != null) {
                _uiState.value = _uiState.value.copy(
                    phase = ImportPhase.REVIEW,
                    meta = inspection.meta,
                )
                return@launch
            }

            // 头部检查通过：等待用户输入密码查看真实元数据。
            _uiState.value = _uiState.value.copy(phase = ImportPhase.HEADER_OK)
        }
    }

    /**
     * 第二步：用户输入密码后调用。
     *
     * 带密码 inspect 会做 KDF + GCM 解密 + JSON 解析，拿到真实 [BackupMeta]；
     * 密码错/篡改/版本不符各自返回对应 error，界面在 REVEAL_FAILED 里逐项提示。
     * 成功后暂存这份密码供 import 复用，避免用户输两遍。
     */
    fun revealMeta(password: CharArray) {
        val current = _uiState.value
        if (current.phase != ImportPhase.HEADER_OK &&
            current.phase != ImportPhase.REVEAL_FAILED
        ) return
        val file = current.file ?: return

        // 立即从调用方（输入框 toCharArray 的结果）接手一份自己的拷贝并清掉调用方数组。
        val owned = password.copyOf()
        password.fill('\u0000')
        pendingPassword?.fill('\u0000')
        pendingPassword = null

        ioJob?.cancel()
        _uiState.value = current.copy(phase = ImportPhase.REVEALING, revealError = null)

        ioJob = viewModelScope.launch {
            try {
                val inspection = safeInspect(file, owned)
                when {
                    inspection.error != null -> {
                        _uiState.value = _uiState.value.copy(
                            phase = ImportPhase.REVEAL_FAILED,
                            revealError = inspection.error,
                        )
                    }

                    inspection.meta == null -> {
                        // 契约：带密码成功必须返回 meta，否则视作损坏；绝不进入 REVIEW 编造数字。
                        _uiState.value = _uiState.value.copy(
                            phase = ImportPhase.REVEAL_FAILED,
                            revealError = BackupError.CORRUPTED_FILE,
                        )
                    }

                    else -> {
                        // 把 owned 的所有权转交给 pendingPassword（供 import 复用）。
                        pendingPassword = owned
                        _uiState.value = _uiState.value.copy(
                            phase = ImportPhase.REVIEW,
                            meta = inspection.meta,
                            revealError = null,
                        )
                    }
                }
            } finally {
                // 失败或取消时 owned 没有转交出去，立刻清零；成功转交时 pendingPassword === owned。
                if (pendingPassword !== owned) owned.fill('\u0000')
            }
        }
    }

    /** 策略单选：默认未选；只在 REVIEW（元数据已核对）阶段可选。 */
    fun selectStrategy(strategy: ImportStrategy) {
        val current = _uiState.value
        if (current.phase != ImportPhase.REVIEW) return
        _uiState.value = current.copy(strategy = strategy, showReplaceConfirm = false)
    }

    /** 点「开始导入」：MERGE 直接执行；REPLACE 先弹二次确认，绝不在这里直接写库。 */
    fun startImport() {
        val current = _uiState.value
        if (!current.canStartImport) return
        val strategy = current.strategy ?: return
        if (strategy == ImportStrategy.REPLACE) {
            _uiState.value = current.copy(showReplaceConfirm = true)
            return
        }
        launchImport(strategy)
    }

    fun dismissReplaceConfirm() {
        val current = _uiState.value
        if (current.phase == ImportPhase.REVIEW) {
            _uiState.value = current.copy(showReplaceConfirm = false)
        }
    }

    /** 二次确认里点「确认替换」——这是 REPLACE 唯一进入导入的入口。 */
    fun confirmReplace() {
        val current = _uiState.value
        if (current.phase != ImportPhase.REVIEW ||
            current.strategy != ImportStrategy.REPLACE ||
            !current.showReplaceConfirm
        ) return
        launchImport(ImportStrategy.REPLACE)
    }

    private fun launchImport(strategy: ImportStrategy) {
        val file = _uiState.value.file ?: return
        // 从 pendingPassword 取走所有权：导入 Job 独占这份数组并在 finally 清零。
        val password = pendingPassword ?: run {
            // 防御：没有已验证的密码不允许导入，退回「输入密码查看内容」。
            _uiState.value = _uiState.value.copy(
                phase = ImportPhase.HEADER_OK,
                showReplaceConfirm = false,
            )
            return
        }
        pendingPassword = null

        importJob?.cancel()
        _uiState.value = _uiState.value.copy(
            phase = ImportPhase.IMPORTING,
            showReplaceConfirm = false,
            failure = null,
            stats = null,
        )
        importJob = viewModelScope.launch {
            val result: ImportResult = try {
                backupService.import(file, password, strategy)
            } catch (e: CancellationException) {
                // 服务内部已把取消映射成 ImportResult.Cancelled；这里兜底外层 Job 被 cancel 的情形。
                ImportResult.Cancelled
            } catch (e: Exception) {
                ImportResult.Failure(BackupError.IO_ERROR)
            } finally {
                // 用完即清：不留存密码副本，也不写日志。
                password.fill('\u0000')
            }
            // 防御：若期间被 reset/onFileChosen 换走了状态，旧 Job 不得再覆盖。
            if (_uiState.value.phase != ImportPhase.IMPORTING) {
                importJob = null
                return@launch
            }
            _uiState.value = when (result) {
                is ImportResult.Success -> _uiState.value.copy(
                    phase = ImportPhase.SUCCESS,
                    stats = result.stats,
                )

                ImportResult.Cancelled -> _uiState.value.copy(phase = ImportPhase.CANCELLED)

                is ImportResult.Failure -> _uiState.value.copy(
                    phase = ImportPhase.FAILURE,
                    failure = result.error,
                )
            }
            importJob = null
        }
    }

    /** 取消正在执行的导入：cancel 真正的协程 Job，让服务在事务边界回滚。 */
    fun cancelImport() {
        if (_uiState.value.phase != ImportPhase.IMPORTING) return
        importJob?.cancel()
    }

    /** 回到「重新选文件」的干净起点。 */
    fun reset() {
        cancelAll()
        _uiState.value = ImportUiState()
    }

    private fun cancelAll() {
        ioJob?.cancel()
        ioJob = null
        importJob?.cancel()
        importJob = null
        pendingPassword?.fill('\u0000')
        pendingPassword = null
    }

    override fun onCleared() {
        cancelAll()
        super.onCleared()
    }

    /** inspect 不抛业务异常；只把「取消」原样抛回，其余统一映射成 IO_ERROR。 */
    private suspend fun safeInspect(file: File, password: CharArray?): BackupInspection =
        try {
            backupService.inspect(file, password)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackupInspection(null, BackupError.IO_ERROR)
        }

    /** Uri → `cacheDir/imports/import-*.bak`；取消原样抛回，其余 IO 失败返回 null。 */
    private suspend fun copyToCache(uri: Uri): File? = withContext(Dispatchers.IO) {
        try {
            val dir = File(appContext.cacheDir, "imports").apply { if (!isDirectory) mkdirs() }
            val target = File(dir, "import-${System.currentTimeMillis()}.bak")
            val input = appContext.contentResolver.openInputStream(uri) ?: return@withContext null
            input.use { stream ->
                FileOutputStream(target).use { out -> stream.copyTo(out) }
            }
            target
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        fun factory(service: BackupService, appContext: Context): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    ImportViewModel(service, appContext.applicationContext)
                }
            }
    }
}
