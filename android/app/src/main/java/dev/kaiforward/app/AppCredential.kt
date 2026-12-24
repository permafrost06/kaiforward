package dev.kaiforward.app

import android.content.Context

object AppCredential {
    fun token(context: Context): String =
        context.getSharedPreferences("app-credential", Context.MODE_PRIVATE).getString("token", "") ?: ""
    fun save(context: Context, token: String) {
        validateConnection(BuildConfig.RECEIVER_URL, token)
        check(context.getSharedPreferences("app-credential", Context.MODE_PRIVATE)
            .edit().putString("token", token).commit())
    }
}
