package io.github.zcteo.totpvault

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.TextView
import android.widget.Toast

class AboutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_about)
        findViewById<View>(R.id.about_root).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        findViewById<View>(R.id.back_button).setOnClickListener { finish() }
        findViewById<TextView>(R.id.about_version).text =
            getString(R.string.about_version, packageVersion())
        findViewById<View>(R.id.check_update_row).setOnClickListener {
            UpdateSourceDialog.show(
                this,
                onGitHub = { openInBrowser(URL_GITHUB_RELEASES) },
                onGitee = { openInBrowser(URL_GITEE_REPO) }
            )
        }
    }

    private fun packageVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (_: Exception) {
        "?"
    }

    /**
     * 应用本身不联网：用系统默认浏览器打开发布页。
     * 显式指定浏览器包名，避免 github.com 链接被 GitHub 等 App 的 App Link 拦截。
     */
    private fun openInBrowser(url: String) {
        val uri = Uri.parse(url)
        val browser = defaultBrowserPackage()
        if (browser != null) {
            val intent = Intent(Intent.ACTION_VIEW, uri)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(browser)
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
                // 指定浏览器不可用时回退到系统默认处理
            }
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.about_open_browser_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /** 用 http 链接探测系统默认浏览器；未设置默认浏览器（返回系统 Resolver）时取首个可处理 http 的浏览器。 */
    private fun defaultBrowserPackage(): String? {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val resolved = packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
        val pkg = resolved?.activityInfo?.packageName
        if (!pkg.isNullOrEmpty() && pkg != "android") return pkg
        return packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo?.packageName }
            .firstOrNull { it != "android" && it != packageName }
    }

    companion object {
        private const val URL_GITHUB_RELEASES = "https://github.com/zcteo/totp-vault/releases"
        private const val URL_GITEE_REPO = "https://gitee.com/zcteo/totp-vault"
    }
}
