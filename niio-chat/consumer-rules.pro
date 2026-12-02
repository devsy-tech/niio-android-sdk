# The page calls these through addJavascriptInterface: keep their names.
-keepclassmembers class ai.niio.chat.NiioChatActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
