# The page calls these through addJavascriptInterface: keep their names.
-keepclassmembers class ai.niio.chat.ChatPage$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
