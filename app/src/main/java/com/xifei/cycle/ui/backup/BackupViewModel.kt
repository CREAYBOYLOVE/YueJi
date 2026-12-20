package com.xifei.cycle.ui.backup

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xifei.cycle.domain.backup.BackupError
import com.xifei.cycle.domain.backup.BackupResult
import com.xifei.cycle.domain.backup.BackupService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 导出页状态。
 *
 * 状态机（对应交付报告）：
 * - [Ready]：可编辑密码、可点导出；
 * - [Exporting]：服务执行中，按钮禁用（防重复点击）；
 * - [Success]：拿到导出文件，展示文件名/大小/时间，提供「分享备份文件」；
 * - [Failure]：按 [BackupError] 逐项展示中文文案。
 *
 * 密码不进 StateFlow：它是瞬时输入，不落 UI 状态、不写日志、不写 Bundle。
 * 页面的两个输入框由 Compose 侧 `remember` 持有（见 BackupScreen 的说明：
 * 密码刻意不进 SavedStateHandle、也不进 rememberSaveable 的 Bundle），点导出时才一次性传给服务。
 */
sealed interface BackupUiState {
    data object Ready : BackupUiState
    data object Exporting : BackupUiState
    data class Success(val file: File) : BackupUiState
    data class Failure(val error: BackupError) : BackupUiState
}

/** 一次性事件：分享需要 Activity 上下文启动外部 Intent，不能放进 State 反复触发。 */
sealed interface BackupEvent {
    data class ShareFile(val file: File) : BackupEvent
}

class BackupViewModel(
    private val backupService: BackupService,
    private val appContext: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow<BackupUiState>(BackupUiState.Ready)
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

    private val _events = MutableStateFlow<BackupEvent?>(null)
    val events: StateFlow<BackupEvent?> = _events.asStateFlow()

    /**
     * 导出。[isExporting] 期间直接返回，与界面按钮 disabled 形成双保险。
     *
     * 输出文件放在 `cacheDir/backups/`：这是数据层契约约定的位置，服务会确保父目录存在并原子替换。
     * 文件名用时间戳保证多次导出不互相覆盖；文件后缀对服务无语义，仅用于用户识别。
     */
    fun export(password: CharArray) {
        if (_uiState.value is BackupUiState.Exporting) return
        val outFile = File(File(appContext.cacheDir, "backups"), "yueji-backup-${System.currentTimeMillis()}.bak")
        viewModelScope.launch {
            _uiState.value = BackupUiState.Exporting
            val result = try {
                backupService.export(password, outFile)
            } catch (e: CancellationException) {
                BackupResult.Failure(BackupError.CANCELLED)
            } catch (e: Exception) {
                BackupResult.Failure(BackupError.IO_ERROR)
            } finally {
                // 服务只在内部复制并清零它自己的副本；调用方这份也用完即清。
                password.fill('\u0000')
            }
            when (result) {
                is BackupResult.Success -> _uiState.value = BackupUiState.Success(result.file)
                is BackupResult.Failure -> _uiState.value = BackupUiState.Failure(result.error)
            }
        }
    }

    /**
     * 为分享准备临时文件。
     *
     * FileProvider 的 `file_paths.xml` 只授权了 `cacheDir/shared/`，而导出文件在 `backups/`；
     * 直接把 backups 下的文件交给 `getUriForFile` 会抛「找不到已配置根目录」。
     * 因此这里先复制一份到 `shared/`（最小必要范围），再对副本授权。
     *
     * 复制/IO 在 Dispatchers.IO；失败时静默不发起分享（不弹编造的成功提示）。
     */
    fun prepareShare(file: File) {
        viewModelScope.launch {
            val sharedCopy = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(appContext.cacheDir, "shared").apply { if (!isDirectory) mkdirs() }
                    val target = File(dir, "yueji-backup-${System.currentTimeMillis()}.bak")
                    file.inputStream().use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                    target
                }.getOrNull()
            }
            if (sharedCopy != null) _events.value = BackupEvent.ShareFile(sharedCopy)
        }
    }

    fun consumeEvent() {
        _events.value = null
    }

    companion object {
        fun factory(service: BackupService, appContext: Context): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    BackupViewModel(service, appContext.applicationContext)
                }
            }
    }
}
