package io.github.zcteo.totpvault

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import java.util.UUID

/** 文本/文件导入共用流程：解析、确认、失败行查看、批量写入。 */
object ImportFlow {
    fun importText(
        activity: Activity,
        text: String,
        emptyMessageRes: Int = R.string.text_import_empty,
        onFinished: () -> Unit = { activity.finish() }
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            toast(activity, activity.getString(emptyMessageRes))
            return
        }
        val result = OtpauthUri.parseLines(trimmed)
        val parsed = result.entries
        val failed = result.failedLines
        if (parsed.isEmpty()) {
            showFailedLines(activity, failed)
            return
        }
        val items = parsed.map { it.toEntry() }
        if (failed.isNotEmpty()) {
            ConfirmDialog.show(
                activity = activity,
                message = activity.getString(R.string.text_import_partial_confirm, items.size, failed.size),
                confirmText = activity.getString(R.string.import_),
                cancelText = activity.getString(R.string.action_cancel),
                neutralText = activity.getString(R.string.text_import_view_failed),
                onNeutral = { showFailedLines(activity, failed) },
                onConfirm = { importAfterConfirm(activity, items, onFinished) }
            )
            return
        }
        if (items.size == 1) {
            openConfirmAdd(activity, items[0])
            return
        }
        ConfirmDialog.show(
            activity = activity,
            message = activity.getString(R.string.text_import_batch_confirm, items.size),
            confirmText = activity.getString(R.string.import_),
            cancelText = activity.getString(R.string.action_cancel),
            onConfirm = { importBatch(activity, items, onFinished) }
        )
    }

    private fun importAfterConfirm(activity: Activity, items: List<TotpEntry>, onFinished: () -> Unit) {
        if (items.size == 1) openConfirmAdd(activity, items[0]) else importBatch(activity, items, onFinished)
    }

    private fun openConfirmAdd(activity: Activity, entry: TotpEntry) {
        activity.startActivity(
            Intent(activity, EntryEditActivity::class.java)
                .putExtra(EntryEditActivity.EXTRA_PREFILL_URI, OtpauthUri.build(entry))
        )
        activity.finish()
    }

    private fun importBatch(activity: Activity, items: List<TotpEntry>, onFinished: () -> Unit) {
        val added = try {
            VaultStore.addAll(activity, items)
        } catch (e: Exception) {
            toast(activity, activity.getString(R.string.save_failed, e.displayMessage(activity)))
            return
        }
        val skipped = items.size - added
        when {
            added == 0 -> toast(activity, activity.getString(R.string.duplicate_entry))
            skipped > 0 -> toast(activity, activity.getString(R.string.batch_imported_skipped, added, skipped))
            else -> toast(activity, activity.getString(R.string.batch_imported, added))
        }
        if (added > 0) onFinished()
    }

    private fun showFailedLines(activity: Activity, failed: List<OtpauthUri.FailedLine>) {
        if (failed.isEmpty()) return
        TextDialog.show(activity = activity, text = formatFailedLines(activity, failed))
    }

    private fun formatFailedLines(activity: Activity, failed: List<OtpauthUri.FailedLine>): String =
        failed.joinToString("\n\n") {
            activity.getString(
                R.string.import_failed_line,
                it.lineNumber,
                it.error.displayMessage(activity),
                it.text
            )
        }

    private fun OtpauthUri.Data.toEntry(): TotpEntry = TotpEntry(
        id = UUID.randomUUID().toString(),
        issuer = issuer,
        account = account,
        secret = secret,
        algorithm = algorithm,
        digits = digits,
        period = period
    )

    private fun toast(activity: Activity, message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }
}
