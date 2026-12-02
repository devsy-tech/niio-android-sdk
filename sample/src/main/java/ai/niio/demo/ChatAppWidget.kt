package ai.niio.demo

import ai.niio.chat.NiioChat
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * The home-screen widget. Home-screen widgets can only show simple native
 * views (no WebView), so this is a card that opens the chat screen.
 */
class ChatAppWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, views(context)) }
    }

    companion object {
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ChatAppWidget::class.java))
            ids.forEach { manager.updateAppWidget(it, views(context)) }
        }

        private fun views(context: Context): RemoteViews {
            val ready = Settings(context).isConnected() && NiioChat.isConfigured
            val intent = if (ready) NiioChat.intent(context) else Intent(context, SetupActivity::class.java)
            val open = PendingIntent.getActivity(
                context, 0,
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return RemoteViews(context.packageName, R.layout.chat_app_widget).apply {
                setTextViewText(
                    R.id.widget_subtitle,
                    if (ready) context.getString(R.string.widget_subtitle) else "Set up in the app first",
                )
                setOnClickPendingIntent(R.id.widget_root, open)
            }
        }
    }
}
