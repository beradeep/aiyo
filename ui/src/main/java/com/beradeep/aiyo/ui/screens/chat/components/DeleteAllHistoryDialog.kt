package com.beradeep.aiyo.ui.screens.chat.components

import androidx.compose.runtime.Composable
import com.beradeep.aiyo.ui.basics.components.AlertDialog

@Composable
fun DeleteAllHistoryDialog(
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        onConfirmClick = onDelete,
        title = "Delete All History",
        text = buildString {
            append("Are you sure you want to delete all other conversations and their messages? ")
            append("They will be permanently removed. ")
            append("Your settings and the current chat will not be affected.")
        },
        confirmButtonText = "Delete All",
        dismissButtonText = "Cancel"
    )
}
