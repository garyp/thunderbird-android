package com.fsck.k9.ui.choosefolder

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.liveData
import androidx.lifecycle.viewModelScope
import app.k9mail.legacy.ui.folder.DisplayFolder
import app.k9mail.legacy.ui.folder.DisplayFolderRepository
import com.fsck.k9.helper.SingleLiveEvent
import com.fsck.k9.ui.managefolders.FolderOperation
import com.fsck.k9.ui.managefolders.FolderOperationEvent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.thunderbird.components.core.outcome.fold
import net.thunderbird.core.android.account.LegacyAccountManager
import net.thunderbird.feature.account.AccountId
import net.thunderbird.feature.mail.folder.api.FOLDER_DEFAULT_PATH_DELIMITER
import net.thunderbird.feature.mail.folder.api.FolderPathDelimiter
import net.thunderbird.feature.mail.folder.api.data.repository.FolderManagementRepository

@OptIn(ExperimentalCoroutinesApi::class)
class ChooseFolderViewModel(
    private val folderRepository: DisplayFolderRepository,
    private val folderManagementRepository: FolderManagementRepository,
    private val accountManager: LegacyAccountManager,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val inputFlow = MutableSharedFlow<DisplayMode>(replay = 1)
    private val foldersFlow = inputFlow
        .flatMapLatest { (account, showHiddenFolders) ->
            folderRepository.getDisplayFoldersFlow(account, showHiddenFolders)
        }
    private val operationInProgressLiveData = MutableLiveData(false)
    private val createFolderResultLiveData = SingleLiveEvent<CreateFolderResult>()
    private var folderManagementSupportedLiveData: LiveData<Boolean>? = null

    var isShowHiddenFolders: Boolean = false
        private set

    /**
     * The account's folder hierarchy delimiter. It's loaded before [getFolderManagementSupported] emits a value.
     */
    var folderPathDelimiter: FolderPathDelimiter = FOLDER_DEFAULT_PATH_DELIMITER
        private set

    fun getFolders(): LiveData<List<DisplayFolder>> {
        return foldersFlow.asLiveData()
    }

    fun setDisplayMode(accountId: AccountId, showHiddenFolders: Boolean) {
        isShowHiddenFolders = showHiddenFolders
        viewModelScope.launch {
            inputFlow.emit(DisplayMode(accountId, showHiddenFolders))
        }
    }

    fun getFolderManagementSupported(accountId: AccountId): LiveData<Boolean> {
        return folderManagementSupportedLiveData ?: liveData {
            withContext(ioDispatcher) { accountManager.findById(accountId) }?.let { account ->
                folderPathDelimiter = account.folderPathDelimiter
            }
            emit(folderManagementRepository.isSupported(accountId))
        }.also { folderManagementSupportedLiveData = it }
    }

    fun getOperationInProgress(): LiveData<Boolean> = operationInProgressLiveData

    fun getCreateFolderResults(): LiveData<CreateFolderResult> = createFolderResultLiveData

    /**
     * Creates a folder, so it can be chosen right away.
     *
     * @param parentFolderId The ID of the parent folder, or `null` to create the folder at the top level.
     * @param parentDisplayName The display name of the parent folder, used to build the new folder's display name.
     */
    fun createFolder(accountId: AccountId, parentFolderId: Long?, parentDisplayName: String?, name: String) {
        if (operationInProgressLiveData.value == true) return

        operationInProgressLiveData.value = true
        viewModelScope.launch {
            val outcome = folderManagementRepository.create(accountId, parentFolderId, name)
            val trimmedName = name.trim()
            val displayName = parentDisplayName?.let { "$it$folderPathDelimiter$trimmedName" } ?: trimmedName

            operationInProgressLiveData.value = false
            createFolderResultLiveData.value = outcome.fold(
                onSuccess = { folderId -> CreateFolderResult.Created(folderId, displayName) },
                onFailure = { error -> CreateFolderResult.Failed(FolderOperationEvent(FolderOperation.CREATE, error)) },
            )
        }
    }
}

sealed interface CreateFolderResult {
    /**
     * @param folderId The ID of the new folder, or `null` if it isn't in the local folder list (yet).
     */
    data class Created(val folderId: Long?, val displayName: String) : CreateFolderResult

    data class Failed(val event: FolderOperationEvent) : CreateFolderResult
}

private data class DisplayMode(val accountId: AccountId, val showHiddenFolders: Boolean)
