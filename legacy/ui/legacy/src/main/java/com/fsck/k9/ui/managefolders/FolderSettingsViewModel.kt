package com.fsck.k9.ui.managefolders

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.liveData
import androidx.lifecycle.viewModelScope
import com.fsck.k9.controller.MessagingController
import com.fsck.k9.helper.SingleLiveEvent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.thunderbird.components.core.outcome.Outcome
import net.thunderbird.components.core.outcome.fold
import net.thunderbird.core.android.account.LegacyAccount
import net.thunderbird.core.android.account.LegacyAccountManager
import net.thunderbird.feature.account.AccountId
import net.thunderbird.feature.mail.folder.api.Folder
import net.thunderbird.feature.mail.folder.api.FolderDetails
import net.thunderbird.feature.mail.folder.api.FolderManagementOptions
import net.thunderbird.feature.mail.folder.api.data.FolderManagementError
import net.thunderbird.feature.mail.folder.api.data.repository.FolderDetailsRepository
import net.thunderbird.feature.mail.folder.api.data.repository.FolderManagementRepository
import net.thunderbird.legacy.logging.Log

private const val TAG = "FolderSettingsViewModel"

private const val NO_FOLDER_ID = 0L

@Suppress("TooManyFunctions")
class FolderSettingsViewModel(
    private val accountManager: LegacyAccountManager,
    private val folderDetailsRepository: FolderDetailsRepository,
    private val messagingController: MessagingController,
    private val folderManagementRepository: FolderManagementRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val actionLiveData = SingleLiveEvent<Action>()
    private val operationInProgressLiveData = MutableLiveData(false)
    private var folderSettingsLiveData: LiveData<FolderSettingsResult>? = null

    private lateinit var accountId: AccountId
    private var folderId: Long = NO_FOLDER_ID
    private var folderManagementOptions: FolderManagementOptions? = null

    val showClearFolderInMenu: Boolean
        get() = this::accountId.isInitialized && folderId != NO_FOLDER_ID

    val showCreateSubfolderInMenu: Boolean
        get() = folderManagementOptions?.canCreateSubfolder == true

    val showRenameFolderInMenu: Boolean
        get() = folderManagementOptions?.canRename == true

    val showMoveFolderInMenu: Boolean
        get() = folderManagementOptions?.canMove == true

    val showDeleteFolderInMenu: Boolean
        get() = folderManagementOptions?.canDelete == true

    fun getFolderSettingsLiveData(accountId: AccountId, folderId: Long): LiveData<FolderSettingsResult> {
        return folderSettingsLiveData ?: createFolderSettingsLiveData(accountId, folderId).also {
            folderSettingsLiveData = it
        }
    }

    private fun createFolderSettingsLiveData(
        accountId: AccountId,
        folderId: Long,
    ): LiveData<FolderSettingsResult> {
        return liveData(context = viewModelScope.coroutineContext) {
            val folderDetails = folderDetailsRepository.loadFolderDetails(accountId, folderId)
            if (folderDetails == null) {
                Log.w(TAG, "Folder with ID $folderId not found")
                emit(FolderNotFound)
                return@liveData
            }

            this@FolderSettingsViewModel.accountId = accountId
            this@FolderSettingsViewModel.folderId = folderId
            this@FolderSettingsViewModel.folderManagementOptions = loadFolderManagementOptions(accountId, folderId)

            val folderSettingsData = FolderSettingsData(
                folder = folderDetails.folder,
                dataStore = FolderSettingsDataStore(folderDetailsRepository, accountId, folderDetails),
            )
            emit(folderSettingsData)
        }
    }

    private suspend fun loadAccount(accountId: AccountId): LegacyAccount = withContext(ioDispatcher) {
        accountManager.findById(accountId) ?: error("Missing account: $accountId")
    }

    private suspend fun loadFolderManagementOptions(
        accountId: AccountId,
        folderId: Long,
    ): FolderManagementOptions? {
        if (!folderManagementRepository.isSupported(accountId)) return null

        return folderManagementRepository.getOptions(accountId, folderId).fold(
            onSuccess = { it },
            onFailure = { null },
        )
    }

    private suspend fun FolderDetailsRepository.loadFolderDetails(
        accountId: AccountId,
        folderId: Long,
    ): FolderDetails? = withContext(ioDispatcher) {
        findById(accountId, folderId).fold(onSuccess = { it }, onFailure = { null })
    }

    fun showClearFolderConfirmationDialog() {
        sendActionEvent(Action.ShowClearFolderConfirmationDialog)
    }

    fun onClearFolderConfirmation() {
        messagingController.clearFolder(accountId, folderId)
    }

    fun showCreateSubfolderDialog() {
        val options = folderManagementOptions ?: return
        sendActionEvent(Action.ShowCreateSubfolderDialog(options.folderPathDelimiter))
    }

    fun showRenameFolderDialog() {
        val options = folderManagementOptions ?: return
        sendActionEvent(
            Action.ShowRenameFolderDialog(
                currentName = options.name,
                folderPathDelimiter = options.folderPathDelimiter,
                isTopLevel = options.isTopLevel,
            ),
        )
    }

    fun showDeleteFolderConfirmationDialog() {
        sendActionEvent(Action.ShowDeleteFolderConfirmationDialog)
    }

    fun onCreateSubfolder(name: String) {
        performFolderOperation(FolderOperation.CREATE) {
            folderManagementRepository.create(accountId, parentFolderId = folderId, name = name)
        }
    }

    fun showMoveFolderPicker() {
        val options = folderManagementOptions ?: return
        sendActionEvent(
            Action.ShowMoveFolderPicker(
                accountId = accountId,
                folderId = folderId,
                excludedFolderIds = options.subfolderIds,
                showTopLevel = !options.isTopLevel,
            ),
        )
    }

    /**
     * @param newParentFolderId The ID of the new parent folder, or `null` to move the folder to the top level.
     */
    fun onMoveFolder(newParentFolderId: Long?) {
        performFolderOperation(FolderOperation.MOVE) {
            folderManagementRepository.move(accountId, folderId, newParentFolderId)
        }
    }

    fun onRenameFolder(newName: String) {
        performFolderOperation(FolderOperation.RENAME) {
            folderManagementRepository.rename(accountId, folderId, newName)
        }
    }

    fun onDeleteFolderConfirmation() {
        performFolderOperation(FolderOperation.DELETE) {
            folderManagementRepository.delete(accountId, folderId)
        }
    }

    private fun <T> performFolderOperation(
        operation: FolderOperation,
        block: suspend () -> Outcome<T, FolderManagementError>,
    ) {
        // A restored dialog can deliver its result before the folder settings were loaded, e.g. after process death.
        if (!this::accountId.isInitialized || folderId == NO_FOLDER_ID) return
        if (operationInProgressLiveData.value == true) return

        operationInProgressLiveData.value = true
        viewModelScope.launch {
            val event = FolderOperationEvent(
                operation = operation,
                error = block().fold(onSuccess = { null }, onFailure = { it }),
            )

            val changesName = operation == FolderOperation.RENAME || operation == FolderOperation.MOVE
            val updatedFolder = if (changesName && event.isSuccess) {
                // Reload the cached folder settings when the view is recreated, so they show the new name.
                folderSettingsLiveData = null
                folderManagementOptions = loadFolderManagementOptions(accountId, folderId)
                folderDetailsRepository.loadFolderDetails(accountId, folderId)?.folder
            } else {
                null
            }

            operationInProgressLiveData.value = false
            sendActionEvent(Action.ShowFolderOperationResult(event, updatedFolder))
        }
    }

    fun getOperationInProgress(): LiveData<Boolean> = operationInProgressLiveData

    fun getActionEvents(): LiveData<Action> = actionLiveData

    private fun sendActionEvent(action: Action) {
        actionLiveData.value = action
    }
}

sealed class FolderSettingsResult
object FolderNotFound : FolderSettingsResult()
data class FolderSettingsData(val folder: Folder, val dataStore: FolderSettingsDataStore) : FolderSettingsResult()

sealed class Action {
    object ShowClearFolderConfirmationDialog : Action()
    data class ShowCreateSubfolderDialog(val folderPathDelimiter: String) : Action()
    data class ShowMoveFolderPicker(
        val accountId: AccountId,
        val folderId: Long,
        val excludedFolderIds: Set<Long>,
        val showTopLevel: Boolean,
    ) : Action()
    data class ShowRenameFolderDialog(
        val currentName: String,
        val folderPathDelimiter: String,
        val isTopLevel: Boolean,
    ) : Action()
    object ShowDeleteFolderConfirmationDialog : Action()
    data class ShowFolderOperationResult(
        val event: FolderOperationEvent,
        val updatedFolder: Folder?,
    ) : Action()
}
