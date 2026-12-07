package com.fsck.k9.ui.managefolders

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.liveData
import androidx.lifecycle.viewModelScope
import app.k9mail.legacy.ui.folder.DisplayFolder
import app.k9mail.legacy.ui.folder.DisplayFolderRepository
import com.fsck.k9.helper.SingleLiveEvent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.thunderbird.components.core.outcome.fold
import net.thunderbird.core.android.account.LegacyAccountManager
import net.thunderbird.feature.account.AccountId
import net.thunderbird.feature.mail.folder.api.FOLDER_DEFAULT_PATH_DELIMITER
import net.thunderbird.feature.mail.folder.api.FolderPathDelimiter
import net.thunderbird.feature.mail.folder.api.data.repository.FolderManagementRepository

class ManageFoldersViewModel(
    private val folderRepository: DisplayFolderRepository,
    private val folderManagementRepository: FolderManagementRepository,
    private val accountManager: LegacyAccountManager,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val operationInProgressLiveData = MutableLiveData(false)
    private val operationEventLiveData = SingleLiveEvent<FolderOperationEvent>()
    private var folderManagementSupportedLiveData: LiveData<Boolean>? = null

    /**
     * The account's folder hierarchy delimiter. It's loaded before [getFolderManagementSupported] emits a value.
     */
    var folderPathDelimiter: FolderPathDelimiter = FOLDER_DEFAULT_PATH_DELIMITER
        private set

    fun getFolders(accountId: AccountId): LiveData<List<DisplayFolder>> {
        return folderRepository.getDisplayFoldersFlow(accountId, includeHiddenFolders = true).asLiveData()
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

    fun getOperationEvents(): LiveData<FolderOperationEvent> = operationEventLiveData

    fun createFolder(accountId: AccountId, name: String) {
        if (operationInProgressLiveData.value == true) return

        operationInProgressLiveData.value = true
        viewModelScope.launch {
            val outcome = folderManagementRepository.create(accountId, parentFolderId = null, name = name)

            operationInProgressLiveData.value = false
            operationEventLiveData.value = FolderOperationEvent(
                operation = FolderOperation.CREATE,
                error = outcome.fold(onSuccess = { null }, onFailure = { it }),
            )
        }
    }
}
