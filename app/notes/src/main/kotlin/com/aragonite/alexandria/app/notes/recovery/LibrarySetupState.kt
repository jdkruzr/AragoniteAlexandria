package com.aragonite.alexandria.app.notes.recovery

import com.aragonite.alexandria.core.reader.LibraryRecoveryPolicy.Reason

internal interface LibrarySetupActions {
    fun retry()
    fun create()
    fun prepare(reason: Reason)
    fun useFresh()
    fun inspect()
}

internal enum class SetupStatus {
    BUSY, EMPTY, LOCAL_ONLY, SELECTED, RECOVERY_REQUIRED, PRIVATE_UNAVAILABLE,
    PREPARATION_PENDING, PREPARED, STOPPED,
    /** Production only: storage decision, missing storage access, one-way activation confirmation. */
    NEEDS_STORAGE_CHOICE, NEEDS_STORAGE_PERMISSION, NEEDS_ACTIVATION,
}

/** No raw exception messages or secret-bearing objects belong in display state. */
internal data class LibrarySetupState(
    val status: SetupStatus,
    val detail: String,
    val identity: String = "",
    val archiveAvailable: Boolean = false,
    /** Production: a legacy-synced library kept untouched beside the one in use. */
    val legacyFile: String? = null,
) {
    val canPrepare get()=status in setOf(SetupStatus.LOCAL_ONLY,SetupStatus.SELECTED,SetupStatus.RECOVERY_REQUIRED)
    val canSwitch get()=status==SetupStatus.PREPARED
    val canResume get()=status==SetupStatus.PREPARATION_PENDING
    val busy get()=status==SetupStatus.BUSY
}
