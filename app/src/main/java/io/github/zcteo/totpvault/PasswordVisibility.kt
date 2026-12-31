package io.github.zcteo.totpvault

import android.content.res.ColorStateList
import android.text.method.PasswordTransformationMethod
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.ImageView

/** 密码显示/隐藏切换：只切换输入框的 transformationMethod，不改变真实输入内容。 */
object PasswordVisibility {
    fun apply(edit: EditText, toggle: ImageView, visible: Boolean, animate: Boolean = false) {
        val start = edit.selectionStart
        val end = edit.selectionEnd
        edit.transformationMethod = if (visible) null else PasswordTransformationMethod.getInstance()
        if (start >= 0 && end >= 0) {
            val length = edit.length()
            edit.setSelection(start.coerceIn(0, length), end.coerceIn(0, length))
        }
        toggle.setImageResource(if (visible) R.drawable.ic_eye_off else R.drawable.ic_eye)
        toggle.contentDescription = edit.context.getString(
            if (visible) R.string.password_hide else R.string.password_show
        )
        toggle.imageTintList = ColorStateList.valueOf(
            edit.context.getColor(if (visible) R.color.primary else R.color.muted)
        )
        toggle.animate().cancel()
        if (animate) {
            toggle.scaleX = 0.78f
            toggle.scaleY = 0.78f
            toggle.alpha = 0.55f
            toggle.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            toggle.scaleX = 1f
            toggle.scaleY = 1f
        }
    }
}
