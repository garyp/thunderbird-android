package com.fsck.k9.ui.managefolders

import androidx.lifecycle.LiveData
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import com.fsck.k9.FakeLegacyAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import net.thunderbird.components.core.outcome.Outcome
import net.thunderbird.core.android.account.fake.FakeLegacyAccountManager
import net.thunderbird.feature.account.AccountId
import net.thunderbird.feature.mail.folder.FolderType
import net.thunderbird.feature.mail.folder.api.Folder
import net.thunderbird.feature.mail.folder.api.FolderDetails
import net.thunderbird.feature.mail.folder.api.FolderManagementOptions
import net.thunderbird.feature.mail.folder.api.data.FolderError
import net.thunderbird.feature.mail.folder.api.data.FolderManagementError
import net.thunderbird.feature.mail.folder.api.data.repository.FolderDetailsRepository
import net.thunderbird.feature.mail.folder.api.data.repository.PartialUpdatableFolderDetails
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FolderSettingsViewModelTest {
    private val testDispatcher = UnconfinedTestDispatcher()
    private val folderManagementRepository = FakeFolderManagementRepository(options = OPTIONS)
    private val account = FakeLegacyAccount.create()
    private val testSubject = FolderSettingsViewModel(
        accountManager = FakeLegacyAccountManager(initialAccounts = listOf(account)),
        folderDetailsRepository = FakeFolderDetailsRepository(),
        // MessagingController is a legacy class without an interface that can't be created in tests. The tested
        // code doesn't use it.
        messagingController = mock(),
        folderManagementRepository = folderManagementRepository,
        ioDispatcher = testDispatcher,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `menu should reflect folder management options`() {
        // Act
        loadFolderSettings()

        // Assert
        assertThat(testSubject.showCreateSubfolderInMenu).isTrue()
        assertThat(testSubject.showRenameFolderInMenu).isTrue()
        assertThat(testSubject.showMoveFolderInMenu).isTrue()
        assertThat(testSubject.showDeleteFolderInMenu).isFalse()
    }

    @Test
    fun `menu should hide folder management items when not supported`() {
        // Arrange
        folderManagementRepository.isSupported = false

        // Act
        loadFolderSettings()

        // Assert
        assertThat(testSubject.showCreateSubfolderInMenu).isFalse()
        assertThat(testSubject.showRenameFolderInMenu).isFalse()
        assertThat(testSubject.showDeleteFolderInMenu).isFalse()
    }

    @Test
    fun `showRenameFolderDialog() should use name and delimiter from options`() {
        // Arrange
        loadFolderSettings()
        val actions = testSubject.getActionEvents().collect()

        // Act
        testSubject.showRenameFolderDialog()

        // Assert
        assertThat(actions).containsExactly(
            Action.ShowRenameFolderDialog(currentName = "2026", folderPathDelimiter = "/", isTopLevel = false),
        )
    }

    @Test
    fun `onRenameFolder() should rename folder and report updated folder`() {
        // Arrange
        loadFolderSettings()
        val actions = testSubject.getActionEvents().collect()

        // Act
        testSubject.onRenameFolder("2027")

        // Assert
        assertThat(folderManagementRepository.renameCalls).containsExactly(
            FakeFolderManagementRepository.RenameCall(account.id, FOLDER_ID, "2027"),
        )
        val action = actions.single() as Action.ShowFolderOperationResult
        assertThat(action.event).isEqualTo(FolderOperationEvent(FolderOperation.RENAME, error = null))
        assertThat(action.updatedFolder).isEqualTo(FOLDER)
    }

    @Test
    fun `showMoveFolderPicker() should exclude subfolders and offer the top level`() {
        // Arrange
        loadFolderSettings()
        val actions = testSubject.getActionEvents().collect()

        // Act
        testSubject.showMoveFolderPicker()

        // Assert
        assertThat(actions).containsExactly(
            Action.ShowMoveFolderPicker(
                accountId = account.id,
                folderId = FOLDER_ID,
                excludedFolderIds = setOf(2L, 3L),
                showTopLevel = true,
            ),
        )
    }

    @Test
    fun `onMoveFolder() should move folder and report updated folder`() {
        // Arrange
        loadFolderSettings()
        val actions = testSubject.getActionEvents().collect()

        // Act
        testSubject.onMoveFolder(newParentFolderId = null)

        // Assert
        assertThat(folderManagementRepository.moveCalls).containsExactly(
            FakeFolderManagementRepository.MoveCall(account.id, FOLDER_ID, newParentFolderId = null),
        )
        val action = actions.single() as Action.ShowFolderOperationResult
        assertThat(action.event).isEqualTo(FolderOperationEvent(FolderOperation.MOVE, error = null))
        assertThat(action.updatedFolder).isEqualTo(FOLDER)
    }

    @Test
    fun `onDeleteFolderConfirmation() should report error`() {
        // Arrange
        loadFolderSettings()
        folderManagementRepository.outcome = Outcome.failure(FolderManagementError.HasSubfolders)
        val actions = testSubject.getActionEvents().collect()

        // Act
        testSubject.onDeleteFolderConfirmation()

        // Assert
        assertThat(folderManagementRepository.deleteCalls).containsExactly(
            FakeFolderManagementRepository.DeleteCall(account.id, FOLDER_ID),
        )
        assertThat(actions.single()).isInstanceOf<Action.ShowFolderOperationResult>()
            .transform { it.event }
            .isEqualTo(FolderOperationEvent(FolderOperation.DELETE, FolderManagementError.HasSubfolders))
    }

    private fun loadFolderSettings() {
        val results = testSubject.getFolderSettingsLiveData(account.id, FOLDER_ID).collect()
        assertThat(results.single()).isInstanceOf<FolderSettingsData>()
    }

    private fun <T> LiveData<T>.collect(): List<T> {
        return mutableListOf<T>().also { values -> observeForever { values.add(it) } }
    }

    private class FakeFolderDetailsRepository : FolderDetailsRepository {
        override suspend fun findById(accountId: AccountId, folderId: Long): Outcome<FolderDetails?, FolderError> {
            return Outcome.success(FOLDER_DETAILS.takeIf { folderId == FOLDER_ID })
        }

        override suspend fun update(accountId: AccountId, folderDetails: FolderDetails): Outcome<Unit, FolderError> {
            return Outcome.success(Unit)
        }

        override suspend fun update(
            accountId: AccountId,
            partialUpdate: PartialUpdatableFolderDetails,
        ): Outcome<Unit, FolderError> = Outcome.success(Unit)
    }

    private companion object {
        const val FOLDER_ID = 1L
        val FOLDER = Folder(id = FOLDER_ID, name = "Work/2026", type = FolderType.REGULAR, isLocalOnly = false)
        val FOLDER_DETAILS = FolderDetails(
            folder = FOLDER,
            isInTopGroup = false,
            isIntegrate = false,
            isSyncEnabled = true,
            isVisible = true,
            isNotificationsEnabled = false,
            isPushEnabled = false,
        )
        val OPTIONS = FolderManagementOptions(
            name = "2026",
            isTopLevel = false,
            folderPathDelimiter = "/",
            canCreateSubfolder = true,
            canRename = true,
            canMove = true,
            canDelete = false,
            subfolderIds = setOf(2L, 3L),
        )
    }
}
