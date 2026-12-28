package com.example.webedge

/** Per Google subject. Only a header published after a verified Drive transfer is bound. */
internal enum class DrivePasskeyState {
    OFF, PENDING, DRAFT, BOUND, INVALID;

    companion object {
        fun from(binding: String?, draft: String?): DrivePasskeyState = when {
            binding == null -> OFF
            binding == "pending" && draft == null -> PENDING
            binding == "pending" -> if (valid(checkNotNull(draft))) DRAFT else INVALID
            valid(binding) -> BOUND
            else -> INVALID
        }

        private fun valid(header: String) = try {
            DriveVault.parseHeader(header)
            true
        } catch (_: IllegalArgumentException) { false }
    }
}

internal class DriveSetupRequired : Exception()

/** Called only when Drive has no encrypted snapshot and the account has no established binding. */
internal suspend fun enrollDriveKey(
    draft: DriveVault?, picker: Boolean, allowCreate: Boolean,
    choose: suspend () -> DriveVault, create: suspend () -> DriveVault
): DriveVault = when {
    draft != null -> draft
    picker -> choose()
    allowCreate -> create()
    else -> throw DriveSetupRequired()
}
