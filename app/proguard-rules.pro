# Room, DataStore, Compose, and Kotlin coroutines ship their own consumer ProGuard rules.
# AppWidgetProvider receivers are instantiated by name from AndroidManifest.xml.
-keep class dev.groceryledger.widget.GroceryWidgetProvider { *; }
