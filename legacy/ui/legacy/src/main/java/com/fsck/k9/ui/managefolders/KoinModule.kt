package com.fsck.k9.ui.managefolders

import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val manageFoldersUiModule = module {
    viewModel {
        ManageFoldersViewModel(
            folderRepository = get(),
            folderManagementRepository = get(),
            accountManager = get(),
        )
    }
    viewModel {
        FolderSettingsViewModel(
            accountManager = get(),
            folderDetailsRepository = get(),
            messagingController = get(),
            folderManagementRepository = get(),
        )
    }
}
