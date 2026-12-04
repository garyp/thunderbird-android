package com.fsck.k9.ui.choosefolder

import com.fsck.k9.FakeLegacyAccount
import app.k9mail.legacy.ui.folder.DisplayFolder
import app.k9mail.legacy.ui.folder.DisplayFolderRepository
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import com.fsck.k9.ui.managefolders.FakeFolderManagementRepository
import com.fsck.k9.ui.managefolders.FolderOperation
import com.fsck.k9.ui.managefolders.FolderOperationEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import net.thunderbird.components.core.outcome.Outcome
import net.thunderbird.core.android.account.fake.FakeLegacyAccountManager
import net.thunderbird.feature.account.AccountId
import net.thunderbird.feature.mail.folder.api.data.FolderManagementError
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ChooseFolderViewModelTest {
    private val testDispatcher = UnconfinedTestDispatcher()
    private val account = FakeLegacyAccount.create()
    private val accountManager = FakeLegacyAccountManager(initialAccounts = listOf(account))
    private val folderManagementRepository = FakeFolderManagementRepository()
    private val testSubject = ChooseFolderViewModel(
        folderRepository = FakeDisplayFolderRepository(),
        folderManagementRepository = folderManagementRepository,
        accountManager = accountManager,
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
    fun `createFolder() should create top-level folder and report its ID`() {
        // Arrange
        folderManagementRepository.createdFolderId = 42L
        val results = mutableListOf<CreateFolderResult>()
        testSubject.getCreateFolderResults().observeForever { results.add(it) }

        // Act
        testSubject.createFolder(account.id, parentFolderId = null, parentDisplayName = null, name = " Receipts ")

        // Assert
        assertThat(folderManagementRepository.createCalls).containsExactly(
            FakeFolderManagementRepository.CreateCall(account.id, parentFolderId = null, name = " Receipts "),
        )
        assertThat(results).containsExactly(CreateFolderResult.Created(folderId = 42L, displayName = "Receipts"))
        assertThat(testSubject.getOperationInProgress().value).isEqualTo(false)
    }

    @Test
    fun `createFolder() should report failure`() {
        // Arrange
        folderManagementRepository.outcome = Outcome.failure(FolderManagementError.AlreadyExists)
        val results = mutableListOf<CreateFolderResult>()
        testSubject.getCreateFolderResults().observeForever { results.add(it) }

        // Act
        testSubject.createFolder(account.id, parentFolderId = null, parentDisplayName = null, name = "Receipts")

        // Assert
        assertThat(results).containsExactly(
            CreateFolderResult.Failed(
                FolderOperationEvent(FolderOperation.CREATE, FolderManagementError.AlreadyExists),
            ),
        )
    }

    @Test
    fun `createFolder() with parent should create subfolder and report its full display name`() {
        // Arrange
        accountManager.updateSync(account.id) { it.copy(folderPathDelimiter = ".") }
        testSubject.getFolderManagementSupported(account.id).observeForever { }
        folderManagementRepository.createdFolderId = 7L
        val results = mutableListOf<CreateFolderResult>()
        testSubject.getCreateFolderResults().observeForever { results.add(it) }

        // Act
        testSubject.createFolder(account.id, parentFolderId = 3L, parentDisplayName = "Shopping", name = "Receipts")

        // Assert
        assertThat(folderManagementRepository.createCalls).containsExactly(
            FakeFolderManagementRepository.CreateCall(account.id, parentFolderId = 3L, name = "Receipts"),
        )
        assertThat(results).containsExactly(
            CreateFolderResult.Created(folderId = 7L, displayName = "Shopping.Receipts"),
        )
    }

    @Test
    fun `getFolderManagementSupported() should return value from repository`() {
        // Arrange
        folderManagementRepository.isSupported = false
        var supported: Boolean? = null

        // Act
        testSubject.getFolderManagementSupported(account.id).observeForever { supported = it }

        // Assert
        assertThat(supported).isEqualTo(false)
    }

    private class FakeDisplayFolderRepository : DisplayFolderRepository {
        override fun getDisplayFoldersFlow(
            accountId: AccountId,
            includeHiddenFolders: Boolean,
        ): Flow<List<DisplayFolder>> = emptyFlow()

        override fun getDisplayFoldersFlow(accountId: AccountId): Flow<List<DisplayFolder>> = emptyFlow()
    }

}
